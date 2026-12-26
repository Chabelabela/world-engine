//! What holds a ship together, and what pulls at it (M5e).
//!
//! For each plane between two layers of blocks, every piece of the ship beyond it hangs on the faces it is joined by.
//! What goes through those follows from how the ship speeds up, what the piece weighs and what pushes on it. The pieces
//! beyond a plane are made of those beyond the next one, so that all the planes one way make up a tree, and the six ways
//! six trees. A break that isn't flat goes unnoticed.
//!
//! Only what acts on single places counts: the ground, engines, legs, wings, parachutes. Weight pulls on every block
//! alike, and water and air push on so much of a ship that they are taken to do so, too.

use crate::blocks::{BlockShape, Cuboid, ShipBlock, ShipMass};
use rapier3d_f64::math::Vector;
use std::cmp::Ordering;

/// A ship whose box has more cells than this is a lattice, whose joints aren't looked at.
const MOST_CELLS: usize = 4 << 20;
/// How much a block without a limit holds, in newtons for each face of it.
const UNBREAKABLE: f64 = 1e15;
/// Of what a block's strength would be if it filled its cell, one that is no obstacle has this much: a torch, a carpet.
const FLIMSY: f64 = 0.02;
/// At most so many joints break at once.
const MOST_CUTS: usize = 8;

/// A block as far as strength goes.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Lump {
    pub pos: [i32; 3],
    /// Without what is in its tank, in kg.
    pub mass: f64,
    /// What each of its faces holds, in newtons.
    pub holds: f64,
}

impl Lump {
    fn of(block: &ShipBlock) -> Self {
        let share = match &block.shape {
            BlockShape::Full => 1.0,
            BlockShape::Empty => FLIMSY,
            BlockShape::Boxes(boxes) => {
                let volume: f64 = boxes.iter().map(Cuboid::volume).sum();
                volume.clamp(0.0, 1.0).powf(2.0 / 3.0).max(FLIMSY)
            }
        };
        Self {
            pos: block.pos,
            mass: block.mass,
            holds: (block.strength * share).min(UNBREAKABLE),
        }
    }

    pub fn center(&self) -> Vector {
        Vector::new(
            f64::from(self.pos[0]) + 0.5,
            f64::from(self.pos[1]) + 0.5,
            f64::from(self.pos[2]) + 0.5,
        )
    }
}

/// Something that acts on one block, in the ship's frame.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Load {
    pub block: u32,
    pub at: Vector,
    pub force: Vector,
    /// The ground, or another ship, does it.
    pub touch: bool,
}

/// A symmetric matrix: xx, yy, zz, yz, zx, xy.
type Symmetric = [f64; 6];

fn square(v: Vector, by: f64) -> Symmetric {
    [
        by * v.x * v.x,
        by * v.y * v.y,
        by * v.z * v.z,
        by * v.y * v.z,
        by * v.z * v.x,
        by * v.x * v.y,
    ]
}

fn times(m: &Symmetric, v: Vector) -> Vector {
    Vector::new(
        m[0] * v.x + m[5] * v.y + m[4] * v.z,
        m[5] * v.x + m[1] * v.y + m[3] * v.z,
        m[4] * v.x + m[3] * v.y + m[2] * v.z,
    )
}

/// The faces that a piece beyond a plane is joined to the rest by.
#[derive(Clone, Copy, Debug, Default)]
struct Joint {
    /// What they hold together, in newtons; 0 for the piece that is all of the ship.
    holds: f64,
    /// Their middle in the plane, and how far they spread about it (uu, vv, uv), both by what each holds.
    middle: [f64; 2],
    spread: [f64; 3],
    min: [f64; 2],
    max: [f64; 2],
}

/// A piece beyond a plane.
#[derive(Clone, Copy, Debug)]
struct Piece {
    /// The piece beyond the plane before that this one is a part of, or [`NONE`].
    whole: u32,
    layer: i32,
    blocks: u32,
    mass: f64,
    /// Σ m r, and Σ m r rᵀ.
    first: Vector,
    second: Symmetric,
    joint: Joint,
}

