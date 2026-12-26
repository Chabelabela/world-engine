//! A physics world: terrain sections and ships, stepped at a fixed rate.

use crate::air::Air;
use crate::blocks::{
    self, BlockShape, Cuboid, MAX_BLOCK_BOXES, MAX_SHIP_BLOCKS, ShipBlock, ShipMass,
};
use crate::crash::{Damage, Moved, Touch, Toughness, Twist};
use crate::floating::{Afloat, Effect, Fittings, Floating, Moving};
use crate::flying::{Flying, Found, Orders};
use crate::heat::SkinHeat;
use crate::parts::{Parts, Tank};
use crate::six::{Six, halves, six};
use crate::steering::{self, Aim, Steering};
use crate::sweep::Feelers;
use crate::water::{STILL_WATER, Water};
use crate::{SECTION_BLOCKS, SECTION_SIZE, SECTION_WORDS};
use rapier3d_f64::geometry::PairContacts;
use rapier3d_f64::parry::bounding_volume::Aabb;
use rapier3d_f64::prelude::*;
use std::cell::Cell;
use std::collections::{BTreeMap, HashMap, HashSet};
use std::fmt;

/// Seconds per step: Minecraft's 20 Hz tick is three steps.
pub const STEP_SECONDS: f64 = 1.0 / 60.0;
/// Most steps one [`World::step`] call may take (ten seconds).
pub const MAX_STEPS: u32 = 600;
/// With less gravity than this, in m/s², there is no telling what a ship weighs.
const WEIGHTLESS: f64 = 1e-3;
/// A new ship's gravity in m/s², until [`World::set_ship_gravity`] says otherwise.
pub const STANDARD_GRAVITY: f64 = 9.81;
/// No ship gets faster than this, in m/s: some 6 times a low orbit's speed around the home planet.
pub const MAX_SPEED: f64 = 2000.0;
/// Most forces one ship may have (one per thruster).
pub const MAX_SHIP_FORCES: usize = 4096;
/// Most parts one ship may have to work with in the water ([`Fittings::len`]).
pub const MAX_SHIP_FITTINGS: usize = 4096;
/// Most parts one ship may fly with ([`Parts`]).
pub const MAX_SHIP_PARTS: usize = 4096;
/// What water does to a ship is worked out this much of a step ahead of it. Within a step, Rapier moves a body only
/// 5/8 as far as it would have to for a spring to neither gain nor lose energy (it takes four small steps, and moves
/// it at the end of each), and to a ship water is a spring: it would rock harder and harder.
const AHEAD: f64 = 0.5;
/// A ship in the water that moves and speeds up less than this (m/s, m/s²) is at rest.
const REST: f64 = 0.01;

/// A terrain section: blocks [16x, 16x + 16) × [16y, 16y + 16) × [16z, 16z + 16).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct SectionPos {
    pub x: i32,
    pub y: i32,
    pub z: i32,
}

/// Where a ship is and how it moves.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ShipMotion {
    /// Where the ship's frame has its origin, in world coordinates.
    pub position: [f64; 3],
    /// The unit quaternion (x, y, z, w) that turns the ship's frame into the world's.
    pub rotation: [f64; 4],
    /// The velocity of the centre of mass, m/s.
    pub linvel: [f64; 3],
    /// Radians per second about each world axis.
    pub angvel: [f64; 3],
}

impl ShipMotion {
    /// At rest at `position`, unrotated.
    pub fn at(position: [f64; 3]) -> Self {
        Self {
            position,
            rotation: [0.0, 0.0, 0.0, 1.0],
            linvel: [0.0; 3],
            angvel: [0.0; 3],
        }
    }
}

/// A ship's motion after a step, and whether it is asleep (at rest, costing almost nothing).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ShipState {
    pub id: u32,
    pub motion: ShipMotion,
    pub sleeping: bool,
    /// How much of its weight something held up when that was last [measured](World::measure_weights), and with it that
    /// of all aboard: 1 at rest and in steady flight, 0 in free fall, more while it brakes its fall. 1 without gravity.
    pub weight: f64,
    /// The hardest jolt aboard since before that, in m/s: how much faster or slower the ship got within a moment.
    pub jolt: f64,
    /// How much its weakest joint or wall had to stand, as a share of what it can, but for knocks.
    pub strain: f64,
    /// How many blocks and joints broke that weren't [taken](World::take_ship_damage) yet.
    pub damaged: usize,
}

/// A force on a ship, in its own frame: `force` newtons at `point`, both turning with the ship.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ShipForce {
    pub force: [f64; 3],
    pub point: [f64; 3],
}

/// Why a [`World`] call did nothing.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PhysicsError {
    /// An argument was out of range; the text says which.
    Invalid(&'static str),
    UnknownShip(u32),
    DuplicateShip(u32),
}

impl fmt::Display for PhysicsError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Invalid(why) => write!(f, "invalid argument: {why}"),
            Self::UnknownShip(id) => write!(f, "no ship {id}"),
            Self::DuplicateShip(id) => write!(f, "ship {id} already exists"),
        }
    }
}

impl std::error::Error for PhysicsError {}

struct Section {
    full: Box<[u64; SECTION_WORDS]>,
    partial: Option<ColliderHandle>,
}

struct Ship {
    body: RigidBodyHandle,
    /// With what is in its tanks.
    mass: ShipMass,
    /// Without.
    dry: MassProperties,
    forces: Vec<ShipForce>,
    torque: [f64; 3],
    /// What pulls on every part of it besides its gravity, in m/s².
    pull: Vector,
    steering: Steering,
    /// The attitude the wheels hold, if they do.
    held: Option<Rotation>,
    /// The way it is to point, if there is one.
    aim: Option<Aim>,
    /// The last of them while the ship was awake: another one wakes it.
    followed: Option<Aim>,
    flying: Flying,
    floating: Floating,
    feelers: Feelers,
    /// How it moved in the last step in the water: velocity and spin.
    moved: [f64; 6],
    scales: Scales,
    tough: Toughness,
}

/// What a ship weighs: its speed when that was last measured, and what its fall alone has added to it since, and in how
/// many seconds.
struct Scales {
    velocity: Vector,
    fallen: Vector,
    seconds: f64,
    weight: f64,
}

impl Scales {
    fn new(velocity: Vector) -> Self {
        Self {
            velocity,
            fallen: Vector::ZERO,
            seconds: 0.0,
            weight: 1.0,
        }
    }

    fn fall(&mut self, fall: Vector) {
        self.fallen += fall * STEP_SECONDS;
        self.seconds += STEP_SECONDS;
    }

    /// Whatever the ship did besides falling, something made it do.
    fn measure(&mut self, velocity: Vector, gravity: f64) {
        if self.seconds > 0.0 {
            let held = (velocity - self.velocity - self.fallen) / self.seconds;
            self.weight = if gravity < WEIGHTLESS {
                1.0
            } else {
                held.y / gravity
            };
        }
        self.velocity = velocity;
        self.fallen = Vector::ZERO;
        self.seconds = 0.0;
    }
}

/// A force and a torque about the centre of mass, in the world's frame.
type Push = (Vector, Vector);

impl Ship {
    /// True if something pushes or turns the ship whatever it does, so it can't sleep.
    fn is_driven(&self) -> bool {
        let steers = self.steering.torque > 0.0 || self.flying.steers();
        !self.forces.is_empty()
            || self.torque != [0.0; 3]
            || self.steering.is_commanded() && steers
            || self.steering.push != [0.0; 3] && !self.flying.parts().jets.is_empty()
            || self.flying.is_driven()
            || self.floating.is_driven()
    }

