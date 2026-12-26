//! Physics worlds (M2a): terrain, water (M2f), ships and their orbits (M3), behind an opaque handle.
//!
//! Layouts shared with `NativeCore.java`, all little-endian native values:
//! - **motion**, 13 doubles: position (x, y, z), rotation quaternion
//!   (x, y, z, w), linear velocity (x, y, z), angular velocity (x, y, z).
//! - **clock**, 3 doubles: the ships' and the planets' clock in seconds, then
//!   how fast the second runs against the first.
//! - **orbit**: a body's index and a motion whose position is that of the
//!   ship's centre of mass, all about that body along axes that don't turn.
//! - **ship record**, 42 doubles: the id, the motion, 1 if asleep or 0, then
//!   how it lies in the water (`we_physics::Afloat`): how high the water
//!   around it stands (−∞ for none), what it displaces and could displace,
//!   the water inside it, all in m³, what its pumps throw out in m³/s, and
//!   the number of its hull, which changes with its spaces; then the body it
//!   orbits, or −1 on a surface; how often it left the path it coasted on; and
//!   the seconds until it gets below `we_sim::LOW` if it coasts (infinite if
//!   it won't, 0 if that isn't known yet); then how much of its weight something
//!   holds up (`we_physics::ShipState::weight`; 1 in orbit); then its mass, with
//!   what is in its tanks; the density (kg/m³), pressure (Pa) and temperature (K)
//!   of the air around it, all 0 for none, and how it moves through that (x, y, z)
//!   in its own frame; and its centre of mass (x, y, z), there too; then its skin
//!   (`we_physics::SkinHeat`): the hottest patch in K, how close the worst is to
//!   its limit (1 where it burns), and how warm the air gets that the ship stops,
//!   all 0 while it is cold; and how many burnt blocks wait to be
//!   [taken](we_physics_take_burnt); then how much its weakest joint had to stand
//!   as a share of what it can, the hardest jolt aboard in m/s, both since the
//!   last advance, and how many broken blocks and joints wait to be
//!   [taken](we_physics_take_damage). In orbit, its motion is an orbit's.
//! - **block**, 4 ints: x, y, z on the ship's grid, then its shape:
//!   [`WE_PHYSICS_SHAPE_FULL`] (−1) for a full cube, 0 for no collision, or
//!   k ≥ 1 for the next k boxes of the box array.
//! - **matter** of a block, 3 doubles: its mass in kg, how hot its skin may
//!   get in K (infinite if no air burns it), and how strong it is in Pa (infinite
//!   if nothing breaks it).
//! - **box**, 6 doubles: min (x, y, z), then max (x, y, z).
//! - **force**, 6 doubles: force (x, y, z) in newtons, then the point it acts
//!   at (x, y, z), both in the ship's frame.
//! - **fittings**: propellers of 6 doubles (point, push in newtons), rudders of
//!   7 (point, unit normal, area in m²), ballast of 4 (point, mass) and pumps
//!   of 4 (the middle of the pump's block, m³/s), all in the ship's frame.
//! - **parts** (`we_physics::Parts`), all in the ship's frame: engines of 11
//!   doubles (point, push in newtons, the share of that left at sea level, kg/s,
//!   swivel in radians, power from 0 to 1, the number of its tanks or −1 for one
//!   that needs none); gas jets of 6 (point, newtons, kg/s, tanks); surfaces of 8
//!   (point, unit normal, m², how far they turn in radians); parachutes of 5
//!   (point, m², most newtons); legs of 13 (point, unit way, length, stroke, most
//!   newtons, the unit way its wheel rolls or 0 for a foot, brake from 0 to 1).
//! - **tank**, 7 doubles: its block (x, y, z), 0 for fuel or 1 for oxidizer, its
//!   number, how much fits in and how much is in, in kg.
//! - **water aboard**, 4 doubles: a point in the ship's frame, then m³.
//! - **mass**, 13 doubles: the mass, the centre of mass (x, y, z) in the
//!   ship's frame, then the inertia tensor about it, row by row.
//!
//! A `WePhysics` is **not** thread-safe: calls on one handle must not
//! overlap, though they may come from different threads in turn.

use crate::{WE_ERR_BAD_INDEX, WE_ERR_INVALID, WE_ERR_NULL, WE_OK, guard};
use std::panic::{AssertUnwindSafe, catch_unwind};
use we_orbit::BodyId;
use we_physics::{
    Ballast, BlockShape, Chute, Cuboid, ENDLESS, Engine, Fittings, Jet, Leg, MAX_BLOCK_BOXES,
    MAX_SHIP_BLOCKS, MAX_SHIP_FITTINGS, MAX_SHIP_FORCES, MAX_SHIP_PARTS, Parts, PhysicsError,
    Propellant, Propeller, Pump, Rudder, SECTION_BLOCKS, SECTION_WORDS, SectionPos, ShipBlock,
    ShipForce, ShipMotion, Steering, Surface, Tank,
};
use we_sim::{Clock, Heading, Orbit, OrbitError, Sim};

/// A block's shape code for a full cube.
pub const WE_PHYSICS_SHAPE_FULL: i32 = -1;
/// Ship `id` already exists.
pub const WE_ERR_EXISTS: i32 = -4;
/// The ship is in orbit and should be on a surface, or the other way round.
pub const WE_ERR_FRAME: i32 = -5;
/// There is no planet's surface where the ship is.
pub const WE_ERR_NO_PLANET: i32 = -6;
/// Doubles in a motion.
pub const WE_PHYSICS_MOTION_LEN: usize = 13;
/// Doubles in a ship record.
pub const WE_PHYSICS_SHIP_LEN: usize = 42;
/// Doubles in a block's matter.
pub const WE_PHYSICS_MATTER_LEN: usize = 3;
/// Ints in a thing that broke.
pub const WE_PHYSICS_BROKEN_LEN: usize = 4;
/// Doubles in a ship's mass properties.
pub const WE_PHYSICS_MASS_LEN: usize = 13;

/// Opaque handle owned by the Java side.
pub struct WePhysics(Sim);

fn status(result: Result<(), PhysicsError>) -> i32 {
    match result {
        Ok(()) => WE_OK,
        Err(PhysicsError::Invalid(_)) => WE_ERR_INVALID,
        Err(PhysicsError::UnknownShip(_)) => WE_ERR_BAD_INDEX,
        Err(PhysicsError::DuplicateShip(_)) => WE_ERR_EXISTS,
    }
}

fn orbit_status(result: Result<(), OrbitError>) -> i32 {
    match result {
        Ok(()) => WE_OK,
        Err(OrbitError::Physics(error)) => status(Err(error)),
        Err(OrbitError::WrongFrame(_)) => WE_ERR_FRAME,
        Err(OrbitError::NoPlanet(_)) => WE_ERR_NO_PLANET,
    }
}

/// Reads `n` values from `ptr`, which needn't be aligned.
///
/// # Safety
/// `ptr` must be valid for reading `n` values of `T` (it may be dangling if `n` is 0).
pub(crate) unsafe fn read<T: Copy>(ptr: *const T, n: usize) -> Vec<T> {
    (0..n)
        .map(|i| unsafe { ptr.add(i).read_unaligned() })
        .collect()
}

/// # Safety
/// `ptr` must be valid for writing `values.len()` doubles; it needn't be aligned.
pub(crate) unsafe fn write(ptr: *mut f64, values: &[f64]) {
    for (i, v) in values.iter().enumerate() {
        unsafe { ptr.add(i).write_unaligned(*v) };
    }
}

fn motion_from(v: &[f64]) -> ShipMotion {
    ShipMotion {
        position: [v[0], v[1], v[2]],
        rotation: [v[3], v[4], v[5], v[6]],
        linvel: [v[7], v[8], v[9]],
        angvel: [v[10], v[11], v[12]],
    }
}

fn cuboids(v: &[f64]) -> Vec<Cuboid> {
    v.chunks_exact(6)
        .map(|b| Cuboid::new([b[0], b[1], b[2]], [b[3], b[4], b[5]]))
        .collect()
}

/// The blocks of a ship: their positions and shapes, their matter, and boxes. `None` if the shapes don't use exactly the
/// boxes there are.
fn ship_blocks(codes: &[i32], matter: &[f64], boxes: &[f64]) -> Option<Vec<ShipBlock>> {
    let mut all_boxes = cuboids(boxes).into_iter();
    let mut ship = Vec::with_capacity(codes.len() / 4);
    for (code, matter) in codes
        .chunks_exact(4)
        .zip(matter.chunks_exact(WE_PHYSICS_MATTER_LEN))
    {
        let shape = match code[3] {
            WE_PHYSICS_SHAPE_FULL => BlockShape::Full,
            0 => BlockShape::Empty,
            k if k > 0 && k as usize <= MAX_BLOCK_BOXES => {
                let own: Vec<Cuboid> = all_boxes.by_ref().take(k as usize).collect();
                if own.len() != k as usize {
                    return None;
                }
                BlockShape::Boxes(own)
            }
            _ => return None,
        };
        ship.push(ShipBlock {
            pos: [code[0], code[1], code[2]],
            mass: matter[0],
            limit: matter[1],
            strength: matter[2],
            shape,
        });
    }
    all_boxes.next().is_none().then_some(ship)
}