const NONE: u32 = u32::MAX;

/// The pieces beyond all planes along one axis, seen from one side: each comes after all that is a part of it.
struct Tree {
    axis: usize,
    /// Where the planes are of the pieces' blocks: +1 if the piece is below its plane, −1 if it is above.
    way: i32,
    pieces: Vec<Piece>,
    /// The smallest piece each block is in.
    of: Vec<u32>,
}

/// A joint that breaks.
#[derive(Clone, Copy, Debug)]
struct Weak {
    tree: usize,
    piece: u32,
    /// What goes through it, as a multiple of what it holds.
    strain: f64,
}

/// A piece that breaks off: the smaller of the two that a joint held together.
#[derive(Clone, Debug)]
pub(crate) struct Cut {
    /// What was asked of the joint, as a multiple of what it holds.
    pub strain: f64,
    /// The blocks on the one side of the broken faces, and on which side of them those are (−x, +x, −y, +y, −z, +z).
    pub faces: Vec<([i32; 3], u8)>,
    /// The blocks that come off, by their number.
    pub off: Vec<u32>,
}

/// How a rigid body speeds up where it is pushed.
#[derive(Clone, Copy)]
struct Response {
    center: Vector,
    faster: Vector,
    turning: Vector,
    spin: Vector,
}

impl Response {
    fn at(&self, place: Vector) -> Vector {
        let arm = place - self.center;
        self.faster + self.turning.cross(arm) + self.spin.cross(self.spin.cross(arm))
    }
}

/// Finds the root of `i`, and shortens the way there.
fn root(joined: &mut [u32], mut i: u32) -> u32 {
    while joined[i as usize] != i {
        let next = joined[joined[i as usize] as usize];
        joined[i as usize] = next;
        i = next;
    }
    i
}

/// Which block is where.
struct Cells {
    min: [i32; 3],
    size: [usize; 3],
    block: Vec<u32>,
}

impl Cells {
    fn of(lumps: &[Lump]) -> Option<Self> {
        let (mut min, mut max) = ([i32::MAX; 3], [i32::MIN; 3]);
        for lump in lumps {
            for i in 0..3 {
                min[i] = min[i].min(lump.pos[i]);
                max[i] = max[i].max(lump.pos[i]);
            }
        }
        let size = [0, 1, 2].map(|i| (i64::from(max[i]) - i64::from(min[i]) + 1) as usize);
        let count = size
            .iter()
            .try_fold(1usize, |n, &s| n.checked_mul(s))
            .filter(|&n| n <= MOST_CELLS)?;
        let mut cells = Self {
            min,
            size,
            block: vec![NONE; count],
        };
        for (i, lump) in lumps.iter().enumerate() {
            let at = cells.index(lump.pos).expect("the box is around it");
            cells.block[at] = i as u32;
        }
        Some(cells)
    }

    fn index(&self, pos: [i32; 3]) -> Option<usize> {
        let mut at = 0;
        for i in [1, 2, 0] {
            let c = pos[i].wrapping_sub(self.min[i]);
            if c < 0 || c as usize >= self.size[i] {
                return None;
            }
            at = at * self.size[i] + c as usize;
        }
        Some(at)
    }

    fn at(&self, pos: [i32; 3]) -> Option<u32> {
        self.index(pos)
            .map(|i| self.block[i])
            .filter(|&b| b != NONE)
    }
}

/// How `lumps` hold together.
pub(crate) struct Frame {
    cells: Cells,
    trees: Vec<Tree>,
    /// For each piece of the tree at hand, what pushes on it: the force, and the torque about the ship's middle.
    pushed: Vec<(Vector, Vector)>,
}

fn next(mut pos: [i32; 3], axis: usize, way: i32) -> [i32; 3] {
    pos[axis] += way;
    pos
}