    /// Sets the forces and torques on the ship's body for one step: what its parts do, the air, the water and, through
    /// its legs, the ground.
    fn drive(
        &mut self,
        body: &mut RigidBody,
        colliders: &ColliderSet,
        water: &Water,
        ground: impl Fn(Vector, Vector, f64) -> Option<Found>,
    ) {
        self.flying.did.clear();
        let air = self.flying.air;
        let through = body.linvel() - air.map_or(Vector::ZERO, |air| vector(air.wind));
        let flow = body.rotation().inverse() * through;
        let wet = self.floating.afloat().wet();
        let floating = &mut self.floating;
        self.flying
            .heat
            .step(air.as_ref(), flow, wet, || floating.hull(), STEP_SECONDS);
        let driven = self.is_driven();
        if !driven && body.is_sleeping() {
            return;
        }
        self.flying.burn(STEP_SECONDS);
        self.weigh(body, colliders);
        let parts = self.parts(body);
        let (push, slow) = parts.unwrap_or_default();
        let (push, moves) = match self.around(body, water, ground, push, slow) {
            Some((push, rests)) => (push, !rests),
            None => match parts {
                Some((push, _)) => (push, false),
                None => {
                    // What the last step set must not go on.
                    body.reset_forces(false);
                    body.reset_torques(false);
                    return;
                }
            },
        };
        body.reset_forces(false);
        body.reset_torques(false);
        body.add_force(push.0, driven || moves);
        body.add_torque(push.1, driven || moves);
    }

    /// Gives the ship's body the mass it has by now, if that has changed.
    fn weigh(&mut self, body: &mut RigidBody, colliders: &ColliderSet) {
        let Some(now) = self.flying.weigh(&self.dry, self.mass.mass) else {
            return;
        };
        let mass = blocks::from_rapier(&now);
        // Its centre is another point of the ship now, which moves differently if the ship turns.
        let way = *body.rotation() * (vector(mass.center) - vector(self.mass.center));
        let faster = body.angvel().cross(way);
        self.mass = mass;
        body.set_additional_mass_properties(now, false);
        body.recompute_mass_properties_from_colliders(colliders);
        if faster != Vector::ZERO {
            body.set_linvel(body.linvel() + faster, false);
            self.scales.velocity += faster;
        }
    }

    /// What thrusters, engines, wheels and the air do this step, if there are any: a force and a torque, and what slows
    /// the ship the faster it goes through the air, if anything. In the world's frame.
    fn parts(&mut self, body: &RigidBody) -> Option<(Push, Option<Six>)> {
        // The forces turn with the ship, so they are put in world terms every step.
        let rotation = *body.rotation();
        let mut force = Vector::ZERO;
        let mut torque = vector(self.torque);
        let center = vector(self.mass.center);
        for f in &self.forces {
            force += vector(f.force);
            torque += (vector(f.point) - center).cross(vector(f.force));
        }
        if self.flying.tells {
            let did = self
                .forces
                .iter()
                .map(|f| (vector(f.point), vector(f.force)));
            self.flying.did.extend(did);
        }
        let spin = rotation.inverse() * body.angvel();
        let floating = &mut self.floating;
        let flown = self.flying.step(
            &self.mass,
            rotation,
            body.linvel(),
            spin,
            (force, torque),
            Orders {
                steering: &self.steering,
                aim: self.aim.as_ref(),
                held: &mut self.held,
            },
            || floating.hull(),
            STEP_SECONDS,
        );
        let pushed = !self.forces.is_empty() || self.torque != [0.0; 3];
        if !pushed && !flown.any && flown.drag.is_none() && self.pull == Vector::ZERO {
            return None;
        }
        let pull = self.pull * self.mass.mass;
        Some((
            (rotation * flown.force + pull, rotation * flown.torque),
            flown.drag.map(|drag| drag.turned(rotation)),
        ))
    }

    /// What acts on the ship this step if there is something around it that slows it: `parts`, the air (`slow`, against
    /// its motion through it), the water it is in or has aboard, parachutes and the ground its legs stand on. True if
    /// it is at rest.
    fn around(
        &mut self,
        body: &RigidBody,
        water: &Water,
        ground: impl Fn(Vector, Vector, f64) -> Option<Found>,
        parts: Push,
        slow: Option<Six>,
    ) -> Option<(Push, bool)> {
        let dt = STEP_SECONDS;
        let (velocity, spin) = (body.linvel(), body.angvel());
        let local = vector(self.mass.center);
        let center = body.position().transform_point(local) + velocity * (AHEAD * dt);
        let turn = Rotation::from_scaled_axis(spin * (AHEAD * dt)) * *body.rotation();
        let turn = turn.normalize();
        let pose = Pose::from_parts(center - turn * local, turn);
        let gravity = body.gravity_scale();
        let moving = Moving {
            center,
            velocity,
            spin,
        };
        let wet = self
            .floating
            .step(&pose, &moving, water, gravity.max(0.0), dt);
        let mut any = wet.is_some() || slow.is_some();
        let mut effect = wet.unwrap_or(Effect::NOTHING);
        if let Some(slow) = slow {
            let wind = self.flying.air.map_or(Vector::ZERO, |air| vector(air.wind));
            let blows = halves(slow.times(six(wind, Vector::ZERO)));
            effect.force += blows.0;
            effect.torque += blows.1;
            effect.drag = effect.drag.plus(&slow, 1.0);
        }
        any |= self.flying.hang(&pose, &moving, dt, &mut effect);
        any |= self
            .flying
            .stand(&pose, &moving, &self.mass, ground, dt, &mut effect);
        if !any {
            return None;
        }
        let mut own = Six::ZERO;
        for (i, row) in own.0.iter_mut().take(3).enumerate() {
            row[i] = self.mass.mass;
        }
        for (j, axis) in [Vector::X, Vector::Y, Vector::Z].into_iter().enumerate() {
            let c = turn * steering::times(&self.mass.inertia, turn.inverse() * axis);
            for (i, v) in [c.x, c.y, c.z].into_iter().enumerate() {
                own.0[3 + i][3 + j] = v;
            }
        }
        // (M + dt D) Δv = dt (F − D v). Solved for, drag can't turn motion around, however hard it is, and light ships
        // aren't thrown out of the water, since they have to push some of it aside.
        let weight = Vector::NEG_Y * (self.mass.mass * gravity);
        let v = six(velocity, spin);
        let slow = effect.drag.times(v);
        let push = six(effect.force + parts.0 + weight, effect.torque + parts.1);
        let gain = [0, 1, 2, 3, 4, 5].map(|i| push[i] - slow[i]);
        let whole = own.plus(&effect.mass, 1.0).plus(&effect.drag, dt);
        let speedup = whole.solve(gain)?;
        // The force that, on the ship's mass alone, speeds it up just so.
        let acts = own.times(speedup);
        let force = Vector::new(acts[0], acts[1], acts[2]) - weight;
        let torque = Vector::new(acts[3], acts[4], acts[5]);
        let reach = self.floating.reach();
        let least = |v: [f64; 6]| {
            let (a, b) = (Vector::new(v[0], v[1], v[2]), Vector::new(v[3], v[4], v[5]));
            a.length() + reach * b.length() < REST
        };
        // How its speed changes is measured: a ship on the ground is pushed down, but stays.
        let change = [0, 1, 2, 3, 4, 5].map(|i| (v[i] - self.moved[i]) / dt);
        self.moved = v;
        let rests = effect.still && least(v) && least(change);
        Some(((force, torque), rests))
    }
}

