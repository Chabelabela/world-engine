//! A ship as water meets it: its solid blocks, the spaces between them, the openings those join by, and its skin.
//!
//! Every space is a box, so it is convex, and at whatever angle the ship lies, water that comes in through an opening
//! gets as far as the lowest point of the next one. That alone decides what stays dry: an open boat up to its
//! gunwale, a hold behind a half bulkhead, a closed hull altogether.

use crate::blocks::{BlockShape, Cuboid, ShipBlock};
use std::cmp::Reverse;
use std::collections::{BinaryHeap, HashMap, VecDeque};

/// The space around the ship, as an opening's other side or a patch of skin's.
pub(crate) const OUTSIDE: u32 = u32::MAX;
/// Boxes of solid blocks and of air are at most this long.
const MOST: usize = 8;
/// A ship whose box has more cells than this holds no air: it is a lattice, or far too big to be a hull.
const MOST_CELLS: usize = 4 << 20;
/// Air with a clear view out along this many of the six ways belongs to the outside.
const OPEN_WAYS: u8 = 4;
/// An opening is only a hole or a door if this many of it would not make up one side of the space behind it.
const HOLE: f64 = 4.0;
/// Skin is taken together in patches this long.
const PATCH: i64 = 4;

/// Solid blocks, or part of one.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Solid {
    pub center: [f64; 3],
    pub size: [f64; 3],
}

/// A box of air inside the ship: with the ship upright, water comes in only over a sill (a boat's hold), or air gets
/// out only under a lintel (a diving bell). Other air belongs to the outside: where it is, the sea is.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Space {
    pub center: [f64; 3],
    pub size: [f64; 3],
    /// What it holds, in m³: less than the box where a block fills part of it.
    pub volume: f64,
}

/// Where water and air pass between two spaces, or between a space and the outside.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Opening {
    pub from: u32,
    pub to: u32,
    pub center: [f64; 3],
    /// The box around it; flat along one axis.
    pub size: [f64; 3],
    pub area: f64,
}

impl Opening {
    pub fn other(&self, side: u32) -> u32 {
        if self.from == side {
            self.to
        } else {
            self.from
        }
    }
}

/// A height in 1/1024 of a block, to compare it exactly.
fn fine(height: f64) -> i64 {
    (height * 1024.0).round() as i64
}

/// A patch of the ship's outer side.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Skin {
    pub center: [f64; 3],
    pub size: [f64; 3],
    /// Outwards, as water that flows past the stepped blocks sees it.
    pub normal: [f64; 3],
    pub area: f64,
    /// The share of it that nothing of the ship stands in front of, looking straight out.
    pub open: f64,
    /// Which way out its blocks' faces are: −x, +x, −y, +y, −z, +z.
    pub side: u8,
    /// How hot the most delicate of its blocks that nothing stands in front of may get, in kelvin.
    pub limit: f64,
}

/// A block's outer side, which is part of a patch.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Face {
    pub skin: u32,
    pub cell: [i32; 3],
    /// True if nothing of the ship stands in front of it, looking straight out.
    pub front: bool,
    /// How hot the block may get, in kelvin.
    pub limit: f64,
}

pub(crate) struct Hull {
    pub solids: Vec<Solid>,
    pub spaces: Vec<Space>,
    /// Those nearest the outside first.
    pub openings: Vec<Opening>,
    /// The openings of each space.
    pub beside: Vec<Vec<u32>>,
    pub skins: Vec<Skin>,
    /// The sides of blocks that the patches are made of.
    pub faces: Vec<Face>,
    /// The box the cells fill, in the ship's frame.
    min: [i32; 3],
    size: [usize; 3],
    /// Each cell's space, or [`OUTSIDE`], [`SOLID`] or [`DIVIDED`].
    cells: Vec<u32>,
    /// What there is of air in the cells that a block fills in part.
    divided: HashMap<usize, Vec<(u32, Space)>>,
}

/// A cell that is all block.
const SOLID: u32 = u32::MAX - 1;
/// A cell not looked at yet.
const AIR: u32 = u32::MAX - 2;
/// A cell that a block fills in part.
const DIVIDED: u32 = u32::MAX - 3;

/// One of the separate spaces a block leaves in its cell: a glass pane leaves two.
#[derive(Clone, Debug)]
struct Part {
    min: [f64; 3],
    max: [f64; 3],
    volume: f64,
    /// What is open of each side (−x, +x, −y, +y, −z, +z), as area and the rectangle around it.
    sides: [Side; 6],
}

#[derive(Clone, Copy, Debug)]
struct Side {
    area: f64,
    min: [f64; 3],
    max: [f64; 3],
}

impl Side {
    const NONE: Self = Self {
        area: 0.0,
        min: [f64::INFINITY; 3],
        max: [f64::NEG_INFINITY; 3],
    };

    fn full(side: usize) -> Self {
        let (axis, at) = (side / 2, (side % 2) as f64);
        let (mut min, mut max) = ([0.0; 3], [1.0; 3]);
        min[axis] = at;
        max[axis] = at;
        Self {
            area: 1.0,
            min,
            max,
        }
    }