impl Tree {
    fn new(lumps: &[Lump], cells: &Cells, order: &[u32], axis: usize, way: i32) -> Self {
        let (u, v) = ((axis + 1) % 3, (axis + 2) % 3);
        let mut tree = Self {
            axis,
            way,
            pieces: Vec::new(),
            of: vec![NONE; lumps.len()],
        };
        let mut joined: Vec<u32> = (0..lumps.len() as u32).collect();
        // Of each root, the piece beyond the last plane; and of each root in this layer, the new one.
        let mut last = vec![NONE; lumps.len()];
        let mut parts: Vec<(u32, u32)> = Vec::new();
        let mut roots: Vec<u32> = Vec::new();
        let mut from = 0;
        while from < order.len() {
            let layer = lumps[order[from] as usize].pos[axis];
            let blocks = order[from..]
                .iter()
                .take_while(|&&i| lumps[i as usize].pos[axis] == layer)
                .count();
            let here = &order[from..from + blocks];
            from += blocks;
            parts.clear();
            for &i in here {
                let pos = lumps[i as usize].pos;
                if let Some(beyond) = cells.at(next(pos, axis, -way)) {
                    let r = root(&mut joined, beyond) as usize;
                    if last[r] != NONE {
                        parts.push((std::mem::replace(&mut last[r], NONE), i));
                    }
                }
            }
            for &i in here {
                let pos = lumps[i as usize].pos;
                for beside in [next(pos, axis, -way), next(pos, u, 1), next(pos, v, 1)] {
                    if let Some(other) = cells.at(beside) {
                        let (a, b) = (root(&mut joined, i), root(&mut joined, other));
                        joined[a.max(b) as usize] = a.min(b);
                    }
                }
            }
            roots.clear();
            for &i in here {
                let r = root(&mut joined, i);
                if last[r as usize] == NONE {
                    last[r as usize] = tree.pieces.len() as u32;
                    roots.push(r);
                    tree.pieces.push(Piece {
                        whole: NONE,
                        layer,
                        blocks: 0,
                        mass: 0.0,
                        first: Vector::ZERO,
                        second: [0.0; 6],
                        joint: Joint {
                            min: [f64::INFINITY; 2],
                            max: [f64::NEG_INFINITY; 2],
                            ..Joint::default()
                        },
                    });
                }
                let id = last[r as usize];
                tree.of[i as usize] = id;
                let lump = &lumps[i as usize];
                let piece = &mut tree.pieces[id as usize];
                let at = lump.center();
                piece.blocks += 1;
                piece.mass += lump.mass;
                piece.first += at * lump.mass;
                let own = square(at, lump.mass);
                for (k, (sum, own)) in piece.second.iter_mut().zip(own).enumerate() {
                    *sum += own + if k < 3 { lump.mass / 12.0 } else { 0.0 };
                }
                if let Some(other) = cells.at(next(lump.pos, axis, way)) {
                    let holds = lump.holds.min(lumps[other as usize].holds);
                    let at = [at[u], at[v]];
                    let joint = &mut piece.joint;
                    joint.holds += holds;
                    for k in 0..2 {
                        joint.middle[k] += holds * at[k];
                        joint.spread[k] += holds * (at[k] * at[k] + 1.0 / 12.0);
                        joint.min[k] = joint.min[k].min(at[k] - 0.5);
                        joint.max[k] = joint.max[k].max(at[k] + 0.5);
                    }
                    joint.spread[2] += holds * at[0] * at[1];
                }
            }
            for &(part, i) in &parts {
                let whole = last[root(&mut joined, i) as usize];
                let part = &mut tree.pieces[part as usize];
                part.whole = whole;
                let part = *part;
                let piece = &mut tree.pieces[whole as usize];
                piece.blocks += part.blocks;
                piece.mass += part.mass;
                piece.first += part.first;
                for (sum, own) in piece.second.iter_mut().zip(part.second) {
                    *sum += own;
                }
            }
        }
        for piece in &mut tree.pieces {
            let joint = &mut piece.joint;
            if joint.holds > 0.0 {
                joint.middle = joint.middle.map(|m| m / joint.holds);
                let [a, b] = joint.middle;
                joint.spread[0] -= joint.holds * a * a;
                joint.spread[1] -= joint.holds * b * b;
                joint.spread[2] -= joint.holds * a * b;
            }
        }
        tree
    }

