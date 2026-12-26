//! A ship in the water, step by step: what flows into it, what holds it up, and what slows it down.

use crate::blocks::ShipBlock;
use crate::hull::{Hull, OUTSIDE, Opening, Space};
use crate::level::{self, Below};
use crate::six::Six;
use crate::strength::Lump;
use crate::walls::Walls;
use crate::water::{Surface, Water};
use rapier3d_f64::prelude::{Pose, Vector};
use std::sync::Arc;
use std::sync::atomic::{AtomicU32, Ordering};

/// Kilograms per cubic metre.
pub const WATER_DENSITY: f64 = 1000.0;
/// A propeller stops pushing a ship that goes this fast the way it pushes, in m/s.
pub const PROPELLER_SPEED: f64 = 20.0;
/// How much of what an opening could let through gets through: the stream narrows behind it.
const NARROWING: f64 = 0.6;
/// How hard water pushes back on skin that moves into it, and pulls on skin that moves away, as shares of ½ρv².
const PUSH: f64 = 1.0;
const PULL: f64 = 0.3;
/// How hard it holds skin that slides along it.
const SLIDE: f64 = 0.004;
/// How hard it pushes a rudder aside, for each unit of the sine of the angle it meets it at.
const RUDDER: f64 = 3.0;
/// Skin that hardly moves makes waves, which slow it as if it moved this much faster, in m/s: sideways, and up and
/// down, which makes far bigger ones. Without them a ship would rock for ever.
const WAVES: f64 = 0.6;
const HEAVES: f64 = 3.0;
/// Levels nearer than this are the same, in blocks.
const SAME: f64 = 1e-6;

/// A propeller, in the ship's frame.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Propeller {
    pub point: [f64; 3],
    /// What it pushes the ship with at a standstill, in newtons.
    pub push: [f64; 3],
}

/// A rudder: a plate that the water flows past, in the ship's frame.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Rudder {
    pub point: [f64; 3],
    /// Across the plate, a unit vector.
    pub normal: [f64; 3],
    /// In m².
    pub area: f64,
}

/// Water in a tank, in the ship's frame.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Ballast {
    pub point: [f64; 3],
    /// In kilograms.
    pub mass: f64,
}

/// A pump, which empties the spaces beside its block over the side.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Pump {
    /// The middle of its block, in the ship's frame.
    pub point: [f64; 3],
    /// In m³/s.
    pub rate: f64,
}

/// What a ship has to work with in the water.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Fittings {
    pub propellers: Vec<Propeller>,
    pub rudders: Vec<Rudder>,
    pub ballast: Vec<Ballast>,
    pub pumps: Vec<Pump>,
}

impl Fittings {
    /// How many parts it has.
    pub fn len(&self) -> usize {
        self.propellers.len() + self.rudders.len() + self.ballast.len() + self.pumps.len()
    }

    pub fn is_empty(&self) -> bool {
        self.len() == 0
    }

    pub(crate) fn is_valid(&self) -> bool {
        let finite = |v: &[f64; 3]| v.iter().all(|x| x.is_finite());
        let amount = |v: f64| v.is_finite() && v >= 0.0;
        self.propellers
            .iter()
            .all(|p| finite(&p.point) && finite(&p.push))
            && self.rudders.iter().all(|r| {
                let length: f64 = r.normal.iter().map(|v| v * v).sum();
                finite(&r.point) && (0.99..=1.01).contains(&length) && amount(r.area)
            })
            && self
                .ballast
                .iter()
                .all(|b| finite(&b.point) && amount(b.mass))
            && self
                .pumps
                .iter()
                .all(|p| finite(&p.point) && amount(p.rate))
    }

    fn drives(&self) -> bool {
        self.propellers.iter().any(|p| p.push != [0.0; 3])
    }
}

/// How a ship lies in the water.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Afloat {
    /// How high the water stands in the world where the ship's middle is; −∞ if there is none around it.
    pub surface: f64,
    /// What the ship displaces, in m³.
    pub displaced: f64,
    /// What it would displace if it were all under water and dry inside, in m³. 0 until it first met water.
    pub capacity: f64,
    /// The water inside it, in m³, without what is in tanks.
    pub aboard: f64,
    /// What its pumps throw out of its spaces, in m³/s.
    pub pumped: f64,
    /// A number of its own for each list of [`World::ship_spaces`](crate::World::ship_spaces); 0 until the ship first
    /// met water.
    pub hull: u32,
}

impl Afloat {
    const NOT: Self = Self {
        surface: f64::NEG_INFINITY,
        displaced: 0.0,
        capacity: 0.0,
        aboard: 0.0,
        pumped: 0.0,
        hull: 0,
    };