/// Writes up to `capacity` records of `N` doubles to `out`, and returns how many there are.
///
/// # Safety
/// `out` must be valid for writing `N · capacity` doubles; it needn't be aligned.
unsafe fn write_all<const N: usize>(out: *mut f64, capacity: u32, records: &[[f64; N]]) -> i32 {
    for (i, r) in records.iter().take(capacity as usize).enumerate() {
        unsafe { write(out.add(i * N), r) };
    }
    i32::try_from(records.len()).unwrap_or(i32::MAX)
}

/// A new, empty physics world, or null on failure. Free it with [`we_physics_free`].
#[unsafe(no_mangle)]
pub extern "C" fn we_physics_new() -> *mut WePhysics {
    catch_unwind(|| Box::into_raw(Box::new(WePhysics(Sim::new())))).unwrap_or(std::ptr::null_mut())
}

/// # Safety
/// `world` must be null or a live pointer from [`we_physics_new`], and must not be used after this call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_free(world: *mut WePhysics) {
    if !world.is_null() {
        // A panic while dropping must not unwind into the JVM.
        let _ = catch_unwind(AssertUnwindSafe(|| drop(unsafe { Box::from_raw(world) })));
    }
}

/// Sets terrain section (`sx`, `sy`, `sz`): `full` holds its 64-word mask of
/// full-cube blocks (`we_physics::World::set_section`), `boxes` its other
/// blocks' `box_count` boxes in the section's frame.
///
/// # Safety
/// `world` must be null or live; `full` must be null or valid for reading 64
/// `u64`s; `boxes` must be valid for reading `6 · box_count` doubles (or null
/// if `box_count` is 0). None needs to be aligned.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_section(
    world: *mut WePhysics,
    sx: i32,
    sy: i32,
    sz: i32,
    full: *const u64,
    boxes: *const f64,
    box_count: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    if full.is_null() || (boxes.is_null() && box_count > 0) {
        return WE_ERR_NULL;
    }
    let box_count = box_count as usize;
    if box_count > SECTION_BLOCKS * MAX_BLOCK_BOXES {
        return WE_ERR_INVALID;
    }
    guard(|| {
        let mask: [u64; SECTION_WORDS] = unsafe { read(full, SECTION_WORDS) }
            .try_into()
            .expect("64 words");
        let partial = cuboids(&unsafe { read(boxes, 6 * box_count) });
        status(world.0.world_mut().set_section(
            SectionPos {
                x: sx,
                y: sy,
                z: sz,
            },
            &mask,
            &partial,
        ))
    })
}

/// Sets the water of terrain section (`sx`, `sy`, `sz`): how full of it each of its 4096 blocks is, in ninths from 0
/// to 8, x fastest, then z, then y. Null for no water.
///
/// # Safety
/// `world` must be null or live; `ninths` must be null or valid for reading 4096 bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_section_water(
    world: *mut WePhysics,
    sx: i32,
    sy: i32,
    sz: i32,
    ninths: *const u8,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    guard(|| {
        let water: Option<[u8; SECTION_BLOCKS]> = (!ninths.is_null()).then(|| {
            unsafe { read(ninths, SECTION_BLOCKS) }
                .try_into()
                .expect("4096 bytes")
        });
        let pos = SectionPos {
            x: sx,
            y: sy,
            z: sz,
        };
        status(world.0.world_mut().set_section_water(pos, water.as_ref()))
    })
}

/// Removes terrain section (`sx`, `sy`, `sz`) and its water; nothing happens if it wasn't set.
///
/// # Safety
/// `world` must be null or live.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_clear_section(
    world: *mut WePhysics,
    sx: i32,
    sy: i32,
    sz: i32,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    guard(|| {
        world.0.world_mut().clear_section(SectionPos {
            x: sx,
            y: sy,
            z: sz,
        });
        WE_OK
    })
}

/// Adds ship `id` made of `block_count` blocks (4 ints each) with their
/// `matter`, whose boxes are the `box_count` boxes of `boxes`, taken in
/// block order. `motion` is its starting motion. Returns `WE_ERR_EXISTS` if
/// the id is taken and `WE_ERR_INVALID` for bad blocks
/// (`we_physics::World::add_ship`), or if the blocks' shapes don't use
/// exactly `box_count` boxes.
///
/// # Safety
/// `world` must be null or live; `motion` must be null or valid for reading
/// 13 doubles; `blocks`, `matter` and `boxes` must be valid for reading
/// `4 · block_count` ints, `2 · block_count` doubles and `6 · box_count` doubles
/// (each may be null if its count is 0). None needs to be aligned.
#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "C" fn we_physics_add_ship(
    world: *mut WePhysics,
    id: u32,
    motion: *const f64,
    blocks: *const i32,
    matter: *const f64,
    block_count: u32,
    boxes: *const f64,
    box_count: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    if motion.is_null()
        || ((blocks.is_null() || matter.is_null()) && block_count > 0)
        || (boxes.is_null() && box_count > 0)
    {
        return WE_ERR_NULL;
    }
    let (block_count, box_count) = (block_count as usize, box_count as usize);
    if block_count > MAX_SHIP_BLOCKS || box_count > MAX_SHIP_BLOCKS * MAX_BLOCK_BOXES {
        return WE_ERR_INVALID;
    }
    guard(|| {
        let motion = motion_from(&unsafe { read(motion, WE_PHYSICS_MOTION_LEN) });
        let codes = unsafe { read(blocks, 4 * block_count) };
        let matter = unsafe { read(matter, WE_PHYSICS_MATTER_LEN * block_count) };
        let boxes = unsafe { read(boxes, 6 * box_count) };
        match ship_blocks(&codes, &matter, &boxes) {
            Some(ship) => status(world.0.world_mut().add_ship(id, &motion, &ship)),
            None => WE_ERR_INVALID,
        }
    })
}

/// Ship `id` is made of these blocks from now on, given as for [`we_physics_add_ship`]. It moves on as it did, and
/// the water aboard stays where it is.
///
/// # Safety
/// As for [`we_physics_add_ship`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_rebuild_ship(
    world: *mut WePhysics,
    id: u32,
    blocks: *const i32,
    matter: *const f64,
    block_count: u32,
    boxes: *const f64,
    box_count: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    if (blocks.is_null() || matter.is_null()) && block_count > 0 || boxes.is_null() && box_count > 0
    {
        return WE_ERR_NULL;
    }
    let (block_count, box_count) = (block_count as usize, box_count as usize);
    if block_count > MAX_SHIP_BLOCKS || box_count > MAX_SHIP_BLOCKS * MAX_BLOCK_BOXES {
        return WE_ERR_INVALID;
    }
    guard(|| {
        let codes = unsafe { read(blocks, 4 * block_count) };
        let matter = unsafe { read(matter, WE_PHYSICS_MATTER_LEN * block_count) };
        let boxes = unsafe { read(boxes, 6 * box_count) };
        match ship_blocks(&codes, &matter, &boxes) {
            Some(ship) => status(world.0.rebuild_ship(id, &ship)),
            None => WE_ERR_INVALID,
        }
    })
}

/// Removes ship `id`; `WE_ERR_BAD_INDEX` if there is none.
///
/// # Safety
/// `world` must be null or live.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_remove_ship(world: *mut WePhysics, id: u32) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    guard(|| status(world.0.remove_ship(id)))
}

/// Moves ship `id` to `motion` (13 doubles) in the level at once, and wakes it if
/// that changes its pose or velocities. A ship in orbit leaves it for there.
///
/// # Safety
/// `world` must be null or live; `motion` must be null or valid for reading 13 doubles.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_ship_motion(
    world: *mut WePhysics,
    id: u32,
    motion: *const f64,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    if motion.is_null() {
        return WE_ERR_NULL;
    }
    guard(|| {
        let motion = motion_from(&unsafe { read(motion, WE_PHYSICS_MOTION_LEN) });
        status(world.0.set_ship_motion(id, &motion))
    })
}

/// Ship `id`'s gravity in m/s² along −Y, unless it is over a planet.
///
/// # Safety
/// `world` must be null or live.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_ship_gravity(
    world: *mut WePhysics,
    id: u32,
    gravity: f64,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    guard(|| status(world.0.world_mut().set_ship_gravity(id, gravity)))
}