    fn plane(&self, piece: &Piece) -> f64 {
        f64::from(piece.layer) + if self.way > 0 { 1.0 } else { 0.0 }
    }
}

/// What goes through a joint, worked out so far that each place of it can be asked for.
struct Through {
    middle: [f64; 2],
    /// How much it is pulled apart or pressed together in the middle, and how that changes along both ways; and what
    /// shears it, the same way.
    pull: f64,
    bend: [f64; 2],
    shear: f64,
    twist: f64,
}

impl Through {
    fn of(joint: &Joint, axis: usize, force: Vector, torque: Vector) -> Self {
        let (u, v) = ((axis + 1) % 3, (axis + 2) % 3);
        // Σ holds · s · r = e × T, where s is the strain at r, e the axis and T the torque.
        let bends = [-torque[v], torque[u]];
        let [uu, vv, uv] = joint.spread;
        let whole = (uu * vv - uv * uv).max(1e-9 * uu * vv);
        Self {
            middle: joint.middle,
            pull: (force[axis] / joint.holds).abs(),
            bend: [
                (vv * bends[0] - uv * bends[1]) / whole,
                (uu * bends[1] - uv * bends[0]) / whole,
            ],
            shear: force[u].hypot(force[v]) / joint.holds,
            twist: torque[axis].abs() / (uu + vv),
        }
    }

    /// The strain at a place in the plane.
    fn at(&self, u: f64, v: f64) -> f64 {
        let (a, b) = (u - self.middle[0], v - self.middle[1]);
        let pull = self.pull + (self.bend[0] * a + self.bend[1] * b).abs();
        let shear = self.shear + self.twist * a.hypot(b);
        (pull * pull + 3.0 * shear * shear).sqrt()
    }

    fn worst(&self, min: [f64; 2], max: [f64; 2]) -> f64 {
        [
            [min[0], min[1]],
            [min[0], max[1]],
            [max[0], min[1]],
            [max[0], max[1]],
        ]
        .into_iter()
        .map(|[a, b]| self.at(a, b))
        .fold(0.0, f64::max)
    }
}

impl Frame {
    /// `None` for a ship that is too big and too sparse.
    pub fn new(lumps: &[Lump]) -> Option<Self> {
        let cells = Cells::of(lumps)?;
        let mut trees = Vec::with_capacity(6);
        for axis in 0..3 {
            let mut order: Vec<u32> = (0..lumps.len() as u32).collect();
            order.sort_by_key(|&i| lumps[i as usize].pos[axis]);
            trees.push(Tree::new(lumps, &cells, &order, axis, 1));
            order.reverse();
            trees.push(Tree::new(lumps, &cells, &order, axis, -1));
        }
        Some(Self {
            cells,
            trees,
            pushed: Vec::new(),
        })
    }

    /// The block at `place`, or else the one nearest to it within a block.
    pub fn block_at(&self, lumps: &[Lump], place: Vector) -> Option<u32> {
        let pos = [place.x, place.y, place.z].map(|v| v.floor() as i32);
        self.cells.at(pos).or_else(|| {
            let mut found = None;
            for x in -1..=1 {
                for y in -1..=1 {
                    for z in -1..=1 {
                        if let Some(i) = self.cells.at([pos[0] + x, pos[1] + y, pos[2] + z]) {
                            let far = (lumps[i as usize].center() - place).length_squared();
                            if found.is_none_or(|(best, _)| far < best) {
                                found = Some((far, i));
                            }
                        }
                    }
                }
            }
            found.map(|(_, i)| i)
        })
    }