    /// Whether the ship is in the water.
    pub(crate) fn wet(&self) -> bool {
        self.displaced > 0.0
    }
}

/// What water does to a ship in one step.
pub(crate) struct Effect {
    /// Newtons, in the world's frame.
    pub force: Vector,
    /// N·m about the centre of mass, in the world's frame.
    pub torque: Vector,
    /// The mass of the water that moves with the ship.
    pub mass: Six,
    /// The force against the ship's motion, for each m/s and rad/s of it.
    pub drag: Six,
    /// Nothing runs, and nothing pushes the ship along.
    pub still: bool,
}

/// How a ship moves: about its centre of mass, in the world's frame.
#[derive(Clone, Copy)]
pub(crate) struct Moving {
    pub center: Vector,
    pub velocity: Vector,
    pub spin: Vector,
}

/// How high a point of the ship is, and which way is up in its frame.
#[derive(Clone, Copy)]
struct Tilt {
    base: f64,
    up: [f64; 3],
}

impl Tilt {
    fn of(pose: &Pose) -> Self {
        let up = pose.rotation.inverse() * Vector::Y;
        Self {
            base: pose.translation.y,
            up: [up.x, up.y, up.z],
        }
    }

    fn height(&self, p: [f64; 3]) -> f64 {
        self.base + self.up[0] * p[0] + self.up[1] * p[1] + self.up[2] * p[2]
    }

    /// How much higher a box of this size gets along each of its edges.
    fn rise(&self, size: [f64; 3]) -> [f64; 3] {
        [0, 1, 2].map(|i| self.up[i] * size[i])
    }
}

/// How far a box reaches above and below its middle.
fn half(rise: [f64; 3]) -> f64 {
    (rise[0].abs() + rise[1].abs() + rise[2].abs()) / 2.0
}

fn vector(v: [f64; 3]) -> Vector {
    Vector::new(v[0], v[1], v[2])
}

fn volume(size: [f64; 3]) -> f64 {
    size[0] * size[1] * size[2]
}

/// The centre of the part of a box that is under water.
fn middle(center: [f64; 3], size: [f64; 3], part: &Below) -> Vector {
    vector([0, 1, 2].map(|i| center[i] + size[i] * part.center[i]))
}

/// Splits a box into cells about a block long and calls `f` with the centre and size of each.
fn each_cell(center: [f64; 3], size: [f64; 3], mut f: impl FnMut([f64; 3], [f64; 3])) {
    let n = size.map(|v| (v - 1e-6).ceil().max(1.0) as usize);
    let cell = [0, 1, 2].map(|i| size[i] / n[i] as f64);
    let at = |i: usize, k: usize| center[i] - size[i] / 2.0 + cell[i] * (k as f64 + 0.5);
    for y in 0..n[1] {
        for z in 0..n[2] {
            for x in 0..n[0] {
                f([at(0, x), at(1, y), at(2, z)], cell);
            }
        }
    }
}

/// The next [`Afloat::hull`].
fn next_number() -> u32 {
    static LAST: AtomicU32 = AtomicU32::new(0);
    LAST.fetch_add(1, Ordering::Relaxed).wrapping_add(1).max(1)
}

/// The hull of a ship that has met water, and the water in it.
struct Wet {
    hull: Arc<Hull>,
    /// In each space, in m³.
    water: Vec<f64>,
    // What follows is worked out anew each step.
    /// How high each space's centre is.
    middle: Vec<f64>,
    /// How much higher each space gets along each of its edges.
    rise: Vec<[f64; 3]>,
    /// How high the water in each space stands; its lowest point if it has none.
    level: Vec<f64>,
    /// How high the water in each full space would rise if it could: what presses it out. −∞ in others.
    press: Vec<f64>,
    /// The order the openings are worked through in while some space is full.
    order: Vec<(f64, u32)>,
    /// The walls that keep water out, once they matter.
    walls: Option<Walls>,
}

/// How a ship meets water.
pub(crate) struct Floating {
    /// The ship's blocks, until its hull is asked for.
    blocks: Vec<ShipBlock>,
    hull: Option<Arc<Hull>>,
    /// The box around them, in the ship's frame.
    center: [f64; 3],
    size: [f64; 3],
    wet: Option<Wet>,
    /// The water it starts with, in m³ at places in its frame, until it first meets water.
    start: Vec<([f64; 3], f64)>,
    fittings: Fittings,
    surface: Surface,
    /// What `surface` was found for: the water's version and the blocks around the ship.
    seen: Option<(u64, [i64; 3], [i64; 3])>,
    afloat: Afloat,
}