/// The `force_count` forces (6 doubles each) and the torque (3 doubles, N·m)
/// acting on ship `id`, all in its frame, until set again.
///
/// # Safety
/// `world` must be null or live; `forces` must be valid for reading
/// `6 · force_count` doubles (or null if `force_count` is 0); `torque` must
/// be null or valid for reading 3 doubles.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_ship_controls(
    world: *mut WePhysics,
    id: u32,
    forces: *const f64,
    force_count: u32,
    torque: *const f64,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    if torque.is_null() || (forces.is_null() && force_count > 0) {
        return WE_ERR_NULL;
    }
    let force_count = force_count as usize;
    if force_count > MAX_SHIP_FORCES {
        return WE_ERR_INVALID;
    }
    guard(|| {
        let forces: Vec<ShipForce> = unsafe { read(forces, 6 * force_count) }
            .chunks_exact(6)
            .map(|f| ShipForce {
                force: [f[0], f[1], f[2]],
                point: [f[3], f[4], f[5]],
            })
            .collect();
        let t = unsafe { read(torque, 3) };
        status(
            world
                .0
                .world_mut()
                .set_ship_controls(id, &forces, [t[0], t[1], t[2]]),
        )
    })
}

/// What ship `id`'s reaction wheels do until set again: at most `torque` N·m
/// about each axis of the ship; `command`, 6 doubles from −1 to 1, how hard
/// the pilot turns it about each and has gas jets push it along each; `assist`, not 0 for wheels that hold its
/// attitude and turn it at a steady rate (`we_physics::Steering`).
///
/// # Safety
/// `world` must be null or live; `command` must be null or valid for reading
/// 6 doubles.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_ship_steering(
    world: *mut WePhysics,
    id: u32,
    torque: f64,
    command: *const f64,
    assist: i32,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    if command.is_null() {
        return WE_ERR_NULL;
    }
    guard(|| {
        let c = unsafe { read(command, 6) };
        let steering = Steering {
            torque,
            command: [c[0], c[1], c[2]],
            assist: assist != 0,
            push: [c[3], c[4], c[5]],
        };
        status(world.0.world_mut().set_ship_steering(id, &steering))
    })
}

/// What ship `id` has to work with in the water until set again: `values` holds its `propellers` propellers, then its
/// rudders, its ballast and its pumps.
///
/// # Safety
/// `world` must be null or live; `values` must be valid for reading
/// `6 · propellers + 7 · rudders + 4 · ballast + 4 · pumps` doubles (or null if there are none).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_ship_fittings(
    world: *mut WePhysics,
    id: u32,
    values: *const f64,
    propellers: u32,
    rudders: u32,
    ballast: u32,
    pumps: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    let counts = [propellers, rudders, ballast, pumps].map(|n| n as usize);
    if values.is_null() && counts != [0; 4] {
        return WE_ERR_NULL;
    }
    if counts.iter().any(|&n| n > MAX_SHIP_FITTINGS) {
        return WE_ERR_INVALID;
    }
    guard(|| {
        let lengths = [6 * counts[0], 7 * counts[1], 4 * counts[2], 4 * counts[3]];
        let v = unsafe { read(values, lengths.iter().sum()) };
        let (propellers, v) = v.split_at(lengths[0]);
        let (rudders, v) = v.split_at(lengths[1]);
        let (ballast, pumps) = v.split_at(lengths[2]);
        let fittings = Fittings {
            propellers: propellers
                .chunks_exact(6)
                .map(|p| Propeller {
                    point: [p[0], p[1], p[2]],
                    push: [p[3], p[4], p[5]],
                })
                .collect(),
            rudders: rudders
                .chunks_exact(7)
                .map(|r| Rudder {
                    point: [r[0], r[1], r[2]],
                    normal: [r[3], r[4], r[5]],
                    area: r[6],
                })
                .collect(),
            ballast: ballast
                .chunks_exact(4)
                .map(|b| Ballast {
                    point: [b[0], b[1], b[2]],
                    mass: b[3],
                })
                .collect(),
            pumps: pumps
                .chunks_exact(4)
                .map(|p| Pump {
                    point: [p[0], p[1], p[2]],
                    rate: p[3],
                })
                .collect(),
        };
        status(world.0.world_mut().set_ship_fittings(id, &fittings))
    })
}

/// The number of the tanks that −1 stands for: none.
fn tanks_from(v: f64) -> Option<u32> {
    if v == -1.0 {
        Some(ENDLESS)
    } else {
        (0.0..f64::from(ENDLESS)).contains(&v).then_some(v as u32)
    }
}

/// What ship `id` has to fly with until set again: `values` holds its `engines` engines, then its gas jets, its
/// surfaces, its parachutes that are out and its legs that are.
///
/// # Safety
/// `world` must be null or live; `values` must be valid for reading
/// `11 · engines + 6 · jets + 8 · surfaces + 5 · chutes + 13 · legs` doubles (or null if there are none).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_ship_parts(
    world: *mut WePhysics,
    id: u32,
    values: *const f64,
    engines: u32,
    jets: u32,
    surfaces: u32,
    chutes: u32,
    legs: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    let counts = [engines, jets, surfaces, chutes, legs].map(|n| n as usize);
    if values.is_null() && counts != [0; 5] {
        return WE_ERR_NULL;
    }
    if counts.iter().any(|&n| n > MAX_SHIP_PARTS) {
        return WE_ERR_INVALID;
    }
    guard(|| {
        let widths = [11, 6, 8, 5, 13];
        let all: usize = counts.iter().zip(widths).map(|(n, w)| n * w).sum();
        let v = unsafe { read(values, all) };
        let (engines, v) = v.split_at(widths[0] * counts[0]);
        let (jets, v) = v.split_at(widths[1] * counts[1]);
        let (surfaces, v) = v.split_at(widths[2] * counts[2]);
        let (chutes, legs) = v.split_at(widths[3] * counts[3]);
        let at = |v: &[f64], i: usize| [v[i], v[i + 1], v[i + 2]];
        let engines = engines.chunks_exact(widths[0]).map(|e| {
            Some(Engine {
                point: at(e, 0),
                push: at(e, 3),
                dense: e[6],
                flow: e[7],
                swivel: e[8],
                power: e[9],
                tanks: tanks_from(e[10])?,
            })
        });
        let jets = jets.chunks_exact(widths[1]).map(|j| {
            Some(Jet {
                point: at(j, 0),
                push: j[3],
                flow: j[4],
                tanks: tanks_from(j[5])?,
            })
        });
        let (Some(engines), Some(jets)) = (engines.collect(), jets.collect()) else {
            return WE_ERR_INVALID;
        };
        let parts = Parts {
            engines,
            jets,
            surfaces: surfaces
                .chunks_exact(widths[2])
                .map(|s| Surface {
                    point: at(s, 0),
                    normal: at(s, 3),
                    area: s[6],
                    turns: s[7],
                })
                .collect(),
            chutes: chutes
                .chunks_exact(widths[3])
                .map(|c| Chute {
                    point: at(c, 0),
                    area: c[3],
                    most: c[4],
                })
                .collect(),
            legs: legs
                .chunks_exact(widths[4])
                .map(|l| Leg {
                    point: at(l, 0),
                    way: at(l, 3),
                    length: l[6],
                    stroke: l[7],
                    most: l[8],
                    rolls: at(l, 9),
                    brake: l[12],
                })
                .collect(),
        };
        status(world.0.world_mut().set_ship_parts(id, &parts))
    })
}

/// Ship `id` has the `count` tanks of `values` (7 doubles each) from now on. One that it had already, in the same block
/// for the same thing, keeps what is in it by now, whatever `values` says.
///
/// # Safety
/// `world` must be null or live; `values` must be valid for reading `7 · count` doubles (or null if `count` is 0).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_ship_tanks(
    world: *mut WePhysics,
    id: u32,
    values: *const f64,
    count: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    if values.is_null() && count > 0 {
        return WE_ERR_NULL;
    }
    if count as usize > MAX_SHIP_BLOCKS {
        return WE_ERR_INVALID;
    }
    guard(|| {
        let v = unsafe { read(values, 7 * count as usize) };
        let tanks = v.chunks_exact(7).map(|t| {
            Some(Tank {
                pos: [t[0] as i32, t[1] as i32, t[2] as i32],
                holds: match t[3] {
                    0.0 => Propellant::Fuel,
                    1.0 => Propellant::Oxidizer,
                    _ => return None,
                },
                tanks: tanks_from(t[4])?,
                capacity: t[5],
                amount: t[6],
            })
        });
        match tanks.collect::<Option<Vec<_>>>() {
            Some(tanks) => status(world.0.world_mut().set_ship_tanks(id, &tanks)),
            None => WE_ERR_INVALID,
        }
    })
}

/// Writes how much is in each of ship `id`'s tanks, in kg, in the order they were given in, to `out`: up to `capacity`
/// doubles. After a split, a ship has those of its tanks that are at its blocks, in the same order. Returns how many
/// there are, or `WE_ERR_BAD_INDEX` if there is no such ship.
///
/// # Safety
/// `world` must be null or live; `out` must be valid for writing `capacity` doubles (or null if `capacity` is 0).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_read_ship_tanks(
    world: *const WePhysics,
    id: u32,
    out: *mut f64,
    capacity: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_ref() }) else {
        return WE_ERR_NULL;
    };
    if out.is_null() && capacity > 0 {
        return WE_ERR_NULL;
    }
    guard(|| match world.0.world().ship_tanks(id) {
        Some(tanks) => {
            let amounts: Vec<_> = tanks.iter().map(|t| [t.amount]).collect();
            unsafe { write_all(out, capacity, &amounts) }
        }
        None => WE_ERR_BAD_INDEX,
    })
}