/// A ship's blocks, checked and summed up.
struct Build {
    full: Vec<IVector>,
    boxes: Vec<(Pose, SharedShape)>,
    /// Without what is in its tanks.
    properties: MassProperties,
    mass: ShipMass,
}

impl Build {
    fn of(blocks: &[ShipBlock]) -> Result<Self, PhysicsError> {
        if blocks.is_empty() || blocks.len() > MAX_SHIP_BLOCKS {
            return Err(PhysicsError::Invalid(
                "a ship has 1 to MAX_SHIP_BLOCKS blocks",
            ));
        }
        let mut seen = HashSet::with_capacity(blocks.len());
        let mut full = Vec::new();
        let mut boxes = Vec::new();
        for block in blocks {
            if !(block.mass.is_finite() && block.mass > 0.0) {
                return Err(PhysicsError::Invalid(
                    "a block's mass must be positive and finite",
                ));
            }
            if block.limit.is_nan() || block.limit <= 0.0 {
                return Err(PhysicsError::Invalid("a block must stand some heat"));
            }
            if block.strength.is_nan() || block.strength <= 0.0 {
                return Err(PhysicsError::Invalid("a block must stand some pull"));
            }
            if !seen.insert(block.pos) {
                return Err(PhysicsError::Invalid("two blocks share a position"));
            }
            match &block.shape {
                BlockShape::Full => full.push(IVector::new(
                    i64::from(block.pos[0]),
                    i64::from(block.pos[1]),
                    i64::from(block.pos[2]),
                )),
                BlockShape::Boxes(list) => {
                    if list.is_empty() || list.len() > MAX_BLOCK_BOXES {
                        return Err(PhysicsError::Invalid(
                            "a block has 1 to MAX_BLOCK_BOXES boxes",
                        ));
                    }
                    for b in list {
                        if !b.is_valid_within(-1.0, 2.0) {
                            return Err(PhysicsError::Invalid(
                                "a block box is empty, not finite or out of range",
                            ));
                        }
                        let h = b.half_extents();
                        boxes.push((
                            Pose::from_translation(block.origin() + b.center()),
                            SharedShape::cuboid(h.x, h.y, h.z),
                        ));
                    }
                }
                BlockShape::Empty => {}
            }
        }
        if full.is_empty() && boxes.is_empty() {
            return Err(PhysicsError::Invalid("a ship needs a block that collides"));
        }
        let properties = blocks::sum_mass_properties(blocks);
        let mass = blocks::from_rapier(&properties);
        let finite = mass.mass.is_finite()
            && mass.mass > 0.0
            && mass.center.iter().all(|v| v.is_finite())
            && mass.inertia.iter().flatten().all(|v| v.is_finite());
        if !finite {
            return Err(PhysicsError::Invalid(
                "the ship's mass properties are not finite",
            ));
        }
        Ok(Self {
            full,
            boxes,
            properties,
            mass,
        })
    }

    fn feelers(&self) -> Feelers {
        Feelers::new(&self.full, &self.boxes, vector(self.mass.center))
    }
}

/// Whether `p`, which is at `local` in `section`, is inside a block.
fn is_solid(section: &Section, colliders: &ColliderSet, local: Vector, p: Vector) -> bool {
    let local = local.clamp(Vector::ZERO, Vector::splat(15.0));
    let index = local.y as usize * 256 + local.z as usize * 16 + local.x as usize;
    section.full[index / 64] >> (index % 64) & 1 == 1
        || section
            .partial
            .is_some_and(|c| colliders[c].shape().contains_local_point(p))
}

fn twist(body: &RigidBody) -> Twist {
    Twist {
        velocity: body.linvel(),
        spin: body.angvel(),
    }
}

/// Where `body` was pushed off other things in the last step; ships moved as `before` says until then.
fn touches(
    physics: &PhysicsWorld,
    body: &RigidBody,
    handle: RigidBodyHandle,
    before: &HashMap<RigidBodyHandle, Twist>,
) -> Vec<Touch> {
    let mut found = Vec::new();
    let turn = body.rotation().inverse();
    let center = body.center_of_mass();
    for &collider in body.colliders() {
        for pair in physics.narrow_phase.contact_pairs_with(collider) {
            let PairContacts::Rigid(contacts) = &pair.contacts else {
                continue;
            };
            let first = pair.collider1 == collider;
            let other = if first {
                pair.collider2
            } else {
                pair.collider1
            };
            let other = physics.colliders.get(other).and_then(Collider::parent);
            for manifold in contacts.solver_manifolds() {
                let normal = manifold.data.normal * if first { -1.0 } else { 1.0 };
                let mut sum = 0.0;
                let mut middle = Vector::ZERO;
                let mut points = Vec::new();
                for point in &manifold.points {
                    let impulse = point.data.impulse;
                    if impulse > 0.0 {
                        let arm = if first {
                            point.data.solver_dp1
                        } else {
                            point.data.solver_dp2
                        };
                        sum += impulse;
                        middle += arm * impulse;
                        points.push((
                            body.position().inverse_transform_point(center + arm),
                            impulse,
                        ));
                    }
                }
                if points.is_empty() {
                    continue;
                }
                let place = center + middle / sum;
                let speed = |handle: RigidBodyHandle, now: bool| {
                    let other = &physics.bodies[handle];
                    let twist = match before.get(&handle) {
                        Some(before) if !now => *before,
                        _ => twist(other),
                    };
                    twist.at(place - other.center_of_mass())
                };
                let [met, left] = [false, true]
                    .map(|now| other.map_or(Vector::ZERO, |h| speed(h, now)).dot(normal));
                // What moved along with the ship may have been stopped by something else within the step.
                let closing = [
                    met.max(left) - speed(handle, false).dot(normal),
                    left - speed(handle, true).dot(normal),
                ];
                found.push(Touch {
                    normal: turn * normal,
                    points,
                    closing,
                });
            }
        }
    }
    found
}

/// Terrain and ships. See the crate documentation.
pub struct World {
    /// Whether ships break.
    breaks: bool,
    physics: PhysicsWorld,
    /// All terrain sections' full blocks, as one voxel shape; `None` while there are none.
    terrain: Option<ColliderHandle>,
    terrain_voxels: usize,
    sections: HashMap<SectionPos, Section>,
    ships: BTreeMap<u32, Ship>,
    water: Water,
}

impl Default for World {
    fn default() -> Self {
        Self::new()
    }
}

fn vector(v: [f64; 3]) -> Vector {
    Vector::new(v[0], v[1], v[2])
}

fn array(v: Vector) -> [f64; 3] {
    [v.x, v.y, v.z]
}

fn finite(v: &[f64]) -> bool {
    v.iter().all(|x| x.is_finite())
}

/// The block at `index` (Minecraft's section order: y, then z, then x) of `pos`.
fn voxel_key(pos: SectionPos, index: usize) -> IVector {
    let (x, y, z) = (index & 15, index >> 8, (index >> 4) & 15);
    let s = i64::from(SECTION_SIZE);
    IVector::new(
        i64::from(pos.x) * s + x as i64,
        i64::from(pos.y) * s + y as i64,
        i64::from(pos.z) * s + z as i64,
    )
}