    /// What `loads` ask of the ship's joints, and what breaks. The ship weighs `mass` with what is in its `tanks` (the
    /// block, its middle and the kilograms), and turns at `spin` in its own frame.
    pub fn strain(
        &mut self,
        lumps: &[Lump],
        mass: &ShipMass,
        spin: Vector,
        loads: &[Load],
        tanks: &[(u32, Vector, f64)],
    ) -> (f64, Vec<Cut>) {
        let mut worst = 0.0f64;
        let mut weak: Vec<Weak> = Vec::new();
        self.strains(lumps, mass, spin, loads, tanks, |tree, piece, strain| {
            worst = worst.max(strain);
            if strain > 1.0 {
                weak.push(Weak {
                    tree,
                    piece,
                    strain,
                });
            }
        });
        if weak.is_empty() {
            return (worst, Vec::new());
        }
        weak.sort_by(|a, b| {
            let first = b.strain.partial_cmp(&a.strain).unwrap_or(Ordering::Equal);
            first.then((a.tree, a.piece).cmp(&(b.tree, b.piece)))
        });
        let mut gone = vec![false; lumps.len()];
        let mut cuts = Vec::new();
        for w in weak {
            if cuts.len() == MOST_CUTS {
                break;
            }
            let tree = &self.trees[w.tree];
            let beyond = tree.within(w.piece);
            let more = 2 * beyond.iter().filter(|&&b| b).count() > lumps.len();
            let off: Vec<u32> = (0..lumps.len() as u32)
                .filter(|&i| beyond[i as usize] != more)
                .collect();
            if off.iter().any(|&i| gone[i as usize]) {
                continue; // it is part of what broke off already, or the other way round
            }
            for &i in &off {
                gone[i as usize] = true;
            }
            let side = 2 * tree.axis as u8 + u8::from(tree.way > 0);
            cuts.push(Cut {
                strain: w.strain,
                faces: tree
                    .faces(w.piece, lumps, &self.cells)
                    .map(|(i, _)| (lumps[i as usize].pos, side))
                    .collect(),
                off,
            });
        }
        (worst, cuts)
    }

    /// As [`Self::strain`], for `each` joint: the number of its tree, that of the piece it holds, and its strain.
    fn strains(
        &mut self,
        lumps: &[Lump],
        mass: &ShipMass,
        spin: Vector,
        loads: &[Load],
        tanks: &[(u32, Vector, f64)],
        mut each: impl FnMut(usize, u32, f64),
    ) {
        let center = Vector::from_array(mass.center);
        let (mut force, mut torque) = (Vector::ZERO, Vector::ZERO);
        for load in loads {
            force += load.force;
            torque += (load.at - center).cross(load.force);
        }
        let own = |v: Vector| crate::steering::times(&mass.inertia, v);
        let response = Response {
            center,
            faster: force / mass.mass,
            turning: solve(&mass.inertia, torque - spin.cross(own(spin))),
            spin,
        };
        let pushes: Vec<(u32, Vector, Vector)> = loads
            .iter()
            .map(|load| (load.block, load.at, load.force))
            .chain(
                tanks
                    .iter()
                    .map(|&(block, at, mass)| (block, at, response.at(at) * -mass)),
            )
            .map(|(block, at, force)| (block, force, (at - center).cross(force)))
            .collect();
        for (t, tree) in self.trees.iter().enumerate() {
            let pushed = &mut self.pushed;
            pushed.clear();
            pushed.resize(tree.pieces.len(), (Vector::ZERO, Vector::ZERO));
            for &(block, force, torque) in &pushes {
                let sum = &mut pushed[tree.of[block as usize] as usize];
                sum.0 += force;
                sum.1 += torque;
            }
            for (i, piece) in tree.pieces.iter().enumerate() {
                let (force, torque) = pushed[i];
                if piece.whole != NONE {
                    let sum = &mut pushed[piece.whole as usize];
                    sum.0 += force;
                    sum.1 += torque;
                }
                let joint = &piece.joint;
                if joint.holds <= 0.0 {
                    continue;
                }
                let through = piece.through(tree, &response, force, torque);
                let mut strain = through.worst(joint.min, joint.max);
                if strain > 1.0 {
                    strain = tree.exactly(i as u32, lumps, &self.cells, &through);
                }
                each(t, i as u32, strain);
            }
        }
    }
}