impl Floating {
    pub fn new(blocks: &[ShipBlock]) -> Self {
        let (mut min, mut max) = ([f64::INFINITY; 3], [f64::NEG_INFINITY; 3]);
        for b in blocks {
            for i in 0..3 {
                min[i] = min[i].min(f64::from(b.pos[i]));
                max[i] = max[i].max(f64::from(b.pos[i]) + 1.0);
            }
        }
        Self {
            blocks: blocks.to_vec(),
            hull: None,
            center: [0, 1, 2].map(|i| (min[i] + max[i]) / 2.0),
            size: [0, 1, 2].map(|i| max[i] - min[i]),
            wet: None,
            start: Vec::new(),
            fittings: Fittings::default(),
            surface: Surface::None,
            seen: None,
            afloat: Afloat::NOT,
        }
    }

    pub fn afloat(&self) -> Afloat {
        self.afloat
    }

    /// How water, and air, meet the ship: worked out when it is first asked for.
    pub fn hull(&mut self) -> Arc<Hull> {
        let blocks = &mut self.blocks;
        self.hull
            .get_or_insert_with(|| Arc::new(Hull::new(&std::mem::take(blocks))))
            .clone()
    }

    /// How far the ship reaches from its middle.
    pub fn reach(&self) -> f64 {
        vector(self.size).length() / 2.0
    }

    /// Puts parts to work; false if they already do just that.
    pub fn fit(&mut self, fittings: &Fittings) -> bool {
        let new = self.fittings != *fittings;
        if new {
            self.fittings = fittings.clone();
        }
        new
    }

    pub fn is_driven(&self) -> bool {
        self.fittings.drives()
    }

    /// Fills the ship's inside with `water` (m³ at places in the ship's frame), and nothing else.
    pub fn fill(&mut self, water: &[([f64; 3], f64)]) {
        match &mut self.wet {
            None => self.start = water.to_vec(),
            Some(wet) => {
                wet.water.fill(0.0);
                wet.pour(water);
            }
        }
    }

    /// The water in each of the ship's spaces that has any, in m³, and the middle of the space.
    pub fn water(&self) -> Vec<([f64; 3], f64)> {
        match &self.wet {
            None => self.start.clone(),
            Some(wet) => wet
                .hull
                .spaces
                .iter()
                .zip(&wet.water)
                .filter(|(_, w)| **w > 0.0)
                .map(|(s, w)| (s.center, *w))
                .collect(),
        }
    }

    /// The spaces inside the ship, once it has met water.
    pub fn spaces(&self) -> &[Space] {
        self.wet.as_ref().map_or(&[], |wet| &wet.hull.spaces)
    }

    /// How high water stands in each of [`Self::spaces`], from its middle: −∞ if it is dry and ∞ if it is full.
    pub fn levels(&self) -> impl Iterator<Item = f64> {
        self.wet.iter().flat_map(|wet| {
            (0..wet.water.len()).map(|i| {
                if wet.water[i] <= 0.0 {
                    f64::NEG_INFINITY
                } else if wet.is_full(i) {
                    f64::INFINITY
                } else {
                    wet.level[i] - wet.middle[i]
                }
            })
        })
    }

    /// Finds the world's water around the ship at `pose`; false if there is none.
    fn look(&mut self, pose: &Pose, water: &Water) -> bool {
        if water.is_empty() {
            self.surface = Surface::None;
            self.seen = None;
            return false;
        }
        let center = pose.transform_point(vector(self.center));
        let center = [center.x, center.y, center.z];
        let axes = [Vector::X, Vector::Y, Vector::Z].map(|axis| {
            let a = pose.rotation.inverse() * axis;
            half([a.x * self.size[0], a.y * self.size[1], a.z * self.size[2]])
        });
        let min = [0, 1, 2].map(|i| (center[i] - axes[i]).floor() as i64);
        let max = [0, 1, 2].map(|i| (center[i] + axes[i]).floor() as i64);
        let now = (water.version, min, max);
        if self.seen != Some(now) {
            self.surface = water.over(min, max);
            self.seen = Some(now);
        }
        !matches!(self.surface, Surface::None)
    }

    /// The same for the part of the ship at `pose` that is made of `blocks`: the water in there is where it was.
    pub fn part(&mut self, blocks: &[ShipBlock], pose: &Pose, water: &Water) -> Self {
        let mut next = Self::new(blocks);
        next.fittings = self.fittings.clone();
        next.start = self.start.clone();
        if let Some(old) = &mut self.wet {
            next.look(pose, water);
            old.tilt(&Tilt::of(pose));
            let hull = next.hull();
            next.afloat = Afloat {
                capacity: hull.capacity(),
                hull: next_number(),
                ..self.afloat
            };
            next.wet = Some(Wet::after(hull, old, pose, &next.surface));
        }
        next
    }