fn section_origin(pos: SectionPos) -> Vector {
    let s = f64::from(SECTION_SIZE);
    Vector::new(
        f64::from(pos.x) * s,
        f64::from(pos.y) * s,
        f64::from(pos.z) * s,
    )
}

/// The section `p` is in.
fn section_at(p: Vector) -> SectionPos {
    let at = |v: f64| (v / f64::from(SECTION_SIZE)).floor() as i32;
    SectionPos {
        x: at(p.x),
        y: at(p.y),
        z: at(p.z),
    }
}

/// The first ground of `sections` that is met from `from` on, looking the unit vector `way` for at most `far`: how far
/// it is, and which way is up from it.
fn look(
    sections: &HashMap<SectionPos, Section>,
    colliders: &ColliderSet,
    from: Vector,
    way: Vector,
    far: f64,
) -> Option<Found> {
    let mut best: Option<Found> = None;
    let nearer = |best: &Option<Found>, t: f64| best.is_none_or(|(b, _)| t < b);
    let step = |v: f64| if v > 0.0 { 1.0 } else { -1.0 };
    let steps = Vector::new(step(way.x), step(way.y), step(way.z));
    // From block to block. When the next side of a block is reached, for each axis:
    let to_side = |at: f64, way: f64| {
        if way == 0.0 {
            f64::INFINITY
        } else if way > 0.0 {
            (at.floor() + 1.0 - at) / way
        } else {
            (at - at.floor()) / -way
        }
    };
    let mut next = Vector::new(
        to_side(from.x, way.x),
        to_side(from.y, way.y),
        to_side(from.z, way.z),
    );
    let each = Vector::new(1.0 / way.x.abs(), 1.0 / way.y.abs(), 1.0 / way.z.abs());
    let mut block = from.floor();
    let mut t = 0.0;
    let mut up = -way;
    let mut last = None;
    loop {
        let pos = section_at(block + Vector::splat(0.5));
        if let Some(section) = sections.get(&pos) {
            let local = block - section_origin(pos);
            let index = local.y as usize * 256 + local.z as usize * 16 + local.x as usize;
            if nearer(&best, t) && section.full[index / 64] >> (index % 64) & 1 == 1 {
                best = Some((t, up));
            }
            if last != Some(pos) {
                last = Some(pos);
                if let Some(partial) = section.partial {
                    let collider = &colliders[partial];
                    let hit = collider.shape().cast_ray_and_get_normal(
                        collider.position(),
                        &Ray::new(from, way),
                        far,
                        true,
                    );
                    if let Some(hit) = hit.filter(|hit| nearer(&best, hit.time_of_impact)) {
                        best = Some((hit.time_of_impact, hit.normal));
                    }
                }
            }
        }
        if best.is_some_and(|(b, _)| b <= t) {
            return best;
        }
        if next.x <= next.y && next.x <= next.z {
            t = next.x;
            next.x += each.x;
            block.x += steps.x;
            up = Vector::X * -steps.x;
        } else if next.y <= next.z {
            t = next.y;
            next.y += each.y;
            block.y += steps.y;
            up = Vector::Y * -steps.y;
        } else {
            t = next.z;
            next.z += each.z;
            block.z += steps.z;
            up = Vector::Z * -steps.z;
        }
        if t > far {
            return best;
        }
    }
}

/// A body that is where `old` is, turns and falls as it does, and goes on if it does.
fn after(old: &RigidBody) -> RigidBodyBuilder {
    RigidBodyBuilder::dynamic()
        .pose(*old.position())
        .angvel(old.angvel())
        .gravity_scale(old.gravity_scale())
        .enabled(old.is_enabled())
}

fn motion_pose(motion: &ShipMotion) -> Result<Pose, PhysicsError> {
    if !(finite(&motion.position)
        && finite(&motion.rotation)
        && finite(&motion.linvel)
        && finite(&motion.angvel))
    {
        return Err(PhysicsError::Invalid("ship motion must be finite"));
    }
    let [x, y, z, w] = motion.rotation;
    let q = Rotation::from_xyzw(x, y, z, w);
    let norm = q.length();
    if !(0.5..=2.0).contains(&norm) {
        return Err(PhysicsError::Invalid(
            "ship rotation must be a unit quaternion",
        ));
    }
    Ok(Pose::from_parts(vector(motion.position), q / norm))
}

impl World {
    pub fn new() -> Self {
        let mut physics = PhysicsWorld::new();
        // Each ship's gravity scale is its local g (World::set_ship_gravity).
        physics.gravity = Vector::NEG_Y;
        physics.integration_parameters.dt = STEP_SECONDS;
        physics
            .integration_parameters
            .normalized_max_linear_velocity = MAX_SPEED;
        Self {
            breaks: true,
            physics,
            terrain: None,
            terrain_voxels: 0,
            sections: HashMap::new(),
            ships: BTreeMap::new(),
            water: Water::default(),
        }
    }

    /// Sets terrain section `pos`, replacing what was there. Bit `i` of
    /// `full` (word `i / 64`, bit `i % 64`) marks block `i` as a full cube,
    /// with blocks in Minecraft's section order: `i = y·256 + z·16 + x`.
    /// `partial` holds the boxes of every other colliding block, in the
    /// section's frame (each within −1..=17 on every axis). Wakes ships near
    /// the section.
    pub fn set_section(
        &mut self,
        pos: SectionPos,
        full: &[u64; SECTION_WORDS],
        partial: &[Cuboid],
    ) -> Result<(), PhysicsError> {
        if partial.len() > SECTION_BLOCKS * MAX_BLOCK_BOXES {
            return Err(PhysicsError::Invalid("too many boxes in a section"));
        }
        if !partial
            .iter()
            .all(|b| b.is_valid_within(-1.0, f64::from(SECTION_SIZE) + 1.0))
        {
            return Err(PhysicsError::Invalid(
                "a section box is empty, not finite or out of range",
            ));
        }
        let old = self.sections.remove(&pos);
        let old_full = old.as_ref().map_or([0; SECTION_WORDS], |s| *s.full);
        self.edit_voxels(pos, &old_full, full);
        if let Some(handle) = old.and_then(|s| s.partial) {
            self.physics.remove_collider(handle);
        }
        let partial = if partial.is_empty() {
            None
        } else {
            let origin = section_origin(pos);
            let shapes = partial
                .iter()
                .map(|b| {
                    let h = b.half_extents();
                    (
                        Pose::from_translation(origin + b.center()),
                        SharedShape::cuboid(h.x, h.y, h.z),
                    )
                })
                .collect();
            Some(
                self.physics
                    .insert_collider(ColliderBuilder::compound(shapes).build(), None),
            )
        };
        self.sections.insert(
            pos,
            Section {
                full: Box::new(*full),
                partial,
            },
        );
        self.wake_ships_near(pos);
        Ok(())
    }

    /// Sets the water of terrain section `pos`: how full of it each block is, in ninths (0 to [`STILL_WATER`]), in the
    /// order of [`Self::set_section`]; `None` for no water. Wakes ships near the section if it changes.
    pub fn set_section_water(
        &mut self,
        pos: SectionPos,
        ninths: Option<&[u8; SECTION_BLOCKS]>,
    ) -> Result<(), PhysicsError> {
        if ninths.is_some_and(|n| n.iter().any(|&v| v > STILL_WATER)) {
            return Err(PhysicsError::Invalid("a block has more than 8/9 of water"));
        }
        if self.water.set(pos, ninths) {
            self.wake_ships_near(pos);
        }
        Ok(())
    }