impl Piece {
    /// What goes through its joint if this `force` and `torque` (about the ship's middle) push on it.
    fn through(&self, tree: &Tree, response: &Response, force: Vector, torque: Vector) -> Through {
        let c = response.center;
        let first = self.first - c * self.mass;
        // Σ m d dᵀ about the ship's middle.
        let mut second = self.second;
        let (own, moved) = (
            square(c, self.mass),
            [
                2.0 * self.first.x * c.x,
                2.0 * self.first.y * c.y,
                2.0 * self.first.z * c.z,
                self.first.y * c.z + self.first.z * c.y,
                self.first.z * c.x + self.first.x * c.z,
                self.first.x * c.y + self.first.y * c.x,
            ],
        );
        for k in 0..6 {
            second[k] += own[k] - moved[k];
        }
        let (turning, spin) = (response.turning, response.spin);
        let needs =
            response.faster * self.mass + turning.cross(first) + spin.cross(spin.cross(first));
        let turns = first.cross(response.faster) + turning * (second[0] + second[1] + second[2])
            - times(&second, turning)
            + times(&second, spin).cross(spin);
        let through = needs - force;
        let (u, v) = ((tree.axis + 1) % 3, (tree.axis + 2) % 3);
        let mut middle = Vector::ZERO;
        middle[tree.axis] = tree.plane(self);
        middle[u] = self.joint.middle[0];
        middle[v] = self.joint.middle[1];
        let about = turns - torque - (middle - c).cross(through);
        Through::of(&self.joint, tree.axis, through, about)
    }
}

impl Tree {
    /// The blocks of `piece` at its plane that have another beyond that, and what the two hold.
    fn faces<'a>(
        &'a self,
        piece: u32,
        lumps: &'a [Lump],
        cells: &'a Cells,
    ) -> impl Iterator<Item = (u32, f64)> + 'a {
        let of = self.of.iter().enumerate();
        of.filter(move |&(_, &p)| p == piece)
            .filter_map(move |(i, _)| {
                let other = cells.at(next(lumps[i].pos, self.axis, self.way))?;
                Some((i as u32, lumps[i].holds.min(lumps[other as usize].holds)))
            })
    }

    fn exactly(&self, piece: u32, lumps: &[Lump], cells: &Cells, through: &Through) -> f64 {
        let (u, v) = ((self.axis + 1) % 3, (self.axis + 2) % 3);
        self.faces(piece, lumps, cells)
            .map(|(i, _)| {
                let at = lumps[i as usize].center();
                let (min, max) = ([at[u] - 0.5, at[v] - 0.5], [at[u] + 0.5, at[v] + 0.5]);
                through.worst(min, max)
            })
            .fold(0.0, f64::max)
    }

    /// Whether each block is in `piece`.
    fn within(&self, piece: u32) -> Vec<bool> {
        let mut inside = vec![false; self.pieces.len()];
        inside[piece as usize] = true;
        // What a piece is a part of comes after it.
        for i in (0..piece as usize).rev() {
            let whole = self.pieces[i].whole;
            inside[i] = whole != NONE && inside[whole as usize];
        }
        self.of.iter().map(|&p| inside[p as usize]).collect()
    }
}

/// `m`⁻¹ `v` for a symmetric `m`.
fn solve(m: &[[f64; 3]; 3], v: Vector) -> Vector {
    let row = |i: usize| Vector::new(m[i][0], m[i][1], m[i][2]);
    let (a, b, c) = (row(0), row(1), row(2));
    let whole = a.dot(b.cross(c));
    if whole.abs() < f64::MIN_POSITIVE {
        return Vector::ZERO;
    }
    (b.cross(c) * v.x + c.cross(a) * v.y + a.cross(b) * v.z) / whole
}