    fn add(&mut self, area: f64, min: [f64; 3], max: [f64; 3]) {
        self.area += area;
        for i in 0..3 {
            self.min[i] = self.min[i].min(min[i]);
            self.max[i] = self.max[i].max(max[i]);
        }
    }
}

/// The spaces that `boxes` leave in their cell.
fn parts(boxes: &[Cuboid]) -> Vec<Part> {
    let mut cuts: [Vec<f64>; 3] = Default::default();
    for (axis, list) in cuts.iter_mut().enumerate() {
        list.extend([0.0, 1.0]);
        for b in boxes {
            list.extend([b.min[axis].clamp(0.0, 1.0), b.max[axis].clamp(0.0, 1.0)]);
        }
        list.sort_by(f64::total_cmp);
        list.dedup_by(|a, b| (*a - *b).abs() < 1e-6);
    }
    let n = [cuts[0].len() - 1, cuts[1].len() - 1, cuts[2].len() - 1];
    let index = |c: [usize; 3]| (c[1] * n[2] + c[2]) * n[0] + c[0];
    let low = |c: [usize; 3]| [cuts[0][c[0]], cuts[1][c[1]], cuts[2][c[2]]];
    let high = |c: [usize; 3]| [cuts[0][c[0] + 1], cuts[1][c[1] + 1], cuts[2][c[2] + 1]];
    let mut free = vec![false; n[0] * n[1] * n[2]];
    for y in 0..n[1] {
        for z in 0..n[2] {
            for x in 0..n[0] {
                let (a, b) = (low([x, y, z]), high([x, y, z]));
                let mid = [0, 1, 2].map(|i| (a[i] + b[i]) / 2.0);
                free[index([x, y, z])] = !boxes
                    .iter()
                    .any(|b| (0..3).all(|i| b.min[i] < mid[i] && mid[i] < b.max[i]));
            }
        }
    }
    let mut found = Vec::new();
    for y in 0..n[1] {
        for z in 0..n[2] {
            for x in 0..n[0] {
                if !std::mem::take(&mut free[index([x, y, z])]) {
                    continue;
                }
                let mut part = Part {
                    min: [1.0; 3],
                    max: [0.0; 3],
                    volume: 0.0,
                    sides: [Side::NONE; 6],
                };
                let mut open = vec![[x, y, z]];
                while let Some(c) = open.pop() {
                    let (a, b) = (low(c), high(c));
                    let d = [0, 1, 2].map(|i| b[i] - a[i]);
                    part.volume += d[0] * d[1] * d[2];
                    for i in 0..3 {
                        part.min[i] = part.min[i].min(a[i]);
                        part.max[i] = part.max[i].max(b[i]);
                        let area = d[(i + 1) % 3] * d[(i + 2) % 3];
                        for up in [false, true] {
                            let last = if up { c[i] + 1 == n[i] } else { c[i] == 0 };
                            if last {
                                let (mut p, mut q) = (a, b);
                                if up {
                                    p[i] = b[i]
                                } else {
                                    q[i] = a[i]
                                }
                                part.sides[2 * i + usize::from(up)].add(area, p, q);
                                continue;
                            }
                            let mut next = c;
                            next[i] = if up { c[i] + 1 } else { c[i] - 1 };
                            if std::mem::take(&mut free[index(next)]) {
                                open.push(next);
                            }
                        }
                    }
                }
                if part.volume > 1e-3 {
                    found.push(part);
                }
            }
        }
    }
    found
}

struct Grid {
    min: [i32; 3],
    size: [usize; 3],
}

impl Grid {
    fn count(&self) -> usize {
        self.size[0] * self.size[1] * self.size[2]
    }

    fn index(&self, c: [usize; 3]) -> usize {
        (c[1] * self.size[2] + c[2]) * self.size[0] + c[0]
    }

    /// The cell next to `c` on `side`, or `None` at the edge of the ship's box.
    fn next(&self, mut c: [usize; 3], side: usize) -> Option<[usize; 3]> {
        let axis = side / 2;
        if side % 2 == 1 {
            c[axis] += 1;
            (c[axis] < self.size[axis]).then_some(c)
        } else if c[axis] > 0 {
            c[axis] -= 1;
            Some(c)
        } else {
            None
        }
    }

    /// Which of the rows along `axis` the cell `c` is in.
    fn beside(&self, c: [usize; 3], axis: usize) -> usize {
        let (u, v) = ((axis + 1) % 3, (axis + 2) % 3);
        c[u] * self.size[v] + c[v]
    }

    fn place(&self, c: [usize; 3]) -> [f64; 3] {
        [0, 1, 2].map(|i| f64::from(self.min[i]) + c[i] as f64)
    }

    fn each(&self, mut f: impl FnMut([usize; 3])) {
        for y in 0..self.size[1] {
            for z in 0..self.size[2] {
                for x in 0..self.size[0] {
                    f([x, y, z]);
                }
            }
        }
    }