    /// Removes terrain section `pos` and its water, if they were set, and wakes ships near it.
    pub fn clear_section(&mut self, pos: SectionPos) {
        if self.water.set(pos, None) {
            self.wake_ships_near(pos);
        }
        if let Some(section) = self.sections.remove(&pos) {
            self.edit_voxels(pos, &section.full, &[0; SECTION_WORDS]);
            if let Some(handle) = section.partial {
                self.physics.remove_collider(handle);
            }
            self.wake_ships_near(pos);
        }
    }

    /// The number of terrain sections set.
    pub fn section_count(&self) -> usize {
        self.sections.len()
    }

    fn edit_voxels(
        &mut self,
        pos: SectionPos,
        old: &[u64; SECTION_WORDS],
        new: &[u64; SECTION_WORDS],
    ) {
        let mut filled = Vec::new();
        let mut emptied = Vec::new();
        for (w, (&a, &b)) in old.iter().zip(new).enumerate() {
            let mut changed = a ^ b;
            while changed != 0 {
                let bit = changed.trailing_zeros() as usize;
                changed &= changed - 1;
                let key = voxel_key(pos, w * 64 + bit);
                if b >> bit & 1 == 1 {
                    filled.push(key)
                } else {
                    emptied.push(key)
                }
            }
        }
        if filled.is_empty() && emptied.is_empty() {
            return;
        }
        self.terrain_voxels = self.terrain_voxels + filled.len() - emptied.len();
        match self.terrain {
            None => {
                // No voxels existed, so nothing was emptied.
                let collider = ColliderBuilder::voxels(Vector::ONE, &filled).build();
                self.terrain = Some(self.physics.insert_collider(collider, None));
            }
            Some(handle) if self.terrain_voxels == 0 => {
                self.physics.remove_collider(handle);
                self.terrain = None;
            }
            Some(handle) => {
                let voxels = self.physics.colliders[handle]
                    .shape_mut()
                    .as_voxels_mut()
                    .expect("the terrain collider is a voxel shape");
                for key in filled {
                    voxels.set_voxel(key, true);
                }
                for key in emptied {
                    voxels.set_voxel(key, false);
                }
            }
        }
    }

    fn wake_ships_near(&mut self, pos: SectionPos) {
        let min = section_origin(pos) - Vector::ONE;
        let near = Aabb::new(min, min + Vector::splat(f64::from(SECTION_SIZE) + 2.0));
        let asleep: Vec<RigidBodyHandle> = self
            .ships
            .values()
            .filter(|ship| {
                let body = &self.physics.bodies[ship.body];
                let near = near.loosened(ship.flying.reach());
                body.is_sleeping()
                    && body
                        .colliders()
                        .iter()
                        .any(|&c| self.physics.colliders[c].compute_aabb().intersects(&near))
            })
            .map(|ship| ship.body)
            .collect();
        for handle in asleep {
            self.physics.wake_up(handle, true);
        }
    }

    /// Adds ship `id`, built from `blocks` (see [`ShipBlock`]), moving as `motion` says.
    ///
    /// Each block needs a positive mass and a position of its own. A block's
    /// boxes number 1 to [`MAX_BLOCK_BOXES`], each within −1..=2 of its
    /// block on every axis. At least one block must collide, and their summed
    /// mass properties must be finite.
    pub fn add_ship(
        &mut self,
        id: u32,
        motion: &ShipMotion,
        blocks: &[ShipBlock],
    ) -> Result<(), PhysicsError> {
        if self.ships.contains_key(&id) {
            return Err(PhysicsError::DuplicateShip(id));
        }
        let pose = motion_pose(motion)?;
        let build = Build::of(blocks)?;
        let handle = self.insert_body(
            &build,
            RigidBodyBuilder::dynamic()
                .pose(pose)
                .linvel(vector(motion.linvel))
                .angvel(vector(motion.angvel))
                .gravity_scale(STANDARD_GRAVITY),
        );
        self.ships.insert(
            id,
            Ship {
                body: handle,
                mass: build.mass,
                dry: build.properties,
                forces: Vec::new(),
                pull: Vector::ZERO,
                torque: [0.0; 3],
                steering: Steering::NONE,
                held: None,
                aim: None,
                followed: None,
                flying: Flying::default(),
                floating: Floating::new(blocks),
                feelers: build.feelers(),
                moved: [0.0; 6],
                scales: Scales::new(vector(motion.linvel)),
                tough: Toughness::new(blocks),
            },
        );
        Ok(())
    }

    /// Ship `id` is made of `blocks` from now on. It moves on as it did, and the water aboard stays where it is; what
    /// its parts do stays as it was set.
    pub fn rebuild_ship(&mut self, id: u32, blocks: &[ShipBlock]) -> Result<(), PhysicsError> {
        let build = Build::of(blocks)?;
        let ship = self.ships.get(&id).ok_or(PhysicsError::UnknownShip(id))?;
        let old = &self.physics.bodies[ship.body];
        let pose = *old.position();
        // The centre of mass is another point of the ship now, which moves differently if the ship turns.
        let way = pose.rotation * (vector(build.mass.center) - vector(ship.mass.center));
        let faster = old.angvel().cross(way);
        let builder = after(old).linvel(old.linvel() + faster);
        self.physics.remove_body(ship.body);
        let handle = self.insert_body(&build, builder);
        let ship = self.ships.get_mut(&id).expect("found above");
        ship.body = handle;
        ship.tough = ship.tough.part(blocks, build.mass.mass / ship.mass.mass);
        ship.mass = build.mass;
        ship.dry = build.properties;
        ship.flying.reshape();
        ship.weigh(&mut self.physics.bodies[handle], &self.physics.colliders);
        ship.scales.velocity += faster;
        ship.floating = ship.floating.part(blocks, &pose, &self.water);
        ship.feelers = build.feelers();
        Ok(())
    }

    /// Ship `id` comes apart: it is made of `kept` from now on, and `gone` is a new ship `new`. Both move on as they did
    /// as one, in the same frame, and each keeps the water, the parts and the tanks that are in it. Nobody steers `new`.
    pub fn split_ship(
        &mut self,
        id: u32,
        new: u32,
        kept: &[ShipBlock],
        gone: &[ShipBlock],
    ) -> Result<(), PhysicsError> {
        if self.ships.contains_key(&new) {
            return Err(PhysicsError::DuplicateShip(new));
        }
        let ship = self.ships.get(&id).ok_or(PhysicsError::UnknownShip(id))?;
        Build::of(kept)?;
        let build = Build::of(gone)?;
        let old = &self.physics.bodies[ship.body];
        let pose = *old.position();
        let way = pose.rotation * (vector(build.mass.center) - vector(ship.mass.center));
        let velocity = old.linvel() + old.angvel().cross(way);
        let builder = after(old).linvel(velocity);
        let handle = self.insert_body(&build, builder);

        let blocks: HashSet<[i32; 3]> = gone.iter().map(|b| b.pos).collect();
        let ship = self.ships.get_mut(&id).expect("found above");
        let mut part = Ship {
            body: handle,
            mass: build.mass,
            dry: build.properties,
            forces: Vec::new(),
            pull: ship.pull,
            torque: [0.0; 3],
            steering: Steering::NONE,
            held: None,
            aim: None,
            followed: None,
            flying: ship.flying.split(|pos| blocks.contains(&pos)),
            floating: ship.floating.part(gone, &pose, &self.water),
            feelers: build.feelers(),
            moved: [0.0; 6],
            scales: Scales::new(velocity),
            tough: ship.tough.part(gone, build.mass.mass / ship.mass.mass),
        };
        part.scales.weight = ship.scales.weight;
        part.weigh(&mut self.physics.bodies[handle], &self.physics.colliders);
        self.ships.insert(new, part);
        self.rebuild_ship(id, kept)
    }