    /// What the water does to the ship at `pose` over the next `dt` seconds; `None` if there is none.
    pub fn step(
        &mut self,
        pose: &Pose,
        moving: &Moving,
        water: &Water,
        gravity: f64,
        dt: f64,
    ) -> Option<Effect> {
        let near = self.look(pose, water);
        if self.wet.is_none() {
            if !near && self.start.is_empty() && self.fittings.ballast.is_empty() {
                return None;
            }
            let hull = self.hull();
            self.afloat.capacity = hull.capacity();
            self.afloat.hull = next_number();
            let mut wet = Wet::new(hull);
            wet.pour(&std::mem::take(&mut self.start));
            self.wet = Some(wet);
        }
        let wet = self.wet.as_mut()?;
        if !near && self.fittings.ballast.is_empty() && wet.water.iter().all(|&w| w <= 0.0) {
            self.afloat = Afloat {
                capacity: self.afloat.capacity,
                hull: self.afloat.hull,
                ..Afloat::NOT
            };
            return None;
        }
        let tilt = Tilt::of(pose);
        wet.tilt(&tilt);
        let pumped = wet.pump(&self.fittings.pumps, dt);
        let flowed = wet.flow(&self.surface, pose, &tilt, gravity, dt);
        let mut effect = Effect {
            still: pumped + flowed < 1e-5 && !self.fittings.drives(),
            ..Effect::NOTHING
        };
        let displaced = wet.lift(&self.surface, pose, moving, &tilt, gravity, &mut effect);
        for b in &self.fittings.ballast {
            let arm = pose.transform_point(vector(b.point)) - moving.center;
            effect.carry(arm, b.mass, gravity);
        }
        wet.resist(&self.surface, self.size, pose, moving, &tilt, &mut effect);
        wet.work(&self.fittings, &self.surface, pose, moving, &mut effect);
        let at = pose.transform_point(vector(self.center));
        self.afloat = Afloat {
            surface: self.surface.at(at.x, at.z),
            displaced,
            capacity: self.afloat.capacity,
            aboard: wet.aboard(),
            pumped: pumped / dt,
            hull: self.afloat.hull,
        };
        Some(effect)
    }
}

/// Walls that give in to the water at once, at most.
const GIVE_IN: usize = 4;

impl Floating {
    /// How much water presses on the ship's walls, as a share of what the weakest holds, and those that give in to it.
    /// The ship is made of `lumps`. Call it after [`Self::step`].
    pub fn press(
        &mut self,
        lumps: &[Lump],
        pose: &Pose,
        moving: &Moving,
        gravity: f64,
    ) -> (f64, Vec<[i32; 3]>) {
        let Some(wet) = self.wet.as_mut().filter(|_| self.afloat.wet()) else {
            return (0.0, Vec::new());
        };
        let reach = vector(self.size).length() / 2.0;
        let at = pose.transform_point(vector(self.center));
        let fast = moving.velocity.length() + moving.spin.length() * 2.0 * reach;
        let weight = WATER_DENSITY * gravity;
        let ram = |speed: f64| WATER_DENSITY / 2.0 * speed * speed;
        let most = weight * (self.surface.at(at.x, at.z) - at.y + reach).max(0.0) + ram(fast);
        if wet.walls.as_ref().is_some_and(|w| most < w.least * 0.4) {
            return (0.0, Vec::new());
        }
        wet.press(lumps, &self.surface, pose, moving, weight, ram)
    }
}