/// Writes which blocks of ship `id` have burnt through and weren't taken yet to `out`: up to `capacity` places of 3 ints
/// (x, y, z). Returns how many, or `WE_ERR_BAD_INDEX` if there is no such ship. They stay part of it until it is rebuilt
/// or split without them.
///
/// # Safety
/// `world` must be null or live; `out` must be valid for writing `3 · capacity` ints (or null if `capacity` is 0). It
/// needn't be aligned.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_take_burnt(
    world: *mut WePhysics,
    id: u32,
    out: *mut i32,
    capacity: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    if out.is_null() && capacity > 0 {
        return WE_ERR_NULL;
    }
    guard(
        || match world.0.world_mut().take_ship_burnt(id, capacity as usize) {
            Ok(burnt) => {
                for (i, v) in burnt.iter().flatten().enumerate() {
                    unsafe { out.add(i).write_unaligned(*v) };
                }
                burnt.len() as i32
            }
            Err(error) => status(Err(error)),
        },
    )
}

/// Writes what broke of ship `id` and wasn't taken yet to `out`, 4 ints each: a block's place (x, y, z), then −1 if it was
/// crushed, or the side of it that tore off the block beside it (0 to 5 for −x, +x, −y, +y, −z, +z). Returns how many, or
/// `WE_ERR_BAD_INDEX` if there is no such ship. If there are more than `capacity`, it takes none and returns
/// `WE_ERR_INVALID`; the ship's record says how many there are. All stay part of it until it is rebuilt or split without
/// them, and if that is soon, each piece then goes on as the knock left it.
///
/// # Safety
/// `world` must be null or live; `out` must be valid for writing `4 · capacity` ints (or null if `capacity` is 0). It
/// needn't be aligned.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_take_damage(
    world: *mut WePhysics,
    id: u32,
    out: *mut i32,
    capacity: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    if out.is_null() && capacity > 0 {
        return WE_ERR_NULL;
    }
    guard(|| {
        let world = world.0.world_mut();
        if world
            .ship(id)
            .is_some_and(|s| s.damaged > capacity as usize)
        {
            return WE_ERR_INVALID;
        }
        let damage = match world.take_ship_damage(id) {
            Ok(damage) => damage.unwrap_or_default(),
            Err(error) => return status(Err(error)),
        };
        let crushed = damage.crushed.iter().map(|&[x, y, z]| [x, y, z, -1]);
        let torn = damage.torn.iter();
        let torn = torn.map(|&([x, y, z], side)| [x, y, z, i32::from(side)]);
        let all: Vec<[i32; WE_PHYSICS_BROKEN_LEN]> = crushed.chain(torn).collect();
        for (i, v) in all.iter().flatten().enumerate() {
            unsafe { out.add(i).write_unaligned(*v) };
        }
        all.len() as i32
    })
}

/// Whether ships break when they are knocked, strained or pressed by water; they do from the start.
///
/// # Safety
/// `world` must be null or live.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_breaking(world: *mut WePhysics, breaks: u32) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    world.0.world_mut().set_breaking(breaks != 0);
    WE_OK
}

/// The direction that ship `id` holds its nose in while its assist is on and its pilot doesn't turn it, until set again.
/// `kind` is 0 for none, 1 for the way it moves, 2 for back, 3 and 4 for square to its orbit (north if it goes east, or
/// south), 5 and 6 for square to the way it moves, away from what it orbits or towards it, 7 for up, and 8 for the last
/// three of the 6 doubles of `vectors`, along axes that don't turn; the first three are its nose, in its frame. Both are
/// unit vectors.
///
/// # Safety
/// `world` must be null or live; `vectors` must be null or valid for reading 6 doubles.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_ship_heading(
    world: *mut WePhysics,
    id: u32,
    kind: u32,
    vectors: *const f64,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    if vectors.is_null() {
        return WE_ERR_NULL;
    }
    guard(|| {
        let v = unsafe { read(vectors, 6) };
        let heading = match kind {
            0 => return status(world.0.set_heading(id, None)),
            1 => Heading::Prograde,
            2 => Heading::Retrograde,
            3 => Heading::Normal,
            4 => Heading::Antinormal,
            5 => Heading::Outwards,
            6 => Heading::Inwards,
            7 => Heading::Up,
            8 => Heading::Fixed([v[3], v[4], v[5]]),
            _ => return WE_ERR_INVALID,
        };
        status(world.0.set_heading(id, Some(([v[0], v[1], v[2]], heading))))
    })
}

/// Ship `id` comes apart: those of its blocks that `gone` has a 1 for, instead of 0, are ship `new` from now on. All
/// blocks are given as for [`we_physics_add_ship`]. Both go on as they moved, in the same frame, each with its water,
/// parts and tanks. `WE_ERR_EXISTS` if there is a ship `new`.
///
/// # Safety
/// As for [`we_physics_add_ship`]; `gone` must be valid for reading `block_count` bytes.
#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "C" fn we_physics_split_ship(
    world: *mut WePhysics,
    id: u32,
    new: u32,
    blocks: *const i32,
    matter: *const f64,
    gone: *const u8,
    block_count: u32,
    boxes: *const f64,
    box_count: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    if blocks.is_null() || matter.is_null() || gone.is_null() || boxes.is_null() && box_count > 0 {
        return WE_ERR_NULL;
    }
    let (block_count, box_count) = (block_count as usize, box_count as usize);
    if block_count > MAX_SHIP_BLOCKS || box_count > MAX_SHIP_BLOCKS * MAX_BLOCK_BOXES {
        return WE_ERR_INVALID;
    }
    guard(|| {
        let codes = unsafe { read(blocks, 4 * block_count) };
        let matter = unsafe { read(matter, WE_PHYSICS_MATTER_LEN * block_count) };
        let gone = unsafe { read(gone, block_count) };
        let boxes = unsafe { read(boxes, 6 * box_count) };
        let Some(ship) = ship_blocks(&codes, &matter, &boxes) else {
            return WE_ERR_INVALID;
        };
        let (mut stays, mut goes) = (Vec::new(), Vec::new());
        for (block, gone) in ship.into_iter().zip(gone) {
            if gone == 0 { &mut stays } else { &mut goes }.push(block);
        }
        status(world.0.split_ship(id, new, &stays, &goes))
    })
}

/// Knocks ship `id`, wherever it is, with the impulse (`jx`, `jy`, `jz`) in N·s at the point (`x`, `y`, `z`), both in the
/// ship's frame.
///
/// # Safety
/// `world` must be null or live.
#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "C" fn we_physics_push_ship(
    world: *mut WePhysics,
    id: u32,
    jx: f64,
    jy: f64,
    jz: f64,
    x: f64,
    y: f64,
    z: f64,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    guard(|| status(world.0.push_ship(id, [jx, jy, jz], [x, y, z])))
}

/// Puts the water of `count` records (4 doubles each) into the spaces inside ship `id` they lie in, instead of what
/// is in them.
///
/// # Safety
/// `world` must be null or live; `water` must be valid for reading `4 · count` doubles (or null if `count` is 0).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_ship_water(
    world: *mut WePhysics,
    id: u32,
    water: *const f64,
    count: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    if water.is_null() && count > 0 {
        return WE_ERR_NULL;
    }
    if count as usize > MAX_SHIP_BLOCKS {
        return WE_ERR_INVALID;
    }
    guard(|| {
        let water: Vec<_> = unsafe { read(water, 4 * count as usize) }
            .chunks_exact(4)
            .map(|w| ([w[0], w[1], w[2]], w[3]))
            .collect();
        status(world.0.world_mut().set_ship_water(id, &water))
    })
}

/// Writes the water aboard ship `id`, for [`we_physics_set_ship_water`], to `out`: up to `capacity` records of 4
/// doubles. Returns how many there are, or `WE_ERR_BAD_INDEX` if there is no such ship.
///
/// # Safety
/// `world` must be null or live; `out` must be valid for writing `4 · capacity` doubles (or null if `capacity` is 0).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_read_ship_water(
    world: *const WePhysics,
    id: u32,
    out: *mut f64,
    capacity: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_ref() }) else {
        return WE_ERR_NULL;
    };
    if out.is_null() && capacity > 0 {
        return WE_ERR_NULL;
    }
    guard(|| match world.0.world().ship_water(id) {
        Some(water) => {
            let records: Vec<_> = water.iter().map(|(p, w)| [p[0], p[1], p[2], *w]).collect();
            unsafe { write_all(out, capacity, &records) }
        }
        None => WE_ERR_BAD_INDEX,
    })
}