    /// Knocks ship `id` with `impulse` (N·s) at the point `at`, both in its frame. That is over at once, so that nobody
    /// aboard weighs more or less for it.
    pub fn push_ship(
        &mut self,
        id: u32,
        impulse: [f64; 3],
        at: [f64; 3],
    ) -> Result<(), PhysicsError> {
        if !impulse.iter().chain(&at).all(|v| v.is_finite()) {
            return Err(PhysicsError::Invalid("a push that isn't finite"));
        }
        let ship = self
            .ships
            .get_mut(&id)
            .ok_or(PhysicsError::UnknownShip(id))?;
        let body = &mut self.physics.bodies[ship.body];
        let pose = *body.position();
        let before = body.linvel();
        body.apply_impulse_at_point(
            pose.rotation * vector(impulse),
            pose.transform_point(vector(at)),
            true,
        );
        ship.scales.velocity += body.linvel() - before;
        Ok(())
    }

    /// Adds a body with `build`'s shape and mass.
    fn insert_body(&mut self, build: &Build, body: RigidBodyBuilder) -> RigidBodyHandle {
        let body = body.additional_mass_properties(build.properties).build();
        let handle = self.physics.insert_body(body);
        // The body carries the mass; the colliders only collide.
        if !build.full.is_empty() {
            let voxels = ColliderBuilder::voxels(Vector::ONE, &build.full)
                .density(0.0)
                .build();
            self.physics.insert_collider(voxels, Some(handle));
        }
        if !build.boxes.is_empty() {
            let compound = ColliderBuilder::compound(build.boxes.clone())
                .density(0.0)
                .build();
            self.physics.insert_collider(compound, Some(handle));
        }
        // Rapier would otherwise sum the mass only at the next step, after applying this step's forces.
        let physics = &mut self.physics;
        physics.bodies[handle].recompute_mass_properties_from_colliders(&physics.colliders);
        handle
    }

    /// Removes ship `id`.
    pub fn remove_ship(&mut self, id: u32) -> Result<(), PhysicsError> {
        let ship = self
            .ships
            .remove(&id)
            .ok_or(PhysicsError::UnknownShip(id))?;
        self.physics.remove_body(ship.body);
        Ok(())
    }

    fn ship_body(&mut self, id: u32) -> Result<&mut RigidBody, PhysicsError> {
        let ship = self.ships.get(&id).ok_or(PhysicsError::UnknownShip(id))?;
        Ok(&mut self.physics.bodies[ship.body])
    }

    /// Moves ship `id` to `motion` at once (a teleport), and wakes it if that
    /// changes its pose or velocities.
    ///
    /// An attitude its wheels hold is turned with it, so that a ship put down facing another way isn't turned back.
    pub fn set_ship_motion(&mut self, id: u32, motion: &ShipMotion) -> Result<(), PhysicsError> {
        let pose = motion_pose(motion)?;
        let ship = self
            .ships
            .get_mut(&id)
            .ok_or(PhysicsError::UnknownShip(id))?;
        let body = &mut self.physics.bodies[ship.body];
        ship.held = ship
            .held
            .map(|h| pose.rotation * body.rotation().inverse() * h);
        body.set_position(pose, true);
        body.set_linvel(vector(motion.linvel), true);
        body.set_angvel(vector(motion.angvel), true);
        Ok(())
    }

    /// Ship `id`'s gravity, in m/s² along −Y (the surface frame's down).
    pub fn set_ship_gravity(&mut self, id: u32, gravity: f64) -> Result<(), PhysicsError> {
        if !gravity.is_finite() {
            return Err(PhysicsError::Invalid("gravity must be finite"));
        }
        self.ship_body(id)?.set_gravity_scale(gravity, true);
        Ok(())
    }

    /// How ship `id` falls: with `gravity` along −Y, and `pull` (m/s², in the world's axes) on top of it. As
    /// [`Self::set_ship_gravity`], but for a fall that changes all the time: it doesn't wake the ship.
    pub fn set_ship_fall(
        &mut self,
        id: u32,
        gravity: f64,
        pull: [f64; 3],
    ) -> Result<(), PhysicsError> {
        if !(gravity.is_finite() && finite(&pull)) {
            return Err(PhysicsError::Invalid("a ship's fall must be finite"));
        }
        let ship = self
            .ships
            .get_mut(&id)
            .ok_or(PhysicsError::UnknownShip(id))?;
        ship.pull = vector(pull);
        self.physics.bodies[ship.body].set_gravity_scale(gravity, false);
        Ok(())
    }

    /// Works out what every ship weighs ([`ShipState::weight`]) from all it did since this was last called. Being held in
    /// place or on its way by [`Self::set_ship_motion`] counts, as if something had carried it.
    pub fn measure_weights(&mut self) {
        for ship in self.ships.values_mut() {
            let body = &self.physics.bodies[ship.body];
            ship.scales.measure(body.linvel(), body.gravity_scale());
            ship.tough.measure();
        }
    }

    /// Whether ships break when they are knocked, strained or pressed by water. They do from the start.
    pub fn set_breaking(&mut self, breaks: bool) {
        self.breaks = breaks;
    }

    /// What broke of ship `id` since this was last asked. It holds together all the same until it is made anew without
    /// that ([`Self::rebuild_ship`], [`Self::split_ship`]). If that is soon, each piece then goes on as the knock left it.
    pub fn take_ship_damage(&mut self, id: u32) -> Result<Option<Damage>, PhysicsError> {
        let ship = self.ships.get_mut(&id);
        Ok(ship.ok_or(PhysicsError::UnknownShip(id))?.tough.take())
    }

    /// What ship `id` did so far doesn't count for its weight: its speed is now seen from elsewhere.
    pub fn forget_weight(&mut self, id: u32) -> Result<(), PhysicsError> {
        let velocity = self.ship_body(id)?.linvel();
        self.ships.get_mut(&id).expect("just found").scales = Scales::new(velocity);
        Ok(())
    }

    /// Stops ship `id` as it is, or lets it go on just as it was moving. Nothing acts on a ship that is stopped.
    pub fn set_ship_stopped(&mut self, id: u32, stopped: bool) -> Result<(), PhysicsError> {
        self.ship_body(id)?.set_enabled(!stopped);
        Ok(())
    }

    /// Where ship `id`'s centre of mass is, in world coordinates.
    pub fn ship_center(&self, id: u32) -> Option<[f64; 3]> {
        let ship = self.ships.get(&id)?;
        let pose = self.physics.bodies[ship.body].position();
        Some(array(pose.transform_point(vector(ship.mass.center))))
    }

    /// The forces and torque (N·m, in the ship's frame) that act on ship `id`
    /// at every step until they are set again. Empty forces and a zero
    /// torque leave it coasting.
    pub fn set_ship_controls(
        &mut self,
        id: u32,
        forces: &[ShipForce],
        torque: [f64; 3],
    ) -> Result<(), PhysicsError> {
        if forces.len() > MAX_SHIP_FORCES {
            return Err(PhysicsError::Invalid("too many forces on one ship"));
        }
        if !(forces.iter().all(|f| finite(&f.force) && finite(&f.point)) && finite(&torque)) {
            return Err(PhysicsError::Invalid("forces and torque must be finite"));
        }
        let ship = self
            .ships
            .get_mut(&id)
            .ok_or(PhysicsError::UnknownShip(id))?;
        ship.forces = forces.to_vec();
        ship.torque = torque;
        Ok(())
    }