impl Wet {
    fn press(
        &mut self,
        lumps: &[Lump],
        surface: &Surface,
        pose: &Pose,
        moving: &Moving,
        weight: f64,
        ram: impl Fn(f64) -> f64,
    ) -> (f64, Vec<[i32; 3]>) {
        let hull = self.hull.clone();
        let walls = self.walls.get_or_insert_with(|| Walls::of(&hull, lumps));
        // Air that can't get out is pressed together until it holds the water off at the highest opening.
        let mut air = vec![f64::INFINITY; hull.spaces.len()];
        for o in &hull.openings {
            let space = match (o.from, o.to) {
                (s, OUTSIDE) | (OUTSIDE, s) => s,
                _ => continue,
            };
            let at = pose.transform_point(vector(o.center));
            let deep = (surface.at(at.x, at.z) - at.y).max(0.0);
            let shared = &mut air[walls.air[space as usize] as usize];
            *shared = shared.min(weight * deep);
        }
        let mut worst = 0.0f64;
        let mut weak: Vec<(f64, [i32; 3])> = Vec::new();
        for wall in &walls.list {
            let at = pose.transform_point(wall.at);
            let deep = surface.at(at.x, at.z) - at.y;
            let mut outside = weight * deep.max(0.0);
            if deep > -0.5 {
                let out = pose.rotation * wall.out;
                let speed = moving.velocity + moving.spin.cross(at - moving.center);
                outside += ram(speed.dot(out).max(0.0));
            }
            let i = wall.inside as usize;
            let shared = air[walls.air[i] as usize];
            let shared = if shared.is_finite() { shared } else { 0.0 };
            let inside = if self.water[i] > 0.0 {
                shared.max(weight * (self.level[i].max(self.press[i]) - at.y))
            } else {
                shared
            };
            let strain = (outside - inside).abs() / wall.holds;
            worst = worst.max(strain);
            if strain > 1.0 {
                weak.push((strain, wall.cell));
            }
        }
        weak.sort_by(|a, b| b.0.total_cmp(&a.0).then(a.1.cmp(&b.1)));
        weak.dedup_by_key(|w| w.1);
        weak.truncate(GIVE_IN);
        (worst, weak.into_iter().map(|w| w.1).collect())
    }
}

impl Effect {
    pub const NOTHING: Self = Self {
        force: Vector::ZERO,
        torque: Vector::ZERO,
        mass: Six::ZERO,
        drag: Six::ZERO,
        still: true,
    };

    /// Adds a mass that moves with the ship and weighs on it at `arm`.
    fn carry(&mut self, arm: Vector, mass: f64, gravity: f64) {
        let weight = Vector::NEG_Y * (mass * gravity);
        self.force += weight;
        self.torque += arm.cross(weight);
        self.mass.point(arm, mass);
    }

    pub fn push(&mut self, arm: Vector, force: Vector) {
        self.force += force;
        self.torque += arm.cross(force);
    }
}

impl Wet {
    fn new(hull: Arc<Hull>) -> Self {
        let n = hull.spaces.len();
        Self {
            hull,
            water: vec![0.0; n],
            middle: vec![0.0; n],
            rise: vec![[0.0; 3]; n],
            level: vec![0.0; n],
            press: vec![f64::NEG_INFINITY; n],
            order: Vec::new(),
            walls: None,
        }
    }

    /// The hull that `old` has become: each cell has as much water as it had. Where a block was, there is none.
    fn after(hull: Arc<Hull>, old: &Self, pose: &Pose, surface: &Surface) -> Self {
        let mut wet = Self::new(hull);
        let tilt = Tilt::of(pose);
        for (s, w) in wet.hull.spaces.iter().zip(&mut wet.water) {
            let part = s.volume / volume(s.size);
            each_cell(s.center, s.size, |p, size| {
                let level = match old.hull.space_at(p) {
                    None => return,
                    Some(OUTSIDE) => {
                        let at = pose.transform_point(vector(p));
                        surface.at(at.x, at.z)
                    }
                    Some(i) if old.water[i as usize] <= 0.0 => return,
                    Some(i) => old.level[i as usize],
                };
                let share = level::share_below(tilt.rise(size), level - tilt.height(p));
                *w += volume(size) * part * share;
            });
            *w = w.min(s.volume);
        }
        wet
    }

    /// Adds `water` where it is, as far as there is room inside the ship.
    fn pour(&mut self, water: &[([f64; 3], f64)]) {
        for (point, amount) in water {
            if let Some(i) = self.hull.space_at(*point) {
                if i != OUTSIDE {
                    let i = i as usize;
                    self.water[i] = (self.water[i] + amount).min(self.hull.spaces[i].volume);
                }
            }
        }
    }

    fn aboard(&self) -> f64 {
        self.water.iter().sum()
    }

    fn is_full(&self, i: usize) -> bool {
        self.water[i] >= self.hull.spaces[i].volume * (1.0 - SAME)
    }

    /// How high the water in space `i` would rise in a pipe.
    fn head(&self, i: usize) -> f64 {
        self.level[i].max(self.press[i])
    }

    /// Finds how high each space is, and the water in it.
    fn tilt(&mut self, tilt: &Tilt) {
        for i in 0..self.water.len() {
            let s = &self.hull.spaces[i];
            self.middle[i] = tilt.height(s.center);
            self.rise[i] = tilt.rise(s.size);
            self.set_level(i);
        }
    }

    fn set_level(&mut self, i: usize) {
        let part = self.water[i] / self.hull.spaces[i].volume;
        self.level[i] = self.middle[i] + level::level_of(self.rise[i], part);
    }

