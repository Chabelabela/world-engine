//! A physics world: terrain sections and ships, stepped at a fixed rate.

use crate::blocks::{
    self, BlockShape, Cuboid, MAX_BLOCK_BOXES, MAX_SHIP_BLOCKS, ShipBlock, ShipMass,
};
use crate::floating::{Afloat, Fittings, Floating, Moving, Six};
use crate::steering::{self, Steering};
use crate::sweep::Feelers;
use crate::water::{STILL_WATER, Water};
use crate::{SECTION_BLOCKS, SECTION_SIZE, SECTION_WORDS};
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
    mass: ShipMass,
    forces: Vec<ShipForce>,
    torque: [f64; 3],
    /// What pulls on every part of it besides its gravity, in m/s².
    pull: Vector,
    steering: Steering,
    /// The attitude the wheels hold, if they do.
    held: Option<Rotation>,
    floating: Floating,
    feelers: Feelers,
    /// How it moved in the last step in the water: velocity and spin.
    moved: [f64; 6],
    scales: Scales,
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
        !self.forces.is_empty()
            || self.torque != [0.0; 3]
            || self.steering.is_commanded()
            || self.floating.is_driven()
    }

    /// Sets the forces and torques on the ship's body for one step: what its parts do, and the water.
    fn drive(&mut self, body: &mut RigidBody, water: &Water) {
        let driven = self.is_driven();
        if !driven && body.is_sleeping() {
            return;
        }
        let parts = self.parts(body);
        let (push, moves) = match self.water(body, water, parts.unwrap_or_default()) {
            Some((push, rests)) => (push, !rests),
            None => match parts {
                Some(push) => (push, false),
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

    /// What thrusters and wheels do this step, if there are any.
    fn parts(&mut self, body: &RigidBody) -> Option<Push> {
        let pushed = !self.forces.is_empty() || self.torque != [0.0; 3];
        if !pushed && !self.steering.is_active() && self.pull == Vector::ZERO {
            return None;
        }
        // The forces turn with the ship, so they are put in world terms every step.
        let rotation = *body.rotation();
        let mut force = Vector::ZERO;
        let mut torque = vector(self.torque);
        let center = vector(self.mass.center);
        for f in &self.forces {
            force += vector(f.force);
            torque += (vector(f.point) - center).cross(vector(f.force));
        }
        if self.steering.is_active() {
            let spin = rotation.inverse() * body.angvel();
            torque += steering::torque(
                &self.steering,
                &mut self.held,
                &self.mass,
                rotation,
                spin,
                torque,
            );
        }
        let pull = self.pull * self.mass.mass;
        Some((rotation * force + pull, rotation * torque))
    }

    /// What acts on the ship this step if it is in the water, or has some aboard: `parts`, and the water. True if it
    /// is at rest.
    fn water(&mut self, body: &RigidBody, water: &Water, parts: Push) -> Option<(Push, bool)> {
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
        let effect = self
            .floating
            .step(&pose, &moving, water, gravity.max(0.0), dt)?;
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

fn six(a: Vector, b: Vector) -> [f64; 6] {
    [a.x, a.y, a.z, b.x, b.y, b.z]
}

/// A ship's blocks, checked and summed up.
struct Build {
    full: Vec<IVector>,
    boxes: Vec<(Pose, SharedShape)>,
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

/// Terrain and ships. See the crate documentation.
pub struct World {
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
            .map(|s| s.body)
            .filter(|&h| {
                let body = &self.physics.bodies[h];
                body.is_sleeping()
                    && body
                        .colliders()
                        .iter()
                        .any(|&c| self.physics.colliders[c].compute_aabb().intersects(&near))
            })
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
                forces: Vec::new(),
                pull: Vector::ZERO,
                torque: [0.0; 3],
                steering: Steering::NONE,
                held: None,
                floating: Floating::new(blocks),
                feelers: build.feelers(),
                moved: [0.0; 6],
                scales: Scales::new(vector(motion.linvel)),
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
        let builder = RigidBodyBuilder::dynamic()
            .pose(pose)
            .linvel(old.linvel() + faster)
            .angvel(old.angvel())
            .gravity_scale(old.gravity_scale());
        self.physics.remove_body(ship.body);
        let handle = self.insert_body(&build, builder);
        let ship = self.ships.get_mut(&id).expect("found above");
        ship.body = handle;
        ship.mass = build.mass;
        ship.scales.velocity += faster;
        ship.floating.rebuild(blocks, &pose, &self.water);
        ship.feelers = build.feelers();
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
        }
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
            for ship in self.ships.values_mut() {
                let body = &mut self.physics.bodies[ship.body];
                ship.drive(body, &self.water);
                ship.scales
                    .fall(ship.pull - Vector::Y * body.gravity_scale());
                from.push(*body.position());
            }
            self.physics.step();
            self.stop_at_terrain(&from);
        }
        Ok(())
    }

    /// Puts ships that passed into terrain in the last step, from the poses `from`, back to where they met it.
    fn stop_at_terrain(&mut self, from: &[Pose]) {
        if self.terrain.is_none() && self.sections.is_empty() {
            return;
        }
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
                    last.get()
                        .1
                        .is_some_and(|section| self.is_solid(section, p - section_origin(pos), p))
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

    /// Whether `p`, which is at `local` in `section`, is inside a block.
    fn is_solid(&self, section: &Section, local: Vector, p: Vector) -> bool {
        let local = local.clamp(Vector::ZERO, Vector::splat(15.0));
        let index = local.y as usize * 256 + local.z as usize * 16 + local.x as usize;
        section.full[index / 64] >> (index % 64) & 1 == 1
            || section
                .partial
                .is_some_and(|c| self.physics.colliders[c].shape().contains_local_point(p))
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