    /// What ship `id`'s reaction wheels do from now on, until this is set again (see [`Steering`]).
    pub fn set_ship_steering(&mut self, id: u32, steering: &Steering) -> Result<(), PhysicsError> {
        if !steering.is_valid() {
            return Err(PhysicsError::Invalid(
                "a steering torque must be finite and not negative, and commands within -1..=1",
            ));
        }
        let ship = self
            .ships
            .get_mut(&id)
            .ok_or(PhysicsError::UnknownShip(id))?;
        ship.steering = *steering;
        Ok(())
    }

    /// What ship `id` has to work with in the water from now on, until this is set again.
    pub fn set_ship_fittings(&mut self, id: u32, fittings: &Fittings) -> Result<(), PhysicsError> {
        if fittings.len() > MAX_SHIP_FITTINGS {
            return Err(PhysicsError::Invalid("too many fittings on one ship"));
        }
        if !fittings.is_valid() {
            return Err(PhysicsError::Invalid(
                "fittings must be finite, amounts not negative, and a rudder's normal a unit vector",
            ));
        }
        let ship = self
            .ships
            .get_mut(&id)
            .ok_or(PhysicsError::UnknownShip(id))?;
        if ship.floating.fit(fittings) {
            self.physics.wake_up(ship.body, true);
        }
        Ok(())
    }

    /// What ship `id` has to fly with from now on, until this is set again. Engines draw from the tanks it has been given
    /// with [`Self::set_ship_tanks`].
    pub fn set_ship_parts(&mut self, id: u32, parts: &Parts) -> Result<(), PhysicsError> {
        if parts.len() > MAX_SHIP_PARTS {
            return Err(PhysicsError::Invalid("too many parts on one ship"));
        }
        if !parts.is_valid() {
            return Err(PhysicsError::Invalid(
                "parts must be finite, amounts not negative, shares within 0..=1 and directions unit vectors",
            ));
        }
        let ship = self.known(id)?;
        if ship.flying.fit(parts) {
            let body = ship.body;
            self.physics.wake_up(body, true);
        }
        Ok(())
    }

    /// Ship `id` has these tanks from now on. One that it had already keeps what is in it by now, whatever `tanks` says.
    pub fn set_ship_tanks(&mut self, id: u32, tanks: &[Tank]) -> Result<(), PhysicsError> {
        if tanks.len() > crate::MAX_SHIP_BLOCKS {
            return Err(PhysicsError::Invalid("too many tanks on one ship"));
        }
        if !tanks.iter().all(Tank::is_valid) {
            return Err(PhysicsError::Invalid(
                "a tank holds a finite amount, not negative and no more than fits in",
            ));
        }
        let ship = self.known(id)?;
        ship.flying.set_tanks(tanks);
        let handle = ship.body;
        let ship = self.ships.get_mut(&id).expect("just found");
        let physics = &mut self.physics;
        ship.weigh(&mut physics.bodies[handle], &physics.colliders);
        Ok(())
    }

    /// Ship `id`'s tanks, with what is in them now.
    pub fn ship_tanks(&self, id: u32) -> Option<&[Tank]> {
        Some(self.ships.get(&id)?.flying.tanks())
    }

    /// The air around ship `id`, until this is set again; `None` where there is none.
    pub fn set_ship_air(&mut self, id: u32, air: Option<Air>) -> Result<(), PhysicsError> {
        if !air.is_none_or(|air| air.is_valid()) {
            return Err(PhysicsError::Invalid("air must be finite and not negative"));
        }
        self.known(id)?.flying.air = air;
        Ok(())
    }

    /// The air around ship `id`, if there is any, and how the ship moves through it, in its own frame.
    pub fn ship_air(&self, id: u32) -> Option<(Air, [f64; 3])> {
        let ship = self.ships.get(&id)?;
        let air = ship.flying.air?;
        let body = &self.physics.bodies[ship.body];
        let flow = body.rotation().inverse() * (body.linvel() - vector(air.wind));
        Some((air, array(flow)))
    }

    /// How hot the skin of ship `id` is; `None` while there is nothing to tell.
    pub fn ship_heat(&self, id: u32) -> Option<SkinHeat> {
        self.ships.get(&id)?.flying.heat.now()
    }

    /// How many blocks of ship `id` have burnt through and weren't [taken](Self::take_ship_burnt) yet.
    pub fn ship_burnt(&self, id: u32) -> usize {
        self.ships.get(&id).map_or(0, |s| s.flying.heat.burnt())
    }

    /// Up to `most` blocks of ship `id` that have burnt through, each once. They stay part of it until it is
    /// [rebuilt](Self::rebuild_ship) or [split](Self::split_ship) without them.
    pub fn take_ship_burnt(&mut self, id: u32, most: usize) -> Result<Vec<[i32; 3]>, PhysicsError> {
        Ok(self.known(id)?.flying.heat.take_burnt(most))
    }

    /// Wakes ship `id` if it is asleep: something about it has changed that this world doesn't know of.
    pub fn wake_ship(&mut self, id: u32) -> Result<(), PhysicsError> {
        let body = self.known(id)?.body;
        self.physics.wake_up(body, true);
        Ok(())
    }

    /// Has ship `id` point some way, until this is set again, while its assist is on and its pilot doesn't turn it.
    pub fn set_ship_aim(&mut self, id: u32, aim: Option<Aim>) -> Result<(), PhysicsError> {
        let unit = |v: &[f64; 3]| (0.99..=1.01).contains(&v.iter().map(|x| x * x).sum::<f64>());
        if !aim.is_none_or(|aim| unit(&aim.nose) && unit(&aim.way)) {
            return Err(PhysicsError::Invalid("an aim takes two unit vectors"));
        }
        let ship = self
            .ships
            .get_mut(&id)
            .ok_or(PhysicsError::UnknownShip(id))?;
        ship.aim = aim;
        if !self.physics.bodies[ship.body].is_sleeping() {
            ship.followed = aim;
        } else if ship.steering.assist
            && aim.is_some_and(|aim| aim.is_away_from(ship.followed.as_ref()))
        {
            self.physics.wake_up(ship.body, true);
        }
        Ok(())
    }

    fn known(&mut self, id: u32) -> Result<&mut Ship, PhysicsError> {
        self.ships.get_mut(&id).ok_or(PhysicsError::UnknownShip(id))
    }

    /// Puts `water` (m³, at places in the ship's frame) into the spaces inside ship `id` that are there, instead of
    /// what they have.
    pub fn set_ship_water(
        &mut self,
        id: u32,
        water: &[([f64; 3], f64)],
    ) -> Result<(), PhysicsError> {
        if !water
            .iter()
            .all(|(p, amount)| finite(p) && amount.is_finite() && *amount >= 0.0)
        {
            return Err(PhysicsError::Invalid(
                "water needs a finite place and a finite amount, not negative",
            ));
        }
        let ship = self
            .ships
            .get_mut(&id)
            .ok_or(PhysicsError::UnknownShip(id))?;
        ship.floating.fill(water);
        self.physics.wake_up(ship.body, true);
        Ok(())
    }