    /// Empties the spaces beside `pumps` for `dt` seconds; what they threw out, in m³.
    fn pump(&mut self, pumps: &[Pump], dt: f64) -> f64 {
        let mut out = 0.0;
        for p in pumps {
            let mut left = p.rate * dt;
            for side in 0..6 {
                let mut at = p.point;
                at[side / 2] += if side % 2 == 0 { -1.0 } else { 1.0 };
                let Some(i) = self.hull.space_at(at).filter(|&i| i != OUTSIDE) else {
                    continue;
                };
                let i = i as usize;
                if left > 0.0 && self.water[i] > 0.0 {
                    let run = left.min(self.water[i]);
                    self.water[i] -= run;
                    left -= run;
                    out += run;
                    self.set_level(i);
                }
            }
        }
        out
    }

    /// Finds what presses on the water in full spaces: at its height, as much runs into a space as out of it. False if
    /// no space is full. It gets closer with each step, and is exact once nothing changes.
    fn find_press(&mut self, sea: &impl Fn(&Opening) -> f64, tilt: &Tilt) -> bool {
        let mut full = Vec::new();
        for i in 0..self.water.len() {
            if self.is_full(i) {
                self.press[i] = self.head(i);
                full.push(i);
            } else {
                self.press[i] = f64::NEG_INFINITY;
            }
        }
        let mut sides: Vec<(f64, f64, f64)> = Vec::new();
        for _ in 0..2 {
            for k in (0..full.len()).chain((0..full.len()).rev()) {
                let i = full[k];
                sides.clear();
                for &o in &self.hull.beside[i] {
                    let o = &self.hull.openings[o as usize];
                    let other = match o.other(i as u32) {
                        OUTSIDE => sea(o),
                        j => self.head(j as usize),
                    };
                    let mid = tilt.height(o.center);
                    sides.push((o.area, mid, other.max(mid)));
                }
                let mut low = self.level[i];
                let mut high = sides.iter().fold(low, |high, s| high.max(s.2));
                // Each m² lets √|Δh| through.
                let gains = |height: f64| {
                    let run = |&(area, mid, other): &(f64, f64, f64)| {
                        let more = other - height.max(mid);
                        area * more.abs().sqrt() * more.signum()
                    };
                    sides.iter().map(run).sum::<f64>() > 0.0
                };
                while high - low > SAME / 8.0 {
                    let height = (low + high) / 2.0;
                    if gains(height) {
                        low = height;
                    } else {
                        high = height;
                    }
                }
                self.press[i] = high;
            }
        }
        !full.is_empty()
    }

    /// Lets water run through the openings for `dt` seconds; how much did, in m³.
    fn flow(&mut self, surface: &Surface, pose: &Pose, tilt: &Tilt, gravity: f64, dt: f64) -> f64 {
        let sea = |o: &Opening| {
            let at = pose.transform_point(vector(o.center));
            surface.at(at.x, at.z)
        };
        // Water goes through full spaces at once: where it leaves them, there is room for what comes in after it. So
        // the openings furthest down the stream come first.
        let pressed = self.find_press(&sea, tilt);
        let mut order = std::mem::take(&mut self.order);
        order.clear();
        if pressed {
            order.extend(self.hull.openings.iter().enumerate().map(|(k, o)| {
                let to = match o.to {
                    OUTSIDE => sea(o),
                    j => self.head(j as usize),
                };
                (self.head(o.from as usize).min(to), k as u32)
            }));
            order.sort_by(|a, b| a.0.total_cmp(&b.0));
        }
        let mut flowed = 0.0;
        let mut vented: Option<Vec<bool>> = None;
        for n in 0..self.hull.openings.len() {
            let k = order.get(n).map_or(n, |(_, k)| *k as usize);
            let o = self.hull.openings[k];
            let a = o.from as usize;
            let rise = tilt.rise(o.size);
            let mid = tilt.height(o.center);
            let (low, high) = (mid - half(rise), mid + half(rise));
            // What runs from one height to another through the part of the opening it reaches: v = √(2 g h).
            let stream = |from: f64, to: f64| {
                let wet = level::share_below(rise, from - mid);
                let depth = from - to.max((low + from.min(high)) / 2.0);
                NARROWING * o.area * wet * (2.0 * gravity * depth.max(0.0)).sqrt() * dt
            };
            if o.to == OUTSIDE {
                let sea = sea(&o);
                let head = self.head(a);
                if sea.max(head) <= low || (sea - head).abs() <= SAME {
                    continue;
                }
                let volume = self.hull.spaces[a].volume;
                let even = volume * level::share_below(self.rise[a], sea - self.middle[a]);
                let run = if sea > head {
                    let more = even - self.water[a];
                    let shut = high <= self.level[a] + SAME && self.press[a] < self.level[a];
                    if more <= 0.0 || shut && !self.can_breathe(&mut vented, a, tilt) {
                        continue;
                    }
                    stream(sea, self.level[a]).min(more)
                } else if head > self.level[a] + SAME {
                    -stream(head, sea).min(self.water[a])
                } else {
                    -stream(head, sea).min((self.water[a] - even).max(0.0))
                };
                self.water[a] += run;
                self.set_level(a);
                flowed += run.abs();
                continue;
            }
            let b = o.to as usize;
            let (x, y) = if self.head(a) > self.head(b) {
                (a, b)
            } else {
                (b, a)
            };
            let room = self.hull.spaces[y].volume - self.water[y];
            let shut = high <= self.level[y] + SAME && self.press[y] < self.level[y];
            if self.water[x] <= 0.0
                || room <= 0.0
                || self.head(x) <= low + SAME
                || self.head(x) <= self.head(y) + SAME
                || shut && !self.can_breathe(&mut vented, y, tilt)
            {
                continue;
            }
            let run = stream(self.head(x), self.level[y])
                .min(self.water[x])
                .min(room);
            if run > 0.0 {
                flowed += self.run(x, y, run, low);
            }
        }
        self.order = order;
        flowed
    }