    /// The biggest box from `c` on, along x, then z, then y, whose cells all are `like`.
    fn grow(&self, c: [usize; 3], like: impl Fn(usize) -> bool) -> [usize; 3] {
        let mut n = [1; 3];
        for axis in [0, 2, 1] {
            while n[axis] < MOST && c[axis] + n[axis] < self.size[axis] {
                let mut from = c;
                let mut to = [c[0] + n[0], c[1] + n[1], c[2] + n[2]];
                from[axis] = c[axis] + n[axis];
                to[axis] = from[axis] + 1;
                let mut all = true;
                for y in from[1]..to[1] {
                    for z in from[2]..to[2] {
                        all &= (from[0]..to[0]).all(|x| like(self.index([x, y, z])));
                    }
                }
                if !all {
                    break;
                }
                n[axis] += 1;
            }
        }
        n
    }

    fn fill(&self, c: [usize; 3], n: [usize; 3], mut f: impl FnMut(usize)) {
        for y in c[1]..c[1] + n[1] {
            for z in c[2]..c[2] + n[2] {
                for x in c[0]..c[0] + n[0] {
                    f(self.index([x, y, z]));
                }
            }
        }
    }
}

fn middle(at: [f64; 3], size: [f64; 3]) -> [f64; 3] {
    [0, 1, 2].map(|i| at[i] + size[i] / 2.0)
}

impl Hull {
    /// How water meets the ship made of `blocks`.
    pub fn new(blocks: &[ShipBlock]) -> Self {
        let (mut min, mut max) = ([i32::MAX; 3], [i32::MIN; 3]);
        for b in blocks {
            for i in 0..3 {
                min[i] = min[i].min(b.pos[i]);
                max[i] = max[i].max(b.pos[i]);
            }
        }
        let size = [0, 1, 2].map(|i| (i64::from(max[i]) - i64::from(min[i]) + 1) as usize);
        let grid = Grid { min, size };
        let mut solids = Vec::new();
        for b in blocks {
            if let BlockShape::Boxes(boxes) = &b.shape {
                for c in boxes {
                    let h = c.half_extents();
                    let at = b.origin() + c.center();
                    solids.push(Solid {
                        center: [at.x, at.y, at.z],
                        size: [2.0 * h.x, 2.0 * h.y, 2.0 * h.z],
                    });
                }
            }
        }
        if size
            .iter()
            .try_fold(1usize, |n, &s| n.checked_mul(s))
            .is_none_or(|n| n > MOST_CELLS)
        {
            solids.extend(
                blocks
                    .iter()
                    .filter(|b| b.shape == BlockShape::Full)
                    .map(|b| Solid {
                        center: [0, 1, 2].map(|i| f64::from(b.pos[i]) + 0.5),
                        size: [1.0; 3],
                    }),
            );
            return Self {
                solids,
                spaces: Vec::new(),
                openings: Vec::new(),
                beside: Vec::new(),
                skins: Vec::new(),
                faces: Vec::new(),
                min,
                size: [0; 3],
                cells: Vec::new(),
                divided: HashMap::new(),
            };
        }
        let mut cells = vec![AIR; grid.count()];
        let mut partial: HashMap<usize, Vec<Part>> = HashMap::new();
        for b in blocks {
            let at = grid.index([0, 1, 2].map(|i| (b.pos[i] - min[i]) as usize));
            match &b.shape {
                BlockShape::Full => cells[at] = SOLID,
                BlockShape::Boxes(boxes) => {
                    let parts = parts(boxes);
                    if parts.is_empty() {
                        cells[at] = SOLID;
                    } else {
                        partial.insert(at, parts);
                    }
                }
                BlockShape::Empty => {}
            }
        }
        let filled: Vec<bool> = cells.iter().map(|&c| c == SOLID).collect();
        let mut done = vec![false; cells.len()];
        for &at in partial.keys() {
            done[at] = true; // its boxes are among the solids already
        }
        grid.each(|c| {
            let at = grid.index(c);
            if filled[at] && !done[at] {
                let n = grid.grow(c, |i| filled[i] && !done[i]);
                grid.fill(c, n, |i| done[i] = true);
                let size = n.map(|v| v as f64);
                solids.push(Solid {
                    center: middle(grid.place(c), size),
                    size,
                });
            }
        });
        view_out(&grid, &mut cells, &partial);
        let mut hull = Self {
            solids,
            spaces: Vec::new(),
            openings: Vec::new(),
            beside: Vec::new(),
            skins: Vec::new(),
            faces: Vec::new(),
            min,
            size,
            cells,
            divided: HashMap::new(),
        };
        hull.find_spaces(&grid, &partial);
        hull.find_openings(&grid, &partial);
        hull.keep_inside(&partial);
        hull.sort_openings();
        let limits = blocks
            .iter()
            .filter(|b| b.limit.is_finite())
            .map(|b| (b.pos, b.limit))
            .collect();
        hull.find_skins(&grid, &partial, &limits);
        hull
    }