    /// The water inside ship `id`, for [`Self::set_ship_water`] on a ship of the same blocks.
    pub fn ship_water(&self, id: u32) -> Option<Vec<([f64; 3], f64)>> {
        Some(self.ships.get(&id)?.floating.water())
    }

    /// How ship `id` lies in the water, after the last step it was awake for.
    pub fn ship_afloat(&self, id: u32) -> Option<Afloat> {
        Some(self.ships.get(&id)?.floating.afloat())
    }

    /// The boxes of air inside ship `id`, in its frame. None until it first met water. They stay the same until it is
    /// rebuilt.
    pub fn ship_spaces(&self, id: u32) -> Option<Vec<Cuboid>> {
        let spaces = self.ships.get(&id)?.floating.spaces();
        Some(
            spaces
                .iter()
                .map(|s| {
                    let at = |up: f64| [0, 1, 2].map(|i| s.center[i] + up * s.size[i] / 2.0);
                    Cuboid::new(at(-1.0), at(1.0))
                })
                .collect(),
        )
    }

    /// How high water stands in each of [`Self::ship_spaces`] above the middle of the space, along the world's
    /// vertical: −∞ if it is dry, ∞ if it is full.
    pub fn ship_levels(&self, id: u32) -> Option<Vec<f64>> {
        Some(self.ships.get(&id)?.floating.levels().collect())
    }

    /// Advances `steps` steps of [`STEP_SECONDS`] each.
    pub fn step(&mut self, steps: u32) -> Result<(), PhysicsError> {
        if steps > MAX_STEPS {
            return Err(PhysicsError::Invalid("too many steps in one call"));
        }
        for _ in 0..steps {
            let mut from = Vec::with_capacity(self.ships.len());
            let mut before = HashMap::with_capacity(self.ships.len());
            let Self {
                physics,
                sections,
                ships,
                water,
                breaks,
                ..
            } = self;
            for ship in ships.values_mut() {
                let body = &mut physics.bodies[ship.body];
                let center = vector(ship.mass.center);
                if let Some(back) = ship.tough.go_on(twist(body), *body.rotation(), center) {
                    body.set_linvel(body.linvel() + back.velocity, true);
                    body.set_angvel(body.angvel() + back.spin, true);
                    ship.scales.velocity += back.velocity;
                }
                before.insert(ship.body, twist(body));
                ship.flying.tells = *breaks && ship.tough.breaks();
                let colliders = &physics.colliders;
                let ground = |from, way, far| look(sections, colliders, from, way, far);
                ship.drive(body, colliders, water, ground);
                ship.scales
                    .fall(ship.pull - Vector::Y * body.gravity_scale());
                from.push(*body.position());
            }
            self.physics.step();
            self.stop_at_terrain(&from);
            self.knock_ships(&before);
        }
        Ok(())
    }

    /// Finds what the last step did to each ship, which moved as `before` says until then.
    fn knock_ships(&mut self, before: &HashMap<RigidBodyHandle, Twist>) {
        let Self {
            physics,
            sections,
            ships,
            breaks,
            ..
        } = self;
        for ship in ships.values_mut() {
            let body = &physics.bodies[ship.body];
            let after = twist(body);
            if !*breaks || body.is_sleeping() || !body.is_enabled() {
                ship.tough.rest(after);
                continue;
            }
            if ship.tough.is_wrecked() {
                continue;
            }
            let pose = *body.position();
            let solid = |place: Vector| {
                let p = pose.transform_point(place);
                let pos = section_at(p);
                sections.get(&pos).is_some_and(|section| {
                    is_solid(section, &physics.colliders, p - section_origin(pos), p)
                })
            };
            ship.tough.loads.clone_from(&ship.flying.did);
            let gravity = body.gravity_scale();
            let moved = Moved {
                mass: &ship.mass,
                rotation: pose.rotation,
                before: before[&ship.body],
                after,
                fallen: (ship.pull - Vector::Y * gravity) * STEP_SECONDS,
                tanks: ship.flying.tanks(),
            };
            let touches = touches(physics, body, ship.body, before);
            ship.tough.check(&moved, &touches, solid);
            if ship.tough.breaks() && !ship.tough.is_wrecked() {
                let moving = Moving {
                    center: body.center_of_mass(),
                    velocity: after.velocity,
                    spin: after.spin,
                };
                let lumps = ship.tough.lumps();
                let (strain, weak) = ship.floating.press(lumps, &pose, &moving, gravity);
                ship.tough.pressed(strain, weak);
            }
        }
    }

    /// Puts ships that passed into terrain in the last step, from the poses `from`, back to where they met it.
    fn stop_at_terrain(&mut self, from: &[Pose]) {
        if self.terrain.is_none() && self.sections.is_empty() {
            return;
        }
        let colliders = &self.physics.colliders;
        for (ship, from) in self.ships.values().zip(from) {
            let body = &self.physics.bodies[ship.body];
            if body.is_sleeping() {
                continue;
            }
            // One feeler is mostly in the same section as the last.
            let first = section_at(from.translation);
            let last = Cell::new((first, self.sections.get(&first)));
            let met = ship.feelers.stop(
                from,
                body.position(),
                |a, b| self.has_terrain(a, b),
                |p| {
                    let pos = section_at(p);
                    if last.get().0 != pos {
                        last.set((pos, self.sections.get(&pos)));
                    }
                    last.get().1.is_some_and(|section| {
                        is_solid(section, colliders, p - section_origin(pos), p)
                    })
                },
            );
            if let Some(pose) = met {
                self.physics.bodies[ship.body].set_position(pose, true);
            }
        }
    }

    /// Whether any section between the corners `a` and `b` has terrain that collides.
    fn has_terrain(&self, a: Vector, b: Vector) -> bool {
        let (a, b) = (section_at(a), section_at(b));
        (a.y..=b.y).any(|y| {
            (a.z..=b.z).any(|z| {
                (a.x..=b.x).any(|x| {
                    self.sections
                        .get(&SectionPos { x, y, z })
                        .is_some_and(|s| s.partial.is_some() || s.full.iter().any(|&w| w != 0))
                })
            })
        })
    }

    /// The number of ships.
    pub fn ship_count(&self) -> usize {
        self.ships.len()
    }

    /// Ship `id`'s state, if it exists.
    pub fn ship(&self, id: u32) -> Option<ShipState> {
        self.ships.get(&id).map(|s| self.state(id, s))
    }

    /// Every ship's state, by id.
    pub fn ships(&self) -> Vec<ShipState> {
        self.ships
            .iter()
            .map(|(&id, s)| self.state(id, s))
            .collect()
    }

    fn state(&self, id: u32, ship: &Ship) -> ShipState {
        let body = &self.physics.bodies[ship.body];
        let pose = body.position();
        let q = pose.rotation;
        ShipState {
            id,
            motion: ShipMotion {
                position: array(pose.translation),
                rotation: [q.x, q.y, q.z, q.w],
                linvel: array(body.linvel()),
                angvel: array(body.angvel()),
            },
            sleeping: body.is_sleeping(),
            weight: ship.scales.weight,
            jolt: ship.tough.jolt(),
            strain: ship.tough.strain(),
            damaged: ship.tough.damaged(),
        }
    }

    /// Ship `id`'s mass properties in its own frame, if it exists.
    pub fn ship_mass(&self, id: u32) -> Option<ShipMass> {
        let ship = self.ships.get(&id)?;
        Some(blocks::from_rapier(
            &self.physics.bodies[ship.body]
                .mass_properties()
                .local_mprops,
        ))
    }
}