    /// Moves up to `most` m³ from space `x` to `y`, but not past the point where they stand as high, or where `x`
    /// stands at `low`; how much it moved.
    fn run(&mut self, x: usize, y: usize, most: f64, low: f64) -> f64 {
        let (wx, wy) = (self.water[x], self.water[y]);
        let set = |s: &mut Self, run: f64| {
            s.water[x] = wx - run;
            s.water[y] = wy + run;
            s.set_level(x);
            s.set_level(y);
            s.head(x) >= s.level[y].max(low)
        };
        if set(self, most) {
            return most;
        }
        let (mut good, mut bad) = (0.0, most);
        for _ in 0..12 {
            let run = (good + bad) / 2.0;
            if set(self, run) {
                good = run;
            } else {
                bad = run;
            }
        }
        set(self, good);
        good
    }

    /// True if air can get out of space `i` as water comes in below it.
    fn can_breathe(&self, vented: &mut Option<Vec<bool>>, i: usize, tilt: &Tilt) -> bool {
        vented.get_or_insert_with(|| self.vented(tilt))[i]
    }

    /// Which spaces' air can get outside. It goes through an opening that reaches above the water on its own side, and
    /// from there up through the water on the other, if there is air above that.
    fn vented(&self, tilt: &Tilt) -> Vec<bool> {
        let leaves = |i: usize, o: &Opening| {
            self.water[i] <= 0.0
                || tilt.height(o.center) + half(tilt.rise(o.size)) > self.level[i] + SAME
        };
        let mut found = vec![false; self.water.len()];
        let mut next = Vec::new();
        for o in &self.hull.openings {
            let i = o.from as usize;
            if o.to == OUTSIDE && !found[i] && leaves(i, o) {
                found[i] = true;
                next.push(i);
            }
        }
        while let Some(j) = next.pop() {
            if self.is_full(j) {
                continue;
            }
            for &o in &self.hull.beside[j] {
                let o = &self.hull.openings[o as usize];
                let i = o.other(j as u32);
                if i != OUTSIDE && !found[i as usize] && leaves(i as usize, o) {
                    found[i as usize] = true;
                    next.push(i as usize);
                }
            }
        }
        found
    }

    /// Adds what holds the ship up, and what the water in it weighs; how much water it displaces, in m³.
    fn lift(
        &self,
        surface: &Surface,
        pose: &Pose,
        moving: &Moving,
        tilt: &Tilt,
        gravity: f64,
        effect: &mut Effect,
    ) -> f64 {
        let sea = |center: [f64; 3]| match surface {
            Surface::Columns { .. } => {
                let at = pose.transform_point(vector(center));
                surface.at(at.x, at.z)
            }
            _ => surface.at(0.0, 0.0),
        };
        let arm = |p: Vector| pose.transform_point(p) - moving.center;
        let mut displaced = 0.0;
        let mut up = |amount: f64, arm: Vector, effect: &mut Effect| {
            displaced += amount;
            effect.push(arm, Vector::Y * (amount * WATER_DENSITY * gravity));
        };
        for s in &self.hull.solids {
            let mid = tilt.height(s.center);
            let rise = tilt.rise(s.size);
            let height = sea(s.center) - mid;
            if height > -half(rise) {
                let part = level::below(rise, height);
                let amount = part.share * volume(s.size);
                up(amount, arm(middle(s.center, s.size, &part)), effect);
            }
        }
        for (i, s) in self.hull.spaces.iter().enumerate() {
            let water = self.water[i];
            let height = sea(s.center) - self.middle[i];
            if height > -half(self.rise[i]) {
                let part = level::below(self.rise[i], height);
                let amount = part.share * s.volume;
                up(amount, arm(middle(s.center, s.size, &part)), effect);
            }
            if water > 0.0 {
                let own = level::below(self.rise[i], self.level[i] - self.middle[i]);
                let arm = arm(middle(s.center, s.size, &own));
                effect.carry(arm, water * WATER_DENSITY, gravity);
            }
        }
        displaced
    }