    fn find_spaces(&mut self, grid: &Grid, partial: &HashMap<usize, Vec<Part>>) {
        let mut spaces = Vec::new();
        let cells = &mut self.cells;
        grid.each(|c| {
            let at = grid.index(c);
            let place = grid.place(c);
            if let Some(parts) = partial.get(&at) {
                cells[at] = spaces.len() as u32;
                for p in parts {
                    let size = [0, 1, 2].map(|i| p.max[i] - p.min[i]);
                    let low = [0, 1, 2].map(|i| place[i] + p.min[i]);
                    spaces.push(Space {
                        center: middle(low, size),
                        size,
                        volume: p.volume,
                    });
                }
            } else if cells[at] == AIR {
                let n = grid.grow(c, |i| cells[i] == AIR && !partial.contains_key(&i));
                let id = spaces.len() as u32;
                grid.fill(c, n, |i| cells[i] = id);
                let size = n.map(|v| v as f64);
                spaces.push(Space {
                    center: middle(place, size),
                    size,
                    volume: size[0] * size[1] * size[2],
                });
            }
        });
        self.spaces = spaces;
    }

    fn find_openings(&mut self, grid: &Grid, partial: &HashMap<usize, Vec<Part>>) {
        let mut found: HashMap<(u32, u32, u8), Side> = HashMap::new();
        let full = |side: usize| Side::full(side);
        // What cell `at` has open on `side`, by space.
        let sides = |at: usize, side: usize| -> Vec<(u32, Side)> {
            let first = self.cells[at];
            match partial.get(&at) {
                Some(parts) => parts
                    .iter()
                    .enumerate()
                    .filter(|(_, p)| p.sides[side].area > 1e-6)
                    .map(|(i, p)| (first + i as u32, p.sides[side]))
                    .collect(),
                None if first == SOLID => Vec::new(),
                None => vec![(first, full(side))],
            }
        };
        grid.each(|c| {
            let at = grid.index(c);
            let own = self.cells[at];
            if own == SOLID {
                return;
            }
            let plain = !partial.contains_key(&at);
            let place = grid.place(c);
            for side in 0..6 {
                let next = grid.next(c, side).map(|n| grid.index(n));
                if side % 2 == 0 && next.is_some() {
                    continue; // seen from the other side
                }
                if plain
                    && next.is_some_and(|n| {
                        self.cells[n] == SOLID || self.cells[n] == own && !partial.contains_key(&n)
                    })
                {
                    continue;
                }
                for (a, open) in sides(at, side) {
                    let others = match next {
                        Some(n) => sides(n, side ^ 1),
                        None => vec![(OUTSIDE, full(side ^ 1))],
                    };
                    for (b, mut other) in others {
                        if a == b {
                            continue; // both outside
                        }
                        // The other's side is at the far end of its own cell.
                        other.min[side / 2] = open.min[side / 2];
                        other.max[side / 2] = open.max[side / 2];
                        let min = [0, 1, 2].map(|i| open.min[i].max(other.min[i]));
                        let max = [0, 1, 2].map(|i| open.max[i].min(other.max[i]));
                        let d = [0, 1, 2].map(|i| max[i] - min[i]);
                        let across = d[(side / 2 + 1) % 3].min(d[(side / 2 + 2) % 3]);
                        if across < 1e-6 {
                            continue;
                        }
                        let area = (d[(side / 2 + 1) % 3] * d[(side / 2 + 2) % 3])
                            .min(open.area)
                            .min(other.area);
                        // Always from the space to the outside, and from the lower number to the higher.
                        let (from, to) = (a.min(b), a.max(b));
                        let way = if to == OUTSIDE && b != OUTSIDE {
                            side ^ 1
                        } else {
                            side
                        };
                        let key = (from, to, if to == OUTSIDE { way } else { side / 2 } as u8);
                        found.entry(key).or_insert(Side::NONE).add(
                            area,
                            [0, 1, 2].map(|i| place[i] + min[i]),
                            [0, 1, 2].map(|i| place[i] + max[i]),
                        );
                    }
                }
            }
        });
        let mut found: Vec<_> = found.into_iter().collect();
        found.sort_by_key(|(key, _)| *key);
        self.openings = found
            .into_iter()
            .map(|((from, to, _), s)| {
                let size = [0, 1, 2].map(|i| s.max[i] - s.min[i]);
                Opening {
                    from,
                    to,
                    center: middle(s.min, size),
                    size,
                    area: s.area,
                }
            })
            .collect();
    }

    fn find_beside(&mut self) {
        self.beside = vec![Vec::new(); self.spaces.len()];
        for (i, o) in self.openings.iter().enumerate() {
            self.beside[o.from as usize].push(i as u32);
            if o.to != OUTSIDE {
                self.beside[o.to as usize].push(i as u32);
            }
        }
    }