/// Writes the spaces inside ship `id` to `out`: up to `capacity` boxes. They stay the same as long as the ship
/// record's hull number does. Returns how many there are, or `WE_ERR_BAD_INDEX` if there is no such ship.
///
/// # Safety
/// `world` must be null or live; `out` must be valid for writing `6 · capacity` doubles (or null if `capacity` is 0).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_read_ship_spaces(
    world: *const WePhysics,
    id: u32,
    out: *mut f64,
    capacity: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_ref() }) else {
        return WE_ERR_NULL;
    };
    if out.is_null() && capacity > 0 {
        return WE_ERR_NULL;
    }
    guard(|| match world.0.world().ship_spaces(id) {
        Some(spaces) => {
            let records: Vec<_> = spaces
                .iter()
                .map(|s| {
                    let ([a, b, c], [d, e, f]) = (s.min, s.max);
                    [a, b, c, d, e, f]
                })
                .collect();
            unsafe { write_all(out, capacity, &records) }
        }
        None => WE_ERR_BAD_INDEX,
    })
}

/// Writes how high water stands in each of ship `id`'s spaces, above the space's middle along the world's vertical, to
/// `out`: up to `capacity` doubles, −∞ for a dry space and ∞ for a full one. Returns how many spaces there are, or
/// `WE_ERR_BAD_INDEX` if there is no such ship.
///
/// # Safety
/// `world` must be null or live; `out` must be valid for writing `capacity` doubles (or null if `capacity` is 0).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_read_ship_levels(
    world: *const WePhysics,
    id: u32,
    out: *mut f64,
    capacity: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_ref() }) else {
        return WE_ERR_NULL;
    };
    if out.is_null() && capacity > 0 {
        return WE_ERR_NULL;
    }
    guard(|| match world.0.world().ship_levels(id) {
        Some(levels) => {
            let records: Vec<_> = levels.iter().map(|&v| [v]).collect();
            unsafe { write_all(out, capacity, &records) }
        }
        None => WE_ERR_BAD_INDEX,
    })
}

/// Whether ship `id` falls as the planet under it has it: with its gravity, and with what comes of the planet's
/// turning and the bent grid. 0 for no.
///
/// # Safety
/// `world` must be null or live.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_ship_over_planet(
    world: *mut WePhysics,
    id: u32,
    over: i32,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    guard(|| status(world.0.set_over_planet(id, over != 0)))
}

/// Takes ship `id` from the surface into orbit about the planet under it, as it is and as it moves.
///
/// # Safety
/// `world` must be null or live.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_enter_orbit(world: *mut WePhysics, id: u32) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    guard(|| orbit_status(world.0.enter_orbit(id)))
}

/// Takes ship `id` from its orbit to the surface of the body it is at. From then on it falls as over a planet.
///
/// # Safety
/// `world` must be null or live.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_leave_orbit(world: *mut WePhysics, id: u32) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    guard(|| orbit_status(world.0.leave_orbit(id)))
}

/// Puts ship `id`, wherever it is, on the orbit about `body` that `motion` (13 doubles) says.
///
/// # Safety
/// `world` must be null or live; `motion` must be null or valid for reading 13 doubles.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_put_in_orbit(
    world: *mut WePhysics,
    id: u32,
    body: u32,
    motion: *const f64,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    if motion.is_null() {
        return WE_ERR_NULL;
    }
    guard(|| {
        let motion = motion_from(&unsafe { read(motion, WE_PHYSICS_MOTION_LEN) });
        let orbit = Orbit {
            body: BodyId(body),
            place: motion.position,
            velocity: motion.linvel,
        };
        orbit_status(
            world
                .0
                .put_in_orbit(id, &orbit, motion.rotation, motion.angvel),
        )
    })
}

/// Sets both clocks. Ships in orbit stay where they are.
///
/// # Safety
/// `world` must be null or live.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_clock(
    world: *mut WePhysics,
    ships: f64,
    planets: f64,
    pace: f64,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    guard(|| {
        status(world.0.set_clock(Clock {
            ships,
            planets,
            pace,
        }))
    })
}

/// Sets the planets' clock alone, and how fast it runs against the ships'.
///
/// # Safety
/// `world` must be null or live.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_set_planets(
    world: *mut WePhysics,
    planets: f64,
    pace: f64,
) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    guard(|| status(world.0.set_planets(planets, pace)))
}

/// Writes the clock (3 doubles) to `out`.
///
/// # Safety
/// `world` must be null or live; `out` must be null or valid for writing 3 doubles. It needn't be aligned.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_read_clock(world: *const WePhysics, out: *mut f64) -> i32 {
    let Some(world) = (unsafe { world.as_ref() }) else {
        return WE_ERR_NULL;
    };
    if out.is_null() {
        return WE_ERR_NULL;
    }
    let clock = world.0.clock();
    unsafe { write(out, &[clock.ships, clock.planets, clock.pace]) };
    WE_OK
}

/// Advances `steps` steps of 1/60 s (at most `we_physics::MAX_STEPS`). The clocks and the ships in orbit go on `warp`
/// times as fast (1 to `we_sim::MAX_WARP`); above 1, those don't turn.
///
/// # Safety
/// `world` must be null or live.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_advance(world: *mut WePhysics, steps: u32, warp: f64) -> i32 {
    let Some(world) = (unsafe { world.as_mut() }) else {
        return WE_ERR_NULL;
    };
    guard(|| status(world.0.advance(steps, warp)))
}

/// The number of ships, or `WE_ERR_NULL`.
///
/// # Safety
/// `world` must be null or live.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_ship_count(world: *const WePhysics) -> i32 {
    let Some(world) = (unsafe { world.as_ref() }) else {
        return WE_ERR_NULL;
    };
    i32::try_from(world.0.world().ship_count()).unwrap_or(i32::MAX)
}

/// Writes the records (42 doubles each) of up to `capacity` ships, by id, to
/// `out`, and returns the number of ships there are.
///
/// # Safety
/// `world` must be null or live; `out` must be valid for writing
/// `42 · capacity` doubles (or null if `capacity` is 0). It needn't be aligned.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_read_ships(
    world: *const WePhysics,
    out: *mut f64,
    capacity: u32,
) -> i32 {
    let Some(world) = (unsafe { world.as_ref() }) else {
        return WE_ERR_NULL;
    };
    if out.is_null() && capacity > 0 {
        return WE_ERR_NULL;
    }
    guard(|| {
        let ships = world.0.world().ships();
        let records: Vec<_> = ships
            .iter()
            .map(|s| {
                let m = &s.motion;
                let mut record = [0.0; WE_PHYSICS_SHIP_LEN];
                record[0] = f64::from(s.id);
                record[1..4].copy_from_slice(&m.position);
                record[4..8].copy_from_slice(&m.rotation);
                record[8..11].copy_from_slice(&m.linvel);
                record[11..14].copy_from_slice(&m.angvel);
                record[14] = if s.sleeping { 1.0 } else { 0.0 };
                record[21] = -1.0;
                record[23] = f64::INFINITY;
                record[24] = s.weight;
                record[39] = s.strain;
                record[40] = s.jolt;
                record[41] = s.damaged as f64;
                if let Some(o) = world.0.orbiting(s.id) {
                    record[1..4].copy_from_slice(&o.orbit.place);
                    record[4..8].copy_from_slice(&o.rotation);
                    record[8..11].copy_from_slice(&o.orbit.velocity);
                    record[11..14].copy_from_slice(&o.spin);
                    record[14] = 0.0;
                    record[21] = f64::from(o.orbit.body.0);
                    record[22] = f64::from(o.changes);
                    record[23] = o.until_low;
                }
                if let Some(a) = world.0.world().ship_afloat(s.id) {
                    record[15..21].copy_from_slice(&[
                        a.surface,
                        a.displaced,
                        a.capacity,
                        a.aboard,
                        a.pumped,
                        f64::from(a.hull),
                    ]);
                }
                let world = world.0.world();
                if let Some(m) = world.ship_mass(s.id) {
                    record[25] = m.mass;
                    record[32..35].copy_from_slice(&m.center);
                }
                if let Some((air, flow)) = world.ship_air(s.id) {
                    record[26..29].copy_from_slice(&[air.density, air.pressure, air.temperature]);
                    record[29..32].copy_from_slice(&flow);
                }
                if let Some(h) = world.ship_heat(s.id) {
                    record[35..38].copy_from_slice(&[h.hottest, h.strain, h.air]);
                }
                record[38] = world.ship_burnt(s.id) as f64;
                record
            })
            .collect();
        unsafe { write_all(out, capacity, &records) }
    })
}