    /// Adds how the water around the ship slows it and moves along with it.
    fn resist(
        &self,
        surface: &Surface,
        size: [f64; 3],
        pose: &Pose,
        moving: &Moving,
        tilt: &Tilt,
        effect: &mut Effect,
    ) {
        // A plate drags along about as much water as fits in front of it a third as far as it is wide.
        let reach = [0, 1, 2].map(|i| size[(i + 1) % 3].min(size[(i + 2) % 3]) / 3.0);
        for s in &self.hull.skins {
            let mid = tilt.height(s.center);
            let half = half(tilt.rise(s.size)).max(0.05);
            let place = pose.transform_point(vector(s.center));
            let sea = surface.at(place.x, place.z);
            let wet = ((sea - mid) / (2.0 * half) + 0.5).clamp(0.0, 1.0);
            if wet <= 0.0 {
                continue;
            }
            let arm = place - moving.center;
            let n = pose.rotation * vector(s.normal);
            let v = moving.velocity + moving.spin.cross(arm);
            let out = v.dot(n);
            let along = (v - n * out).length();
            let k = WATER_DENSITY / 2.0 * s.area * wet;
            // The patch's edges move faster than its middle when it turns.
            let turning = moving.spin.length() * s.size[0].max(s.size[1]).max(s.size[2]) / 4.0;
            let waves = WAVES + (HEAVES - WAVES) * n.y * n.y;
            let slow = k * if out > 0.0 { PUSH } else { PULL } * (out.abs() + turning + waves);
            let mass = WATER_DENSITY
                * s.area
                * wet
                * (0..3)
                    .map(|i| s.normal[i] * s.normal[i] * reach[i])
                    .sum::<f64>();
            effect.drag.along(n, arm, slow);
            effect.drag.point(arm, k * SLIDE * (along + WAVES));
            effect.mass.along(n, arm, mass);
            for (edge, length) in [Vector::X, Vector::Y, Vector::Z].into_iter().zip(s.size) {
                if length > 0.0 {
                    let t = (pose.rotation * edge).cross(n) * (length / 12f64.sqrt());
                    effect.drag.about(t, slow);
                    effect.mass.about(t, mass);
                }
            }
        }
    }

    /// How much of what is around `point` of the ship is under water, 0 to 1.
    fn wet_at(&self, point: [f64; 3], surface: &Surface, pose: &Pose) -> f64 {
        let at = pose.transform_point(vector(point));
        let level = match self.hull.space_at(point) {
            Some(i) if i != OUTSIDE => self.level[i as usize],
            _ => surface.at(at.x, at.z),
        };
        (level - at.y + 0.5).clamp(0.0, 1.0)
    }

    /// Adds what propellers and rudders do.
    fn work(
        &self,
        fittings: &Fittings,
        surface: &Surface,
        pose: &Pose,
        moving: &Moving,
        effect: &mut Effect,
    ) {
        for p in &fittings.propellers {
            let push = vector(p.push);
            let most = push.length();
            let wet = self.wet_at(p.point, surface, pose);
            if most <= 0.0 || wet <= 0.0 {
                continue;
            }
            let way = pose.rotation * (push / most);
            let arm = pose.transform_point(vector(p.point)) - moving.center;
            let speed = (moving.velocity + moving.spin.cross(arm)).dot(way);
            let left = (1.0 - speed / PROPELLER_SPEED).clamp(0.0, 1.0);
            effect.push(arm, way * (most * wet * left));
        }
        for r in &fittings.rudders {
            let wet = self.wet_at(r.point, surface, pose);
            if wet <= 0.0 {
                continue;
            }
            let arm = pose.transform_point(vector(r.point)) - moving.center;
            let speed = (moving.velocity + moving.spin.cross(arm)).length();
            effect.drag.along(
                pose.rotation * vector(r.normal),
                arm,
                WATER_DENSITY / 2.0 * RUDDER * r.area * wet * speed,
            );
        }
    }
}