    /// Leaves only the spaces that are inside the ship.
    fn keep_inside(&mut self, partial: &HashMap<usize, Vec<Part>>) {
        self.find_beside();
        let sills = self.barriers(1.0);
        let lintels = self.barriers(-1.0);
        let old = std::mem::take(&mut self.spaces);
        let mut names = Vec::with_capacity(old.len());
        for ((s, sill), lintel) in old.iter().zip(sills).zip(lintels) {
            let half = s.size[1] / 2.0;
            if sill > fine(s.center[1] - half) || lintel > fine(-s.center[1] - half) {
                names.push(self.spaces.len() as u32);
                self.spaces.push(*s);
            } else {
                names.push(OUTSIDE);
            }
        }
        let name = |s: u32| names.get(s as usize).copied().unwrap_or(s);
        self.openings.retain_mut(|o| {
            let (a, b) = (name(o.from), name(o.to));
            (o.from, o.to) = (a.min(b), a.max(b));
            a != b
        });
        for (&at, parts) in partial {
            let first = self.cells[at] as usize;
            let list = (first..first + parts.len()).map(|i| (names[i], old[i]));
            self.divided.insert(at, list.collect());
            self.cells[at] = DIVIDED;
        }
        for c in &mut self.cells {
            *c = name(*c);
        }
    }

    /// Puts the openings nearest the outside first.
    fn sort_openings(&mut self) {
        self.find_beside();
        let mut steps = vec![u32::MAX; self.spaces.len()];
        let mut queue = VecDeque::new();
        for o in &self.openings {
            if o.to == OUTSIDE && steps[o.from as usize] != 0 {
                steps[o.from as usize] = 0;
                queue.push_back(o.from);
            }
        }
        while let Some(s) = queue.pop_front() {
            for &i in &self.beside[s as usize] {
                let t = self.openings[i as usize].other(s);
                if t != OUTSIDE && steps[t as usize] == u32::MAX {
                    steps[t as usize] = steps[s as usize] + 1;
                    queue.push_back(t);
                }
            }
        }
        self.openings.sort_by_key(|o| {
            if o.to == OUTSIDE {
                0
            } else {
                let near = steps[o.from as usize].min(steps[o.to as usize]);
                near.saturating_add(1)
            }
        });
        self.find_beside();
    }

    /// How high water outside must stand, with the ship upright, to get into each space; with `up` −1, how far down
    /// air must be pushed to get out, as a height below zero. In [`fine`] units. Holes and doors don't count: a hull
    /// with a hole in it is still a hull.
    fn barriers(&self, up: f64) -> Vec<i64> {
        let passes = |o: &Opening, into: u32| {
            o.area * HOLE > self.spaces[into as usize].volume.cbrt().powi(2)
        };
        let edge = |o: &Opening| fine(up * o.center[1] - o.size[1] / 2.0);
        let mut found = vec![i64::MAX; self.spaces.len()];
        let mut next = BinaryHeap::new();
        for o in &self.openings {
            if o.to == OUTSIDE && passes(o, o.from) {
                next.push((Reverse(edge(o)), o.from));
            }
        }
        while let Some((Reverse(height), s)) = next.pop() {
            if found[s as usize] != i64::MAX {
                continue;
            }
            found[s as usize] = height;
            for &i in &self.beside[s as usize] {
                let o = &self.openings[i as usize];
                let t = o.other(s);
                if t != OUTSIDE && found[t as usize] == i64::MAX && passes(o, t) {
                    next.push((Reverse(height.max(edge(o))), t));
                }
            }
        }
        found
    }