/// Writes ship `id`'s mass properties (13 doubles) to `out`.
///
/// # Safety
/// `world` must be null or live; `out` must be null or valid for writing 13 doubles. It needn't be aligned.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_physics_ship_mass(
    world: *const WePhysics,
    id: u32,
    out: *mut f64,
) -> i32 {
    let Some(world) = (unsafe { world.as_ref() }) else {
        return WE_ERR_NULL;
    };
    if out.is_null() {
        return WE_ERR_NULL;
    }
    guard(|| {
        let Some(m) = world.0.world().ship_mass(id) else {
            return WE_ERR_BAD_INDEX;
        };
        let mut record = [0.0; WE_PHYSICS_MASS_LEN];
        record[0] = m.mass;
        record[1..4].copy_from_slice(&m.center);
        for (i, row) in m.inertia.iter().enumerate() {
            record[4 + 3 * i..7 + 3 * i].copy_from_slice(row);
        }
        unsafe { write(out, &record) };
        WE_OK
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    struct Handle(*mut WePhysics);
    impl Drop for Handle {
        fn drop(&mut self) {
            unsafe { we_physics_free(self.0) }
        }
    }

    fn world() -> Handle {
        let h = we_physics_new();
        assert!(!h.is_null());
        Handle(h)
    }

    const AT_REST: [f64; 13] = [
        0.0, 5.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
    ];

    const INF: f64 = f64::INFINITY;

    fn add_cube(w: &Handle, id: u32, motion: &[f64; 13]) -> i32 {
        let blocks = [0, 0, 0, WE_PHYSICS_SHAPE_FULL];
        unsafe {
            we_physics_add_ship(
                w.0,
                id,
                motion.as_ptr(),
                blocks.as_ptr(),
                [1000.0, INF, INF].as_ptr(),
                1,
                std::ptr::null(),
                0,
            )
        }
    }

    fn records(w: &Handle) -> Vec<[f64; WE_PHYSICS_SHIP_LEN]> {
        let n = unsafe { we_physics_ship_count(w.0) } as usize;
        let mut out = vec![0.0; n * WE_PHYSICS_SHIP_LEN];
        assert_eq!(
            unsafe { we_physics_read_ships(w.0, out.as_mut_ptr(), n as u32) },
            n as i32
        );
        out.chunks_exact(WE_PHYSICS_SHIP_LEN)
            .map(|r| r.try_into().unwrap())
            .collect()
    }

    #[test]
    fn a_wooden_ship_tells_how_hot_it_is_and_what_burnt() {
        let w = world();
        let mut motion = AT_REST;
        motion[7] = 280.0;
        let blocks = [
            [0, 0, 0, WE_PHYSICS_SHAPE_FULL],
            [1, 0, 0, WE_PHYSICS_SHAPE_FULL],
        ]
        .concat();
        // The one behind is of something better.
        let matter = [1e7, 700.0, INF, 1e7, 620.0, INF];
        let (null, mut out) = (std::ptr::null(), [0i32; 9]);
        unsafe {
            let (blocks, matter) = (blocks.as_ptr(), matter.as_ptr());
            let added = we_physics_add_ship(w.0, 1, motion.as_ptr(), blocks, matter, 2, null, 0);
            assert_eq!(added, WE_OK);
            let world = (*w.0).0.world_mut();
            world.set_ship_gravity(1, 0.0).unwrap();
            let air = we_physics::Air {
                density: 0.012,
                pressure: 900.0,
                temperature: 220.0,
                wind: [0.0; 3],
            };
            world.set_ship_air(1, Some(air)).unwrap();
            assert_eq!(records(&w)[0][35..39], [0.0; 4], "cold");
            for _ in 0..12 {
                world.step(300).unwrap();
            }
            let r = records(&w)[0];
            assert!(r[35] > 620.0 && r[36] > 1.0 && r[37] > 2_500.0, "{r:?}");
            assert_eq!(r[38], 1.0, "{r:?}");
            assert_eq!(we_physics_take_burnt(w.0, 1, out.as_mut_ptr(), 0), 0);
            assert_eq!(we_physics_take_burnt(w.0, 1, out.as_mut_ptr(), 3), 1);
            assert_eq!(out, [1, 0, 0, 0, 0, 0, 0, 0, 0]);
            assert_eq!(records(&w)[0][38], 0.0, "taken");
            let gone = we_physics_take_burnt(w.0, 2, out.as_mut_ptr(), 3);
            assert_eq!(gone, WE_ERR_BAD_INDEX);
        }
    }

    #[test]
    fn a_ship_falls_onto_a_section_and_rests() {
        let w = world();
        let full = [u64::MAX; 64];
        unsafe {
            assert_eq!(
                we_physics_set_section(w.0, 0, -1, 0, full.as_ptr(), std::ptr::null(), 0),
                WE_OK
            );
        }
        let mut motion = AT_REST;
        motion[0] = 4.0;
        motion[2] = 4.0;
        assert_eq!(add_cube(&w, 3, &motion), WE_OK);
        for _ in 0..4 {
            assert_eq!(unsafe { we_physics_advance(w.0, 300, 1.0) }, WE_OK);
        }
        let r = records(&w)[0];
        assert_eq!(r[0], 3.0);
        assert!(r[2].abs() < 1e-3, "{r:?}");
        assert_eq!(r[14], 1.0, "asleep");
    }

    #[test]
    fn boxes_are_handed_out_in_block_order() {
        // Two slabs and a full block between them: the slabs take one box each.
        let w = world();
        let blocks = [0, 0, 0, 1, 1, 0, 0, WE_PHYSICS_SHAPE_FULL, 2, 0, 0, 1];
        let matter = [[1.0, INF, INF], [2.0, INF, INF], [1.0, INF, INF]].concat();
        let boxes = [0.0, 0.0, 0.0, 1.0, 0.5, 1.0, 0.0, 0.0, 0.0, 1.0, 0.5, 1.0];
        let status = unsafe {
            we_physics_add_ship(
                w.0,
                1,
                AT_REST.as_ptr(),
                blocks.as_ptr(),
                matter.as_ptr(),
                3,
                boxes.as_ptr(),
                2,
            )
        };
        assert_eq!(status, WE_OK);
        let mut mass = [0.0; 13];
        assert_eq!(
            unsafe { we_physics_ship_mass(w.0, 1, mass.as_mut_ptr()) },
            WE_OK
        );
        assert!((mass[0] - 4.0).abs() < 1e-12);
        assert!((mass[1] - 1.5).abs() < 1e-12, "{mass:?}");
        assert!(
            (mass[2] - (2.0 * 0.5 + 2.0 * 0.25) / 4.0).abs() < 1e-12,
            "{mass:?}"
        );
        // One box too few or too many is refused.
        for count in [1, 3] {
            let extra = [boxes.as_slice(), &boxes[..6]].concat();
            let status = unsafe {
                we_physics_add_ship(
                    w.0,
                    2,
                    AT_REST.as_ptr(),
                    blocks.as_ptr(),
                    matter.as_ptr(),
                    3,
                    extra.as_ptr(),
                    count,
                )
            };
            assert_eq!(status, WE_ERR_INVALID, "{count} boxes");
        }
    }

    #[test]
    fn controls_and_motion_reach_the_ship() {
        let w = world();
        assert_eq!(add_cube(&w, 1, &AT_REST), WE_OK);
        let force = [0.0, 0.0, 1000.0, 0.5, 0.5, 0.5];
        unsafe {
            assert_eq!(we_physics_set_ship_gravity(w.0, 1, 0.0), WE_OK);
            assert_eq!(
                we_physics_set_ship_controls(w.0, 1, force.as_ptr(), 1, [0.0; 3].as_ptr()),
                WE_OK
            );
            assert_eq!(we_physics_advance(w.0, 60, 1.0), WE_OK);
        }
        let r = records(&w)[0];
        assert!((r[10] - 1.0).abs() < 1e-9, "1 m/s² for 1 s along z: {r:?}");
        let mut moved = AT_REST;
        moved[0] = 99.0;
        unsafe { assert_eq!(we_physics_set_ship_motion(w.0, 1, moved.as_ptr()), WE_OK) };
        assert_eq!(records(&w)[0][1], 99.0);
        unsafe {
            assert_eq!(we_physics_remove_ship(w.0, 1), WE_OK);
            assert_eq!(we_physics_ship_count(w.0), 0);
            assert_eq!(we_physics_clear_section(w.0, 0, 0, 0), WE_OK);
        }
    }

    #[test]
    fn a_rocket_burns_its_tanks_points_and_comes_apart() {
        let w = world();
        // An engine's block, fuel and oxidizer on top of each other, and one more.
        let mut blocks = Vec::new();
        for y in 0..4 {
            blocks.extend([0, y, 0, WE_PHYSICS_SHAPE_FULL]);
        }
        let matter = [[1_000.0, INF, INF]; 4].concat();
        #[rustfmt::skip]
        let parts = [
            0.5, 0.0, 0.5, 0.0, 40_000.0, 0.0, 1.0, 40.0, 0.0, 1.0, 5.0,
            // A gas jet that needs no tanks, a fin, a parachute, and a leg.
            0.5, 3.5, 0.5, 100.0, 1.0, -1.0,
            0.5, 0.5, 1.5, 1.0, 0.0, 0.0, 2.0, 0.1,
            0.5, 4.0, 0.5, 10.0, 1.0e5,
            0.5, 0.0, 0.5, 0.0, -1.0, 0.0, 2.0, 1.0, 1.0e5, 0.0, 0.0, 0.0, 0.0,
        ];
        #[rustfmt::skip]
        let tanks = [
            0.0, 1.0, 0.0, 0.0, 5.0, 400.0, 400.0,
            0.0, 2.0, 0.0, 1.0, 5.0, 1_100.0, 1_000.0,
        ];
        let read = |id: u32| {
            let mut out = [0.0; 2];
            let n = unsafe { we_physics_read_ship_tanks(w.0, id, out.as_mut_ptr(), 2) };
            (n, out)
        };
        unsafe {
            let set = we_physics_add_ship(
                w.0,
                1,
                AT_REST.as_ptr(),
                blocks.as_ptr(),
                matter.as_ptr(),
                4,
                std::ptr::null(),
                0,
            );
            assert_eq!(set, WE_OK);
            assert_eq!(we_physics_set_ship_gravity(w.0, 1, 0.0), WE_OK);
            assert_eq!(we_physics_set_ship_tanks(w.0, 1, tanks.as_ptr(), 2), WE_OK);
            let set = we_physics_set_ship_parts(w.0, 1, parts.as_ptr(), 1, 1, 1, 1, 1);
            assert_eq!(set, WE_OK);
            assert_eq!(records(&w)[0][25], 5_400.0);
            assert_eq!(we_physics_advance(w.0, 60, 1.0), WE_OK);
        }
        let (n, left) = read(1);
        assert_eq!(n, 2);
        assert!((left[0] + left[1] - 1_360.0).abs() < 1e-6, "{left:?}");
        let r = records(&w)[0];
        assert!((r[9] - 7.44).abs() < 0.02, "{r:?}");
        assert!((r[25] - 5_360.0).abs() < 1.0, "{r:?}");
        assert_eq!(r[26..32], [0.0; 6], "no planet, no air");
        // Fuel in the second block, more oxidizer in the third.
        let middle = (4_000.0 * 2.0 + left[0] * 1.5 + left[1] * 2.5) / r[25];
        assert!(
            (r[33] - middle).abs() < 1e-3 && (r[32] - 0.5).abs() < 1e-9,
            "{r:?}"
        );

        // Straight up it goes already; along x it has to turn, for which it has a wheel.
        let command = [0.0; 6];
        let sideways = [0.0, 1.0, 0.0, 1.0, 0.0, 0.0];
        unsafe {
            let off = we_physics_set_ship_parts(w.0, 1, std::ptr::null(), 0, 0, 0, 0, 0);
            assert_eq!(off, WE_OK);
            let steer = we_physics_set_ship_steering(w.0, 1, 1.0e5, command.as_ptr(), 1);
            assert_eq!(steer, WE_OK);
            let head = |kind| we_physics_set_ship_heading(w.0, 1, kind, sideways.as_ptr());
            assert_eq!(head(9), WE_ERR_INVALID);
            assert_eq!(head(8), WE_OK);
            assert_eq!(we_physics_set_ship_over_planet(w.0, 1, 1), WE_OK);
            assert_eq!(we_physics_enter_orbit(w.0, 1), WE_OK);
            assert_eq!(we_physics_advance(w.0, 600, 1.0), WE_OK);
        }
        let r = records(&w)[0];
        // Its y axis points along x: the quaternion (0, 0, −√½, √½), or turned about that.
        let up_x = 2.0 * (r[4] * r[5] - r[6] * r[7]);
        assert!((up_x - 1.0).abs() < 1e-3, "{r:?}");
        // It is in the air of the home planet, which goes east with the ground.
        assert!(r[26] > 3.0 && r[27] > 2.5e5 && r[28] > 280.0, "{r:?}");

        let gone = [1u8, 1, 0, 0];
        let split = |new: u32| unsafe {
            we_physics_split_ship(
                w.0,
                1,
                new,
                blocks.as_ptr(),
                matter.as_ptr(),
                gone.as_ptr(),
                4,
                std::ptr::null(),
                0,
            )
        };
        assert_eq!(split(1), WE_ERR_EXISTS);
        assert_eq!(split(2), WE_OK);
        assert_eq!((read(1).0, read(2).0, read(3).0), (1, 1, WE_ERR_BAD_INDEX));
        let two = records(&w);
        assert_eq!(two.len(), 2);
        let apart: f64 = (1..4).map(|i| (two[0][i] - two[1][i]).powi(2)).sum();
        assert!((1.0..3.0).contains(&apart.sqrt()), "{two:?}");
        let push =
            |id, along| unsafe { we_physics_push_ship(w.0, id, along, 0.0, 0.0, 0.5, 1.0, 0.5) };
        assert_eq!(push(2, 1.0e3), WE_OK);
        assert_eq!(push(9, 1.0e3), WE_ERR_BAD_INDEX);
        assert_eq!(push(2, f64::INFINITY), WE_ERR_INVALID);

        // Nonsense is refused.
        let mut bad = parts;
        bad[10] = -2.0;
        unsafe {
            let set = we_physics_set_ship_parts(w.0, 1, bad.as_ptr(), 1, 0, 0, 0, 0);
            assert_eq!(set, WE_ERR_INVALID);
            let set = we_physics_set_ship_parts(w.0, 1, std::ptr::null(), 1, 0, 0, 0, 0);
            assert_eq!(set, WE_ERR_NULL);
            let mut water = tanks;
            water[3] = 2.0;
            let set = we_physics_set_ship_tanks(w.0, 1, water.as_ptr(), 1);
            assert_eq!(set, WE_ERR_INVALID);
        }
    }

    #[test]
    fn steering_reaches_the_ship() {
        let w = world();
        assert_eq!(add_cube(&w, 1, &AT_REST), WE_OK);
        let command = [0.0, 1.0, 0.0, 0.0, 0.0, 0.0];
        unsafe {
            assert_eq!(we_physics_set_ship_gravity(w.0, 1, 0.0), WE_OK);
            assert_eq!(
                we_physics_set_ship_steering(w.0, 1, 1.0e6, command.as_ptr(), 1),
                WE_OK
            );
            assert_eq!(we_physics_advance(w.0, 120, 1.0), WE_OK);
        }
        let r = records(&w)[0];
        assert!((r[12] - we_physics::TURN_RATE).abs() < 1e-3, "{r:?}");
        unsafe {
            assert_eq!(
                we_physics_set_ship_steering(w.0, 1, -1.0, command.as_ptr(), 1),
                WE_ERR_INVALID
            );
            assert_eq!(
                we_physics_set_ship_steering(w.0, 9, 1.0, command.as_ptr(), 1),
                WE_ERR_BAD_INDEX
            );
            assert_eq!(
                we_physics_set_ship_steering(w.0, 1, 1.0, std::ptr::null(), 1),
                WE_ERR_NULL
            );
        }
    }

    #[test]
    fn a_flooded_tub_reports_its_water() {
        // An open tub, 3 × 2 × 3 with 1 m³ inside, in a sea whose surface is at 8/9.
        let w = world();
        let mut sea = [8u8; 4096];
        unsafe {
            for (x, z) in [(0, 0), (-1, 0), (0, -1), (-1, -1)] {
                let set = |y| we_physics_set_section_water(w.0, x, y, z, sea.as_ptr());
                assert_eq!(set(-1), WE_OK);
            }
            sea[256..].fill(0);
            for (x, z) in [(0, 0), (-1, 0), (0, -1), (-1, -1)] {
                let set = |y| we_physics_set_section_water(w.0, x, y, z, sea.as_ptr());
                assert_eq!(set(0), WE_OK);
            }
            sea[5] = 9;
            let bad = we_physics_set_section_water(w.0, 0, 0, 0, sea.as_ptr());
            assert_eq!(bad, WE_ERR_INVALID);
        }
        let mut blocks = Vec::new();
        for (x, y, z) in (0..18).map(|i| (i % 3, i / 9, i / 3 % 3)) {
            if [x, y, z] != [1, 1, 1] {
                blocks.extend([x, y, z, WE_PHYSICS_SHAPE_FULL]);
            }
        }
        let matter = [[500.0, INF, INF]; 17].concat();
        let mut motion = AT_REST;
        motion[1] = 0.0;
        let null = std::ptr::null();
        unsafe {
            let add = we_physics_add_ship(
                w.0,
                1,
                motion.as_ptr(),
                blocks.as_ptr(),
                matter.as_ptr(),
                17,
                null,
                0,
            );
            assert_eq!(add, WE_OK);
            let water = [1.5, 1.5, 1.5, 0.25];
            assert_eq!(we_physics_set_ship_water(w.0, 1, water.as_ptr(), 1), WE_OK);
            assert_eq!(we_physics_advance(w.0, 1, 1.0), WE_OK);
        }
        let r = records(&w)[0];
        assert_eq!(r[15], 8.0 / 9.0);
        assert!(r[16] > 7.0, "{r:?}");
        assert_eq!(r[17], 18.0);
        assert!((r[18] - 0.25).abs() < 1e-9 && r[19] == 0.0 && r[20] >= 1.0);
        let mut space = [0.0; 6];
        let mut level = [0.0; 2];
        let mut water = [0.0; 4];
        unsafe {
            let spaces = we_physics_read_ship_spaces(w.0, 1, space.as_mut_ptr(), 1);
            assert_eq!((spaces, space), (1, [1.0, 1.0, 1.0, 2.0, 2.0, 2.0]));
            let levels = we_physics_read_ship_levels(w.0, 1, level.as_mut_ptr(), 2);
            assert!(levels == 1 && (level[0] + 0.25).abs() < 1e-3, "{level:?}");
            let count = we_physics_read_ship_water(w.0, 1, water.as_mut_ptr(), 1);
            assert_eq!((count, water[..3].to_vec()), (1, vec![1.5; 3]));
            // A pump in place of the block under the hold empties it, and a tank weighs the tub down.
            let fittings = [1.5, 0.5, 1.5, 1000.0, 1.5, 0.5, 1.5, 6.0];
            let set = we_physics_set_ship_fittings(w.0, 1, fittings.as_ptr(), 0, 0, 1, 1);
            assert_eq!(set, WE_OK);
            assert_eq!(we_physics_advance(w.0, 1, 1.0), WE_OK);
        }
        let pumped = records(&w)[0];
        assert!((pumped[18] - 0.15).abs() < 1e-9 && (pumped[19] - 6.0).abs() < 1e-9);
        // Filled up with a block, there is no space left.
        blocks.extend([1, 1, 1, WE_PHYSICS_SHAPE_FULL]);
        let matter = [[500.0, INF, INF]; 18].concat();
        unsafe {
            let rebuilt =
                we_physics_rebuild_ship(w.0, 1, blocks.as_ptr(), matter.as_ptr(), 18, null, 0);
            assert_eq!(rebuilt, WE_OK);
            let none = std::ptr::null_mut();
            assert_eq!(we_physics_read_ship_spaces(w.0, 1, none, 0), 0);
            assert_eq!(we_physics_read_ship_levels(w.0, 1, none, 0), 0);
            assert_eq!(we_physics_read_ship_water(w.0, 1, none, 0), 0);
            for x in [0, -1] {
                for (y, z) in [(0, 0), (0, -1), (-1, 0), (-1, -1)] {
                    assert_eq!(
                        we_physics_set_section_water(w.0, x, y, z, null.cast()),
                        WE_OK
                    );
                }
            }
            assert_eq!(we_physics_advance(w.0, 1, 1.0), WE_OK);
        }
        let dry = records(&w)[0];
        assert!(dry[20] != r[20]);
        assert_eq!(dry[15..19], [f64::NEG_INFINITY, 0.0, 18.0, 0.0]);
    }

    #[test]
    fn read_ships_reports_all_but_writes_only_capacity() {
        let w = world();
        for id in [4, 2] {
            assert_eq!(add_cube(&w, id, &AT_REST), WE_OK);
        }
        let mut one = [f64::NAN; WE_PHYSICS_SHIP_LEN];
        assert_eq!(
            unsafe { we_physics_read_ships(w.0, one.as_mut_ptr(), 1) },
            2
        );
        assert_eq!(one[0], 2.0, "by id");
        assert_eq!(
            unsafe { we_physics_read_ships(w.0, std::ptr::null_mut(), 0) },
            2
        );
    }

    #[test]
    fn errors_have_their_codes() {
        let w = world();
        assert_eq!(add_cube(&w, 1, &AT_REST), WE_OK);
        assert_eq!(add_cube(&w, 1, &AT_REST), WE_ERR_EXISTS);
        let mut bad = AT_REST;
        bad[6] = 0.0;
        assert_eq!(add_cube(&w, 2, &bad), WE_ERR_INVALID);
        let mut out = [0.0; 13];
        unsafe {
            assert_eq!(we_physics_remove_ship(w.0, 9), WE_ERR_BAD_INDEX);
            assert_eq!(
                we_physics_ship_mass(w.0, 9, out.as_mut_ptr()),
                WE_ERR_BAD_INDEX
            );
            assert_eq!(we_physics_advance(w.0, 601, 1.0), WE_ERR_INVALID);
            assert_eq!(
                we_physics_advance(std::ptr::null_mut(), 1, 1.0),
                WE_ERR_NULL
            );
            assert_eq!(we_physics_ship_count(std::ptr::null()), WE_ERR_NULL);
            assert_eq!(
                we_physics_set_section(w.0, 0, 0, 0, std::ptr::null(), std::ptr::null(), 0),
                WE_ERR_NULL
            );
            assert_eq!(
                we_physics_set_section(w.0, 0, 0, 0, [0u64; 64].as_ptr(), std::ptr::null(), 1),
                WE_ERR_NULL
            );
            let blocks = [0, 0, 0, 17];
            let status = we_physics_add_ship(
                w.0,
                3,
                AT_REST.as_ptr(),
                blocks.as_ptr(),
                [1.0, INF, INF].as_ptr(),
                1,
                std::ptr::null(),
                0,
            );
            assert_eq!(
                status, WE_ERR_INVALID,
                "17 boxes is more than a block may have"
            );
            assert_eq!(
                we_physics_set_ship_controls(w.0, 1, std::ptr::null(), 0, std::ptr::null()),
                WE_ERR_NULL
            );
            assert_eq!(
                we_physics_set_ship_fittings(w.0, 1, std::ptr::null(), 1, 0, 0, 0),
                WE_ERR_NULL
            );
            assert_eq!(
                we_physics_set_ship_fittings(w.0, 9, std::ptr::null(), 0, 0, 0, 0),
                WE_ERR_BAD_INDEX
            );
            assert_eq!(
                we_physics_set_ship_water(w.0, 1, [0.0, 0.0, 0.0, -1.0].as_ptr(), 1),
                WE_ERR_INVALID
            );
            assert_eq!(
                we_physics_read_ship_water(w.0, 9, std::ptr::null_mut(), 0),
                WE_ERR_BAD_INDEX
            );
            assert_eq!(
                we_physics_rebuild_ship(
                    w.0,
                    1,
                    std::ptr::null(),
                    std::ptr::null(),
                    0,
                    std::ptr::null(),
                    0
                ),
                WE_ERR_INVALID
            );
            we_physics_free(std::ptr::null_mut());
        }
    }

    #[test]
    fn a_ship_goes_to_orbit_and_comes_back() {
        let w = world();
        let start = [
            300.0, 1_563.0, -700.0, 0.0, 0.0, 0.0, 1.0, 100.0, 20.0, 50.0, 0.0, 0.1, 0.0,
        ];
        unsafe {
            add_cube(&w, 3, &start);
            assert_eq!(we_physics_set_ship_over_planet(w.0, 3, 1), WE_OK);
            assert_eq!(we_physics_set_clock(w.0, 7.0, 500.0, 1.0), WE_OK);
            assert_eq!(we_physics_leave_orbit(w.0, 3), WE_ERR_FRAME);
            assert_eq!(we_physics_enter_orbit(w.0, 3), WE_OK);
            assert_eq!(we_physics_enter_orbit(w.0, 3), WE_ERR_FRAME);
            let up = records(&w)[0];
            assert_eq!((up[0], up[21], up[23]), (3.0, 0.0, 0.0));
            let radius = up[1..4].iter().map(|v| v * v).sum::<f64>().sqrt();
            assert!((radius - 10_430.4 - 1_500.0).abs() < 2.0, "{radius}");
            assert_eq!(we_physics_leave_orbit(w.0, 3), WE_OK);
            let down = records(&w)[0];
            assert_eq!((down[21], down[23]), (-1.0, f64::INFINITY));
            for i in 0..13 {
                assert!((down[1 + i] - start[i]).abs() < 1e-5, "{down:?}");
            }
            // The orbit it was on, put there by hand, in warp.
            assert_eq!(
                we_physics_put_in_orbit(w.0, 3, 0, up[1..14].as_ptr()),
                WE_OK
            );
            assert_eq!(we_physics_advance(w.0, 3, 2.0), WE_OK);
            let mut clock = [0.0; 3];
            assert_eq!(we_physics_read_clock(w.0, clock.as_mut_ptr()), WE_OK);
            assert!((clock[0] - 7.1).abs() < 1e-12 && (clock[1] - 500.1).abs() < 1e-9);
            // Put in the level, it isn't in orbit any more.
            assert_eq!(we_physics_set_ship_motion(w.0, 3, start.as_ptr()), WE_OK);
            assert_eq!(we_physics_leave_orbit(w.0, 3), WE_ERR_FRAME);
            let put = records(&w)[0];
            assert_eq!((put[21], &put[1..14]), (-1.0, &start[..]));
            assert_eq!(we_physics_set_planets(w.0, 0.0, 0.0), WE_OK);
            assert_eq!(we_physics_set_planets(w.0, f64::NAN, 0.0), WE_ERR_INVALID);
            assert_eq!(
                we_physics_put_in_orbit(w.0, 3, 9, up[1..14].as_ptr()),
                WE_ERR_INVALID
            );
            assert_eq!(we_physics_advance(w.0, 3, 0.0), WE_ERR_INVALID);
            // Between the planets there is none.
            let nowhere = [
                70_000.0, 1_563.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
            ];
            add_cube(&w, 4, &nowhere);
            assert_eq!(we_physics_enter_orbit(w.0, 4), WE_ERR_NO_PLANET);
            assert_eq!(we_physics_enter_orbit(w.0, 5), WE_ERR_BAD_INDEX);
        }
    }
}