/// The blocks of a ship as its strength needs them.
pub(crate) fn lumps(blocks: &[ShipBlock]) -> Vec<Lump> {
    blocks.iter().map(Lump::of).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::blocks::mass_of;

    const G: f64 = 9.81;

    fn block(pos: [i32; 3], mass: f64, strength: f64) -> ShipBlock {
        ShipBlock {
            strength,
            ..ShipBlock::full(pos, mass)
        }
    }

    fn loaded(blocks: &[ShipBlock], pushes: &[(Vector, Vector)], spin: Vector) -> (f64, Vec<Cut>) {
        let lumps = lumps(blocks);
        let mut frame = Frame::new(&lumps).unwrap();
        assert_eq!(frame.trees[0].way, -frame.trees[1].way);
        let loads: Vec<Load> = pushes
            .iter()
            .map(|&(at, force)| Load {
                block: frame.block_at(&lumps, at).unwrap(),
                at,
                force,
                touch: false,
            })
            .collect();
        frame.strain(&lumps, &mass_of(blocks), spin, &loads, &[])
    }

    fn close(a: f64, b: f64) {
        assert!(
            (a - b).abs() < 1e-6 * b.abs().max(1e-9),
            "{a} instead of {b}"
        );
    }

    #[test]
    fn a_beam_held_in_its_middle_bends_as_the_books_say() {
        // 21 blocks of 500 kg long, held up in the middle: 10 hang out on each side.
        let beam: Vec<_> = (0..21).map(|x| block([x, 0, 0], 500.0, 1e6)).collect();
        let up = (Vector::new(10.5, 0.0, 0.5), Vector::Y * (21.0 * 500.0 * G));
        let (strain, cuts) = loaded(&beam, &[up], Vector::ZERO);
        let (length, weight): (f64, f64) = (10.0, 500.0 * G);
        let bend = weight * length * length / 2.0 * 6.0;
        let shear = weight * length;
        close(strain, (bend * bend + 3.0 * shear * shear).sqrt() / 1e6);
        assert!(cuts.is_empty() == (strain <= 1.0));
    }

    #[test]
    fn it_breaks_where_most_is_asked_and_both_wings_do() {
        let mut wings: Vec<_> = (0..41).map(|x| block([x, 0, 0], 500.0, 3e6)).collect();
        wings.push(block([20, 1, 0], 500.0, 3e6));
        let up = (
            Vector::new(20.5, 0.0, 0.5),
            Vector::Y * (42.0 * 500.0 * G * 3.0),
        );
        let (strain, cuts) = loaded(&wings, &[up], Vector::ZERO);
        assert!(strain > 1.0, "{strain}");
        assert_eq!(cuts.len(), 2);
        for cut in cuts {
            assert_eq!(cut.off.len(), 20);
            assert_eq!(cut.faces.len(), 1);
            let (pos, side) = cut.faces[0];
            assert!(matches!(
                (pos, side),
                ([19, 0, 0], 1) | ([20, 0, 0], 1) | ([20, 0, 0], 0) | ([21, 0, 0], 0)
            ));
        }
    }

    #[test]
    fn weight_alone_and_a_free_fall_ask_nothing() {
        let beam: Vec<_> = (0..30).map(|x| block([x, 0, 0], 500.0, 1.0)).collect();
        assert_eq!(loaded(&beam, &[], Vector::ZERO).0, 0.0);
    }

    #[test]
    fn a_tower_is_pressed_together_most_at_its_foot() {
        let tower: Vec<_> = (0..30)
            .flat_map(|y| [[0, y, 0], [1, y, 0], [0, y, 1], [1, y, 1]])
            .map(|pos| block(pos, 1000.0, 1e7))
            .collect();
        let quarter = Vector::Y * (30.0 * 1000.0 * G);
        let feet = [[0.5, 0.5], [1.5, 0.5], [0.5, 1.5], [1.5, 1.5]]
            .map(|[x, z]| (Vector::new(x, 0.0, z), quarter));
        let (strain, _) = loaded(&tower, &feet, Vector::ZERO);
        close(strain, 29.0 * 1000.0 * G / 1e7);
    }

    #[test]
    fn a_spinning_ship_is_pulled_apart() {
        // Two halves of 10 blocks: each pulls at the middle with m ω² r.
        let beam: Vec<_> = (0..20).map(|x| block([x, 0, 0], 300.0, 1e6)).collect();
        let (strain, _) = loaded(&beam, &[], Vector::Y * 2.0);
        close(strain, 3000.0 * 4.0 * 5.0 / 1e6);
    }

    #[test]
    fn full_tanks_count() {
        let pole: Vec<_> = (0..5).map(|y| block([0, y, 0], 100.0, 1e6)).collect();
        let lumps = lumps(&pole);
        let mut frame = Frame::new(&lumps).unwrap();
        let full = Vector::new(0.5, 4.5, 0.5);
        let dry = mass_of(&pole);
        let whole = dry.mass + 1000.0;
        let mass = ShipMass {
            mass: whole,
            center: [
                0.5,
                (dry.mass * dry.center[1] + 1000.0 * full.y) / whole,
                0.5,
            ],
            ..dry
        };
        let load = Load {
            block: 0,
            at: Vector::new(0.5, 0.0, 0.5),
            force: Vector::Y * whole * 20.0,
            touch: true,
        };
        let (strain, _) = frame.strain(&lumps, &mass, Vector::ZERO, &[load], &[(4, full, 1000.0)]);
        close(strain, 1400.0 * 20.0 / 1e6);
    }

    #[test]
    fn what_goes_through_adds_up_from_both_sides() {
        // Whatever a tangled ship is loaded with, the piece above a plane and that below it tell the same story.
        let mut blocks = Vec::new();
        for x in 0..7 {
            for y in 0..5 {
                for z in 0..6 {
                    if (x * 7 + y * 3 + z * 5) % 11 < 7 || y == 2 {
                        blocks.push(block([x, y, z], 200.0 + f64::from(x * 90 + z * 40), 1e6));
                    }
                }
            }
        }
        let pushes = [
            (Vector::new(0.5, 2.5, 0.5), Vector::new(3e4, 9e4, -2e4)),
            (Vector::new(6.5, 2.5, 5.5), Vector::new(-7e4, 2e4, 5e4)),
            (Vector::new(3.5, 2.5, 2.5), Vector::new(1e4, -6e4, 1e4)),
        ];
        let lumps = lumps(&blocks);
        let mut frame = Frame::new(&lumps).unwrap();
        assert_eq!(frame.trees[0].way, -frame.trees[1].way);
        let loads: Vec<Load> = pushes
            .iter()
            .map(|&(at, force)| Load {
                block: frame.block_at(&lumps, at).unwrap(),
                at,
                force,
                touch: false,
            })
            .collect();
        let mass = mass_of(&blocks);
        let spin = Vector::new(0.4, -0.7, 0.2);
        let mut found = Vec::new();
        frame.strains(&lumps, &mass, spin, &loads, &[], |t, p, s| {
            found.push((t, p, s))
        });
        // Joints between just two pieces are looked at from both sides.
        let mut alike = 0;
        for t in (0..6).step_by(2) {
            for plane in 0..7 {
                let [a, b] = [t, t + 1].map(|t| {
                    let at = |p: u32| {
                        let piece = &frame.trees[t].pieces[p as usize];
                        piece.layer + i32::from(frame.trees[t].way > 0)
                    };
                    let here = found.iter().filter(|f| f.0 == t && at(f.1) == plane);
                    here.map(|f| f.2).collect::<Vec<f64>>()
                });
                if let ([a], [b]) = (&a[..], &b[..]) {
                    close(*a, *b);
                    assert!(*a > 1e-3, "{a}");
                    alike += 1;
                }
            }
        }
        assert!(alike > 3, "{alike}");
    }
}