    fn find_skins(
        &mut self,
        grid: &Grid,
        partial: &HashMap<usize, Vec<Part>>,
        limits: &HashMap<[i32; 3], f64>,
    ) {
        // What water flows around: the blocks, and the air they keep.
        let body: Vec<bool> = self.cells.iter().map(|&c| c != OUTSIDE).collect();
        let front = fronts(grid, &body);
        struct Patch {
            area: f64,
            open: f64,
            at: [f64; 3],
            min: [f64; 3],
            max: [f64; 3],
            normal: [f64; 3],
            faces: Vec<Face>,
        }
        let mut patches: HashMap<(u8, [i64; 3]), Patch> = HashMap::new();
        grid.each(|c| {
            let at = grid.index(c);
            let covered = |side: usize| match partial.get(&at) {
                Some(parts) => 1.0 - parts.iter().map(|p| p.sides[side].area).sum::<f64>(),
                None if self.cells[at] == SOLID => 1.0,
                None => 0.0,
            };
            if !body[at] {
                return;
            }
            for (side, front) in front.iter().enumerate() {
                if grid.next(c, side).is_some_and(|n| body[grid.index(n)]) {
                    continue;
                }
                let area = covered(side);
                if area < 1e-3 {
                    continue;
                }
                let normal = smooth(grid, &body, c, side);
                let axis = side / 2;
                let mut place = grid.place(c).map(|v| v + 0.5);
                place[axis] += side as f64 % 2.0 - 0.5;
                let patch = patches
                    .entry((side as u8, [0, 1, 2].map(|i| patch(c[i], grid.size[i]))))
                    .or_insert(Patch {
                        area: 0.0,
                        open: 0.0,
                        at: [0.0; 3],
                        min: [f64::INFINITY; 3],
                        max: [f64::NEG_INFINITY; 3],
                        normal: [0.0; 3],
                        faces: Vec::new(),
                    });
                let seen = area * normal[axis].abs();
                patch.area += seen;
                let first = front[grid.beside(c, axis)] == c[axis];
                if first {
                    patch.open += seen;
                }
                let cell = [0, 1, 2].map(|i| self.min[i] + c[i] as i32);
                patch.faces.push(Face {
                    skin: 0,
                    cell,
                    front: first,
                    limit: limits.get(&cell).copied().unwrap_or(f64::INFINITY),
                });
                for i in 0..3 {
                    let half = if i == axis { 0.0 } else { 0.5 };
                    patch.at[i] += seen * place[i];
                    patch.normal[i] += seen * normal[i];
                    patch.min[i] = patch.min[i].min(place[i] - half);
                    patch.max[i] = patch.max[i].max(place[i] + half);
                }
            }
        });
        let mut patches: Vec<_> = patches.into_iter().collect();
        patches.sort_by_key(|(key, _)| *key);
        self.faces = patches
            .iter()
            .enumerate()
            .flat_map(|(i, (_, p))| {
                p.faces.iter().map(move |f| Face {
                    skin: i as u32,
                    ..*f
                })
            })
            .collect();
        self.skins = patches
            .into_iter()
            .map(|((side, _), p)| {
                let length = p.normal.iter().map(|v| v * v).sum::<f64>().sqrt();
                Skin {
                    center: p.at.map(|v| v / p.area),
                    size: [0, 1, 2].map(|i| p.max[i] - p.min[i]),
                    normal: p.normal.map(|v| v / length),
                    area: p.area,
                    open: p.open / p.area,
                    side,
                    limit: p
                        .faces
                        .iter()
                        .filter(|f| f.front)
                        .map(|f| f.limit)
                        .fold(f64::INFINITY, f64::min),
                }
            })
            .collect();
    }

    /// What the ship displaces when it is all under water and dry inside, in m³.
    pub fn capacity(&self) -> f64 {
        let solid: f64 = self
            .solids
            .iter()
            .map(|s| s.size.iter().product::<f64>())
            .sum();
        let air: f64 = self.spaces.iter().map(|s| s.volume).sum();
        solid + air
    }

    /// The space at `point` of the ship's frame: its number, [`OUTSIDE`], or `None` inside a block.
    pub fn space_at(&self, point: [f64; 3]) -> Option<u32> {
        let mut c = [0; 3];
        for i in 0..3 {
            let v = point[i].floor() - f64::from(self.min[i]);
            if !(v >= 0.0 && v < self.size[i] as f64) {
                return Some(OUTSIDE);
            }
            c[i] = v as usize;
        }
        let at = (c[1] * self.size[2] + c[2]) * self.size[0] + c[0];
        match self.cells[at] {
            SOLID => None,
            DIVIDED => {
                let parts = &self.divided[&at];
                let part = parts.iter().find(|(_, s)| {
                    (0..3).all(|i| (point[i] - s.center[i]).abs() <= s.size[i] / 2.0 + 1e-6)
                });
                part.map(|(name, _)| *name)
            }
            space => Some(space),
        }
    }
}

/// Marks the air that looks out along most ways as outside.
fn view_out(grid: &Grid, cells: &mut [u32], partial: &HashMap<usize, Vec<Part>>) {
    let mut ways = vec![0u8; cells.len()];
    let clear = |i: usize| cells[i] == AIR && !partial.contains_key(&i);
    let step = [1, grid.size[0] * grid.size[2], grid.size[0]];
    for (axis, step) in step.into_iter().enumerate() {
        let (u, v) = ((axis + 1) % 3, (axis + 2) % 3);
        let n = grid.size[axis];
        for i in 0..grid.size[u] {
            for j in 0..grid.size[v] {
                let mut c = [0; 3];
                c[u] = i;
                c[v] = j;
                let first = grid.index(c);
                for k in (0..n).map(|k| first + k * step) {
                    if !clear(k) {
                        break;
                    }
                    ways[k] += 1;
                }
                for k in (0..n).rev().map(|k| first + k * step) {
                    if !clear(k) {
                        break;
                    }
                    ways[k] += 1;
                }
            }
        }
    }
    for (c, w) in cells.iter_mut().zip(ways) {
        if w >= OPEN_WAYS {
            *c = OUTSIDE;
        }
    }
}

/// For each of the six ways out, how far the outermost cell of `body` is in each row that way ([`Grid::beside`]).
fn fronts(grid: &Grid, body: &[bool]) -> [Vec<usize>; 6] {
    let mut fronts = [0, 1, 2, 3, 4, 5].map(|side: usize| {
        let axis = side / 2;
        let rows = grid.size[(axis + 1) % 3] * grid.size[(axis + 2) % 3];
        vec![if side % 2 == 1 { 0 } else { usize::MAX }; rows]
    });
    grid.each(|c| {
        if body[grid.index(c)] {
            for axis in 0..3 {
                let row = grid.beside(c, axis);
                let low = &mut fronts[2 * axis][row];
                *low = (*low).min(c[axis]);
                let high = &mut fronts[2 * axis + 1][row];
                *high = (*high).max(c[axis]);
            }
        }
    });
    fronts
}

/// Which patch the block `i` of a row of `n` belongs to. They are laid out from the middle: a hull that is the same on
/// both sides must have the same patches there, or water would push it over to one side.
fn patch(i: usize, n: usize) -> i64 {
    let off = 2 * i as i64 + 1 - n as i64;
    // In half blocks. A row of odd length has a middle block, and three blocks in its middle patch.
    let first = if n % 2 == 1 { PATCH } else { 2 * PATCH - 1 };
    off.signum() * ((off.abs() + first) / (2 * PATCH))
}

/// The way out of the ship at `side` of block `c`, smoothed over the blocks around it: a bow built in steps slopes.
fn smooth(grid: &Grid, body: &[bool], c: [usize; 3], side: usize) -> [f64; 3] {
    let axis = side / 2;
    let out = if side % 2 == 1 { 1 } else { -1 };
    let (u, v) = ((axis + 1) % 3, (axis + 2) % 3);
    let mut sum = [0.0; 3];
    for k in -2..=3i32 {
        for i in -2..=2i32 {
            for j in -2..=2i32 {
                let mut at = [0; 3];
                let mut offset = [0.0; 3];
                for (a, d, o) in [
                    (axis, k * out, (f64::from(k) - 0.5) * f64::from(out)),
                    (u, i, f64::from(i)),
                    (v, j, f64::from(j)),
                ] {
                    at[a] = c[a] as i64 + i64::from(d);
                    offset[a] = o;
                }
                if (0..3).all(|i| at[i] >= 0 && at[i] < grid.size[i] as i64)
                    && body[grid.index(at.map(|v| v as usize))]
                {
                    for i in 0..3 {
                        sum[i] -= offset[i];
                    }
                }
            }
        }
    }
    let length = sum.iter().map(|v| v * v).sum::<f64>().sqrt();
    if length < 1e-9 || sum[axis] * f64::from(out) < 0.05 * length {
        let mut flat = [0.0; 3];
        flat[axis] = f64::from(out);
        return flat;
    }
    sum.map(|v| v / length)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A ship drawn layer by layer from the bottom, each row along x and rows along z: `#` a block, `-` a lower slab,
    /// `|` a pane across x, `o` a pane post, ` ` air.
    fn draw(layers: &[&[&str]]) -> Hull {
        let mut blocks = Vec::new();
        for (y, layer) in layers.iter().enumerate() {
            for (z, row) in layer.iter().enumerate() {
                for (x, c) in row.chars().enumerate() {
                    let boxes = |min, max| BlockShape::Boxes(vec![Cuboid::new(min, max)]);
                    let shape = match c {
                        '#' => BlockShape::Full,
                        '-' => boxes([0.0; 3], [1.0, 0.5, 1.0]),
                        '|' => boxes([0.4375, 0.0, 0.0], [0.5625, 1.0, 1.0]),
                        'o' => boxes([0.4375, 0.0, 0.4375], [0.5625, 1.0, 0.5625]),
                        _ => continue,
                    };
                    blocks.push(ShipBlock {
                        limit: f64::INFINITY,
                        pos: [x as i32, y as i32, z as i32],
                        mass: 100.0,
                        shape,
                    });
                }
            }
        }
        Hull::new(&blocks)
    }

    fn inside(hull: &Hull) -> f64 {
        hull.spaces.iter().map(|s| s.volume).sum()
    }

    fn joined(hull: &Hull, a: [f64; 3], b: [f64; 3]) -> bool {
        let (a, b) = (hull.space_at(a).unwrap(), hull.space_at(b).unwrap());
        hull.openings
            .iter()
            .any(|o| (o.from, o.to) == (a.min(b), a.max(b)))
    }

    #[test]
    fn a_boat_is_inside_up_to_its_gunwale() {
        let floor: &[&str] = &["#####", "#####", "#####", "#####"];
        let wall: &[&str] = &["#####", "#   #", "#   #", "#####"];
        let high: &[&str] = &["#    ", "#    ", "#    ", "#    "];
        let hull = draw(&[floor, wall, wall, high]);
        assert_eq!(hull.capacity(), 20.0 + 14.0 * 2.0 + 4.0 + 12.0);
        assert_eq!(inside(&hull), 12.0);
        assert_eq!(hull.space_at([2.5, 3.5, 1.5]), Some(OUTSIDE));
        assert_eq!(hull.space_at([0.5, 1.5, 0.5]), None);
        assert_eq!(hull.space_at([-3.0, 1.5, 0.5]), Some(OUTSIDE));
        // Its solids add up, however they are taken together.
        let solid: f64 = hull
            .solids
            .iter()
            .map(|s| s.size.iter().product::<f64>())
            .sum();
        assert_eq!(solid, 52.0);
        // The skin goes all round it: 2 × (5 × 4 + 5 × 3 + 4 × 3) and the high side's inner face, seen straight on.
        let sides: f64 = hull.skins.iter().map(|s| s.area).sum();
        assert!((60.0..110.0).contains(&sides), "{sides}");
    }

    #[test]
    fn a_hole_leaves_a_hull_a_hull_but_a_tunnel_is_outside() {
        let floor: &[&str] = &["#####", "#####", "#####", "#####", "#####"];
        let holed: &[&str] = &["#####", "#   #", "    #", "#   #", "#####"];
        let hull = draw(&[floor, holed, floor]);
        assert_eq!(inside(&hull), 9.0);
        assert!(hull.openings.iter().any(|o| o.to == OUTSIDE));
        // Between the two hulls of a catamaran.
        let keels: &[&str] = &["##   ##", "##   ##", "##   ##", "##   ##"];
        let deck: &[&str] = &["#######", "#######", "#######", "#######"];
        let hull = draw(&[keels, keels, deck]);
        assert_eq!(inside(&hull), 0.0);
    }

    #[test]
    fn a_bell_holds_air() {
        let ring: &[&str] = &["#####", "#   #", "#   #", "#####"];
        let roof: &[&str] = &["#####", "#####", "#####", "#####"];
        assert_eq!(inside(&draw(&[ring, ring, roof])), 12.0);
    }

    #[test]
    fn panes_and_slabs_hold_water_back_and_posts_do_not() {
        let floor: &[&str] = &["#####", "#####", "#####"];
        let room = |c: &'static str| -> Hull {
            let rows: &'static [&'static str] = Box::leak(Box::new(["#####", c, "#####"]));
            draw(&[floor, rows, floor])
        };
        let (left, right) = ([1.5, 1.5, 1.5], [3.5, 1.5, 1.5]);
        let pane = room("# | #");
        assert_eq!(pane.spaces.len(), 4);
        assert!(!joined(&pane, [2.1, 1.5, 1.5], [2.9, 1.5, 1.5]));
        assert!(joined(&pane, left, [2.1, 1.5, 1.5]));
        assert!(joined(&pane, right, [2.9, 1.5, 1.5]));
        let post = room("# o #");
        assert_eq!(post.spaces.len(), 3);
        assert!(joined(&post, left, [2.1, 1.5, 1.5]) && joined(&post, right, [2.1, 1.5, 1.5]));
        // Over a slab, only the upper half is open.
        let slab = room("# - #");
        let over = slab.space_at([2.5, 1.7, 1.5]).unwrap();
        assert_eq!(slab.spaces[over as usize].volume, 0.5);
        assert_eq!(slab.space_at([2.5, 1.2, 1.5]), None);
        let opening = slab
            .openings
            .iter()
            .find(|o| o.from == over || o.to == over);
        assert_eq!(opening.unwrap().area, 0.5);
    }

    #[test]
    fn patches_are_the_same_on_both_sides() {
        for n in 1..40 {
            let names: Vec<i64> = (0..n).map(|i| patch(i, n)).collect();
            let most = |name| names.iter().filter(|&&v| v == name).count() as i64;
            assert!(names.iter().all(|&v| most(v) <= PATCH), "{names:?}");
            assert!(names.iter().rev().map(|v| -v).eq(names.iter().copied()));
            assert!(names.is_sorted());
        }
    }

    #[test]
    fn a_stepped_bow_slopes() {
        // What meets water when a ship 11 wide goes towards −z, by its speed across the skin squared.
        let front = |half: fn(usize) -> usize| -> f64 {
            let rows: Vec<String> = (0..16)
                .map(|z| {
                    let half = half(z);
                    format!("{}{}", " ".repeat(5 - half), "#".repeat(2 * half + 1))
                })
                .collect();
            let rows: Vec<&str> = rows.iter().map(String::as_str).collect();
            let hull = draw(&[&rows[..]; 8]);
            let ahead = hull.skins.iter().filter(|s| s.normal[2] < 0.0);
            ahead.map(|s| s.area * s.normal[2].abs().powi(3)).sum()
        };
        let flat = front(|_| 5);
        let blunt = front(|z| z.min(5));
        let sharp = front(|z| (z / 2).min(5));
        assert!((60.0..=88.0).contains(&flat), "{flat}");
        // Smooth slopes would give 1/2 and 1/5 of it; patches a few blocks long see them blurred.
        assert!(
            blunt < 0.85 * flat && sharp < 0.5 * flat,
            "{flat} {blunt} {sharp}"
        );
    }

    #[test]
    fn a_ship_far_too_long_to_be_a_hull_still_has_its_blocks() {
        let blocks = [[0, 0, 0], [40_000, 3, 900]].map(|pos| ShipBlock::full(pos, 1.0));
        let hull = Hull::new(&blocks);
        assert_eq!(hull.capacity(), 2.0);
        assert_eq!(hull.space_at([1.5, 1.5, 1.5]), Some(OUTSIDE));
    }
}
