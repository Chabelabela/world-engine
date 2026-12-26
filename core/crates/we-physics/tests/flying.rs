//! What makes ships fly: engines and tanks, air, wings, parachutes, legs, all that steers, and coming apart.

use we_physics::*;

const FULL: [u64; SECTION_WORDS] = [u64::MAX; SECTION_WORDS];
const SEA: Air = Air {
    density: 3.675,
    pressure: SEA_PRESSURE,
    temperature: 288.0,
    wind: [0.0; 3],
};
const G: f64 = 9.81;

fn length(v: [f64; 3]) -> f64 {
    v.iter().map(|x| x * x).sum::<f64>().sqrt()
}

fn run(world: &mut World, mut steps: u32) {
    while steps > 0 {
        let n = steps.min(MAX_STEPS);
        world.step(n).unwrap();
        steps -= n;
    }
}

fn motion(world: &World, id: u32) -> ShipMotion {
    world.ship(id).unwrap().motion
}

/// Turns `v` from the ship's frame into the world's.
fn turned(q: [f64; 4], v: [f64; 3]) -> [f64; 3] {
    let u = [q[0], q[1], q[2]];
    let cross = |a: [f64; 3], b: [f64; 3]| {
        [
            a[1] * b[2] - a[2] * b[1],
            a[2] * b[0] - a[0] * b[2],
            a[0] * b[1] - a[1] * b[0],
        ]
    };
    let t = cross(u, v).map(|c| 2.0 * c);
    let w = cross(u, t);
    [0, 1, 2].map(|i| v[i] + q[3] * t[i] + w[i])
}

/// A box of full blocks from the origin on.
fn boxed(size: [i32; 3], mass: f64) -> Vec<ShipBlock> {
    let mut blocks = Vec::new();
    for x in 0..size[0] {
        for y in 0..size[1] {
            for z in 0..size[2] {
                blocks.push(ShipBlock::full([x, y, z], mass));
            }
        }
    }
    blocks
}

fn quat(axis: [f64; 3], angle: f64) -> [f64; 4] {
    let l = length(axis);
    let s = (angle / 2.0).sin() / l;
    [axis[0] * s, axis[1] * s, axis[2] * s, (angle / 2.0).cos()]
}

/// A world without gravity in which `blocks` move so.
fn space(motion: &ShipMotion, blocks: &[ShipBlock]) -> World {
    let mut world = World::new();
    world.add_ship(1, motion, blocks).unwrap();
    world.set_ship_gravity(1, 0.0).unwrap();
    world
}

fn engine(point: [f64; 3], push: f64, tanks: u32) -> Engine {
    Engine {
        point,
        push: [0.0, push, 0.0],
        dense: 0.8,
        flow: push / 3_000.0,
        swivel: 0.1,
        power: 1.0,
        tanks,
    }
}

fn tank(pos: [i32; 3], holds: Propellant, tanks: u32) -> Tank {
    let capacity = match holds {
        Propellant::Fuel => 423.0,
        Propellant::Oxidizer => 1_141.0,
    };
    Tank {
        pos,
        holds,
        tanks,
        capacity,
        amount: capacity,
    }
}

fn steady(command: [f64; 3]) -> Steering {
    Steering {
        command,
        assist: true,
        ..Steering::NONE
    }
}

/// A rocket of 3 × 12 × 3 blocks, 27 of them tanks, with an engine below.
fn rocket() -> (Vec<ShipBlock>, Vec<Tank>, Parts) {
    let blocks = boxed([3, 12, 3], 150.0);
    let mut tanks = Vec::new();
    for y in 2..8 {
        for x in 0..3 {
            for z in 0..3 {
                let holds = if y < 5 {
                    Propellant::Fuel
                } else {
                    Propellant::Oxidizer
                };
                tanks.push(tank([x, y, z], holds, 3));
            }
        }
    }
    let parts = Parts {
        engines: vec![engine([1.5, 0.0, 1.5], 1.0e6, 3)],
        ..Parts::default()
    };
    (blocks, tanks, parts)
}

#[test]
fn a_rocket_gains_what_its_propellant_is_worth() {
    let (blocks, tanks, mut parts) = rocket();
    // Ships can't get faster than 2 km/s.
    parts.engines[0].push[1] = 0.5e6;
    let mut world = space(&ShipMotion::at([0.0; 3]), &blocks);
    let dry = world.ship_mass(1).unwrap();
    world.set_ship_tanks(1, &tanks).unwrap();
    world.set_ship_parts(1, &parts).unwrap();
    let wet = world.ship_mass(1).unwrap();
    let load = 27.0 * (423.0 + 1_141.0);
    assert!((wet.mass - dry.mass - load).abs() < 1e-6, "{wet:?}");
    assert!(wet.center[1] < dry.center[1], "{wet:?} {dry:?}");
    // It burns for 42,228 kg / 333 kg/s = 127 s.
    run(&mut world, 60 * 60);
    let half = world.ship_tanks(1).unwrap().to_vec();
    let used = 60.0 * 1.0e6 / 3_000.0;
    let left: f64 = half.iter().map(|t| t.amount).sum();
    assert!((load - left - used).abs() < 1.0, "{left}");
    let share = half[0].amount / half[0].capacity;
    for t in &half {
        assert!(
            (t.amount / t.capacity - share).abs() < 1e-3,
            "evenly: {t:?}"
        );
    }
    run(&mut world, 70 * 60);
    let speed = motion(&world, 1).linvel;
    let expected = 1_500.0 * (wet.mass / dry.mass).ln();
    assert!(
        (speed[1] / expected - 1.0).abs() < 2e-3,
        "{speed:?} {expected}"
    );
    let empty = world.ship_mass(1).unwrap();
    assert!((empty.mass / dry.mass - 1.0).abs() < 1e-3, "{empty:?}");
    // What is left over goes on without a push.
    run(&mut world, 60);
    assert_eq!(motion(&world, 1).linvel, speed);
}

#[test]
fn engines_draw_from_their_own_tanks_and_need_both_kinds() {
    let (blocks, mut tanks, mut parts) = rocket();
    for t in &mut tanks {
        if t.holds == Propellant::Oxidizer {
            t.tanks = 4;
        }
    }
    let mut world = space(&ShipMotion::at([0.0; 3]), &blocks);
    world.set_ship_tanks(1, &tanks).unwrap();
    world.set_ship_parts(1, &parts).unwrap();
    run(&mut world, 60);
    assert_eq!(motion(&world, 1).linvel, [0.0; 3], "no oxidizer");
    assert_eq!(world.ship_tanks(1).unwrap(), &tanks[..]);
    // One that needs no tanks at all.
    parts.engines[0].tanks = ENDLESS;
    world.set_ship_parts(1, &parts).unwrap();
    run(&mut world, 60);
    assert!(motion(&world, 1).linvel[1] > 5.0);
    assert_eq!(world.ship_tanks(1).unwrap(), &tanks[..]);
}

#[test]
fn engines_push_less_where_the_air_is_thick() {
    let speed = |pressure: f64| {
        let mut world = space(&ShipMotion::at([0.0; 3]), &boxed([3; 3], 1_000.0));
        let air = Air {
            density: 0.0,
            pressure,
            ..SEA
        };
        world.set_ship_air(1, Some(air)).unwrap();
        let parts = Parts {
            engines: vec![engine([1.5, 0.0, 1.5], 270_000.0, ENDLESS)],
            ..Parts::default()
        };
        world.set_ship_parts(1, &parts).unwrap();
        run(&mut world, 60);
        motion(&world, 1).linvel[1]
    };
    assert!((speed(0.0) - 10.0).abs() < 1e-6);
    assert!((speed(SEA_PRESSURE / 2.0) - 9.0).abs() < 1e-6);
    assert!((speed(SEA_PRESSURE) - 8.0).abs() < 1e-6);
    // An engine made for space does nothing in air that is thick enough.
    assert_eq!(speed(10.0 * SEA_PRESSURE), 0.0);
}

/// The drag coefficient of `blocks` that move so through still air, by their size `front`.
fn drag(blocks: &[ShipBlock], way: [f64; 3], front: f64) -> f64 {
    let v = 50.0;
    let mut world = space(
        &ShipMotion {
            linvel: way.map(|w| w * v),
            ..ShipMotion::at([0.0; 3])
        },
        blocks,
    );
    world.set_ship_air(1, Some(SEA)).unwrap();
    let mass = world.ship_mass(1).unwrap().mass;
    world.step(1).unwrap();
    let lost = v - length(motion(&world, 1).linvel);
    lost * 60.0 * mass / (SEA.density / 2.0 * v * v * front)
}

#[test]
fn a_point_has_less_drag_than_a_wall() {
    let cube = drag(&boxed([4; 3], 1_000.0), [0.0, 1.0, 0.0], 16.0);
    assert!((0.75..1.2).contains(&cube), "a cube has 1.05: {cube}");
    // A tower with a pointed top of steps, three up for each one in.
    let mut tower = boxed([9, 20, 9], 1_000.0);
    let flat = drag(&tower, [0.0, 1.0, 0.0], 81.0);
    for step in 0..5 {
        for y in 0..3 {
            for x in step..9 - step {
                for z in step..9 - step {
                    tower.push(ShipBlock::full([x, 20 + 3 * step + y, z], 1_000.0));
                }
            }
        }
    }
    let nose = drag(&tower, [0.0, 1.0, 0.0], 81.0);
    let tail = drag(&tower, [0.0, -1.0, 0.0], 81.0);
    println!("cube {cube:.2} flat {flat:.2} nose {nose:.2} tail first {tail:.2}");
    assert!(nose < 0.6 * flat && tail > 0.8 * flat);
}

#[test]
fn thick_air_stops_a_light_ship_without_shaking_it() {
    let start = ShipMotion {
        linvel: [340.0, 0.0, 30.0],
        angvel: [1.0, 2.0, 0.5],
        ..ShipMotion::at([0.0; 3])
    };
    let mut world = space(&start, &boxed([5, 2, 9], 20.0));
    world.set_ship_air(1, Some(SEA)).unwrap();
    let mut last = f64::INFINITY;
    for _ in 0..600 {
        world.step(1).unwrap();
        let now = motion(&world, 1);
        let speed = length(now.linvel);
        assert!(speed < last + 1e-9, "{speed} after {last}");
        assert!(length(now.angvel) < 60.0, "{now:?}");
        last = speed;
    }
    assert!(last < 5.0, "{last}");
}

#[test]
fn a_ship_at_rest_sleeps_in_air_and_goes_with_the_wind_in_it() {
    let mut world = World::new();
    for (x, z) in [(-1, -1), (-1, 0), (0, -1), (0, 0)] {
        let under = SectionPos { x, y: -1, z };
        world.set_section(under, &FULL, &[]).unwrap();
    }
    let blocks = boxed([3; 3], 1_000.0);
    world
        .add_ship(1, &ShipMotion::at([0.0, 0.2, 0.0]), &blocks)
        .unwrap();
    world.set_ship_air(1, Some(SEA)).unwrap();
    run(&mut world, 600);
    assert!(world.ship(1).unwrap().sleeping);

    let mut world = space(&ShipMotion::at([0.0; 3]), &blocks);
    let wind = Air {
        wind: [30.0, 0.0, 0.0],
        ..SEA
    };
    world.set_ship_air(1, Some(wind)).unwrap();
    run(&mut world, 60 * 60);
    let speed = motion(&world, 1).linvel[0];
    assert!((15.0..30.0).contains(&speed), "{speed}");
}

fn fins(y: f64, turns: f64) -> Vec<Surface> {
    let fin = |point, normal| Surface {
        point,
        normal,
        area: 4.0,
        turns,
    };
    vec![
        fin([-1.0, y, 1.5], [0.0, 0.0, 1.0]),
        fin([4.0, y, 1.5], [0.0, 0.0, 1.0]),
        fin([1.5, y, -1.0], [1.0, 0.0, 0.0]),
        fin([1.5, y, 4.0], [1.0, 0.0, 0.0]),
    ]
}

/// How far the rocket's nose is off the way it moves, after `seconds` in air, if it starts `off` it.
fn off_course(surfaces: Vec<Surface>, off: f64, seconds: u32) -> f64 {
    let start = ShipMotion {
        rotation: quat([1.0, 0.0, 0.3], off),
        linvel: [0.0, 150.0, 0.0],
        ..ShipMotion::at([0.0; 3])
    };
    let mut world = space(&start, &rocket().0);
    let thin = Air {
        density: 0.5,
        ..SEA
    };
    world.set_ship_air(1, Some(thin)).unwrap();
    let parts = Parts {
        surfaces,
        ..Parts::default()
    };
    world.set_ship_parts(1, &parts).unwrap();
    let mut worst: f64 = 0.0;
    for step in 0..seconds * 60 {
        world.step(1).unwrap();
        if step >= seconds * 30 {
            let now = motion(&world, 1);
            let nose = turned(now.rotation, [0.0, 1.0, 0.0]);
            let along = (0..3).map(|i| nose[i] * now.linvel[i]).sum::<f64>() / length(now.linvel);
            worst = worst.max(along.clamp(-1.0, 1.0).acos());
        }
    }
    worst
}

#[test]
fn fins_at_the_back_keep_a_rocket_straight() {
    let back = off_course(fins(1.0, 0.0), 0.2, 20);
    let front = off_course(fins(11.0, 0.0), 0.05, 20);
    println!("fins at the back: {back:.3} rad off, in front: {front:.3}");
    assert!(back < 0.12, "{back}");
    assert!(front > 1.0, "{front}");
}

#[test]
fn control_surfaces_steer_in_air_alone() {
    let turned_by = |air: Option<Air>| {
        let start = ShipMotion {
            linvel: [0.0, 150.0, 0.0],
            ..ShipMotion::at([0.0; 3])
        };
        let mut world = space(&start, &rocket().0);
        world.set_ship_air(1, air).unwrap();
        let parts = Parts {
            surfaces: fins(1.0, 0.35),
            ..Parts::default()
        };
        world.set_ship_parts(1, &parts).unwrap();
        world
            .set_ship_steering(1, &steady([0.3, 0.0, 0.0]))
            .unwrap();
        run(&mut world, 30);
        motion(&world, 1).angvel
    };
    let spin = turned_by(Some(SEA));
    assert!(spin[0] > 0.05 && spin[1].abs() < 0.01, "{spin:?}");
    assert_eq!(turned_by(None), [0.0; 3]);
}

#[test]
fn a_plane_flies() {
    // 20 m long, 24 m wide, 24 t, 90 kN of push: wings of 72 m² carry it from 40 m/s on.
    let mut blocks = boxed([2, 2, 20], 250.0);
    for x in (-11..0).chain(2..13) {
        for z in 9..11 {
            blocks.push(ShipBlock {
                limit: f64::INFINITY,
                strength: f64::INFINITY,
                pos: [x, 0, z],
                mass: 90.0,
                shape: BlockShape::Boxes(vec![Cuboid::new([0.0, 0.4, 0.0], [1.0, 0.6, 1.0])]),
            });
        }
    }
    let wing = |x: f64, z: f64, area: f64, turns: f64| Surface {
        point: [x, 0.5, z],
        normal: [0.0, 1.0, 0.0],
        area,
        turns,
    };
    let parts = Parts {
        engines: vec![Engine {
            push: [0.0, 0.0, 90_000.0],
            swivel: 0.0,
            dense: 1.0,
            ..engine([1.0, 1.0, 0.0], 90_000.0, ENDLESS)
        }],
        surfaces: vec![
            wing(-5.5, 9.5, 36.0, 0.0),
            wing(7.5, 9.5, 36.0, 0.0),
            // Ailerons, an elevator and a fin that turns.
            wing(-10.0, 9.0, 4.0, 0.35),
            wing(12.0, 9.0, 4.0, 0.35),
            wing(1.0, 0.5, 12.0, 0.35),
            Surface {
                normal: [1.0, 0.0, 0.0],
                ..wing(1.0, 0.5, 8.0, 0.35)
            },
        ],
        ..Parts::default()
    };
    let mut world = World::new();
    let start = ShipMotion {
        linvel: [0.0, 0.0, 70.0],
        ..ShipMotion::at([0.0, 500.0, 0.0])
    };
    world.add_ship(1, &start, &blocks).unwrap();
    world.set_ship_air(1, Some(SEA)).unwrap();
    world.set_ship_parts(1, &parts).unwrap();
    // Nose up for a moment, then hands off.
    world
        .set_ship_steering(1, &steady([-0.2, 0.0, 0.0]))
        .unwrap();
    run(&mut world, 40);
    world.set_ship_steering(1, &steady([0.0; 3])).unwrap();
    run(&mut world, 30 * 60);
    let now = motion(&world, 1);
    let nose = turned(now.rotation, [0.0, 0.0, 1.0]);
    let up = turned(now.rotation, [0.0, 1.0, 0.0]);
    println!("after 30 s: {now:?}, nose {nose:?}");
    assert!(up[1] > 0.95 && now.linvel[2] > 45.0, "{now:?}");
    assert!(now.linvel[1] > -3.0 && now.position[1] > 480.0, "{now:?}");
    // It rolls into a turn.
    world
        .set_ship_steering(1, &steady([0.0, 0.0, 0.3]))
        .unwrap();
    run(&mut world, 90);
    world.set_ship_steering(1, &steady([0.0; 3])).unwrap();
    run(&mut world, 10 * 60);
    let turning = motion(&world, 1);
    println!("turning: {turning:?}");
    assert!(turning.linvel[0].abs() > 10.0, "{turning:?}");
}

#[test]
fn engines_that_swivel_turn_a_rocket_and_hold_it() {
    let (blocks, tanks, parts) = rocket();
    let mut world = space(&ShipMotion::at([0.0; 3]), &blocks);
    world.set_ship_tanks(1, &tanks).unwrap();
    world.set_ship_parts(1, &parts).unwrap();
    world
        .set_ship_steering(1, &steady([0.2, 0.0, 0.0]))
        .unwrap();
    run(&mut world, 120);
    let spin = motion(&world, 1).angvel;
    assert!((spin[0] - 0.2).abs() < 0.01, "{spin:?}");
    assert!(spin[1].abs() < 1e-3 && spin[2].abs() < 1e-3, "{spin:?}");
    world.set_ship_steering(1, &steady([0.0; 3])).unwrap();
    run(&mut world, 300);
    let held = motion(&world, 1);
    run(&mut world, 300);
    let later = motion(&world, 1);
    assert!(length(later.angvel) < 2e-3, "{later:?}");
    let off = [0, 1, 2, 3].map(|i| (held.rotation[i] - later.rotation[i]).abs());
    assert!(off.iter().all(|&o| o < 3e-3), "{held:?} {later:?}");

    // Once it is off, nothing steers.
    let mut off = parts.clone();
    off.engines[0].power = 0.0;
    world.set_ship_parts(1, &off).unwrap();
    run(&mut world, 10);
    let before = motion(&world, 1).angvel;
    world
        .set_ship_steering(1, &steady([1.0, 0.0, 0.0]))
        .unwrap();
    run(&mut world, 60);
    assert!((motion(&world, 1).angvel[0] - before[0]).abs() < 1e-3);
}

fn jets(tanks: u32) -> Parts {
    let jet = |point| Jet {
        point,
        push: 20_000.0,
        flow: 7.0,
        tanks,
    };
    Parts {
        jets: vec![
            jet([-0.5, 1.5, 1.5]),
            jet([3.5, 1.5, 1.5]),
            jet([-0.5, 10.5, 1.5]),
            jet([3.5, 10.5, 1.5]),
        ],
        ..Parts::default()
    }
}

#[test]
fn gas_jets_turn_and_push_a_ship_and_burn_for_it() {
    let (blocks, tanks, _) = rocket();
    let mut world = space(&ShipMotion::at([0.0; 3]), &blocks);
    world.set_ship_tanks(1, &tanks).unwrap();
    world.set_ship_parts(1, &jets(3)).unwrap();
    let mass = world.ship_mass(1).unwrap().mass;
    let push = Steering {
        push: [1.0, 0.0, 0.0],
        ..steady([0.0; 3])
    };
    world.set_ship_steering(1, &push).unwrap();
    run(&mut world, 60);
    let now = motion(&world, 1);
    let expected = 80_000.0 / mass;
    assert!((now.linvel[0] / expected - 1.0).abs() < 0.15, "{now:?}");
    assert!(length(now.angvel) < 0.02, "it doesn't turn: {now:?}");
    let left: f64 = world.ship_tanks(1).unwrap().iter().map(|t| t.amount).sum();
    let used = 27.0 * 1_564.0 - left;
    assert!((20.0..35.0).contains(&used), "{used} kg");

    for axis in 0..3 {
        let mut command = [0.0; 3];
        command[axis] = 0.2;
        let mut world = space(&ShipMotion::at([0.0; 3]), &blocks);
        world.set_ship_tanks(1, &tanks).unwrap();
        world.set_ship_parts(1, &jets(3)).unwrap();
        world.set_ship_steering(1, &steady(command)).unwrap();
        run(&mut world, 300);
        let spin = motion(&world, 1).angvel;
        for (i, (s, c)) in spin.iter().zip(command).enumerate() {
            assert!((s - c).abs() < 0.03, "{axis} {i}: {spin:?}");
        }
        // Without anything to burn they do nothing.
        let mut world = space(&ShipMotion::at([0.0; 3]), &blocks);
        world.set_ship_parts(1, &jets(3)).unwrap();
        world.set_ship_steering(1, &steady(command)).unwrap();
        run(&mut world, 60);
        assert_eq!(motion(&world, 1).angvel, [0.0; 3]);
    }
}

#[test]
fn a_ship_points_where_it_is_told_to() {
    let (blocks, tanks, _) = rocket();
    for way in [[1.0, 0.0, 0.0], [0.0, -1.0, 0.0], [0.6, 0.0, -0.8]] {
        for wheels in [2.0e5, 0.0] {
            let mut world = space(&ShipMotion::at([0.0; 3]), &blocks);
            world.set_ship_tanks(1, &tanks).unwrap();
            if wheels == 0.0 {
                world.set_ship_parts(1, &jets(3)).unwrap();
            }
            let steering = Steering {
                torque: wheels,
                ..steady([0.0; 3])
            };
            world.set_ship_steering(1, &steering).unwrap();
            let aim = Aim {
                nose: [0.0, 1.0, 0.0],
                way,
            };
            world.set_ship_aim(1, Some(aim)).unwrap();
            let mut there = None;
            for second in 0..90 {
                run(&mut world, 60);
                let now = motion(&world, 1);
                let nose = turned(now.rotation, [0.0, 1.0, 0.0]);
                let along = (0..3).map(|i| nose[i] * way[i]).sum::<f64>();
                let near = along > 0.02f64.cos() && length(now.angvel) < 0.02;
                match there {
                    None if near => there = Some(second),
                    Some(at) => assert!(near, "it left again after {at} s: {now:?}"),
                    _ => {}
                }
            }
            println!("{way:?} with wheels of {wheels}: {there:?} s");
            assert!(there.is_some_and(|s| s < 60), "{way:?} {wheels}");
        }
    }
}

#[test]
fn a_ship_at_rest_wakes_for_another_way_and_turns_no_faster_than_a_pilot_would() {
    let (blocks, tanks, _) = rocket();
    let mut world = space(&ShipMotion::at([0.0; 3]), &blocks);
    world.set_ship_tanks(1, &tanks).unwrap();
    let steering = Steering {
        torque: 5.0e7,
        ..steady([0.0; 3])
    };
    world.set_ship_steering(1, &steering).unwrap();
    let aim = |way| {
        Some(Aim {
            nose: [0.0, 1.0, 0.0],
            way,
        })
    };
    let asleep = |world: &World| world.ship(1).unwrap().sleeping;
    for way in [[0.0, 0.0, 1.0], [0.0, 0.0, -1.0], [0.8, 0.0, -0.6]] {
        let mut fastest = 0.0f64;
        for _ in 0..20 * 60 {
            world.set_ship_aim(1, aim(way)).unwrap();
            world.step(1).unwrap();
            fastest = fastest.max(length(motion(&world, 1).angvel));
        }
        let nose = turned(motion(&world, 1).rotation, [0.0, 1.0, 0.0]);
        assert!(
            (0..3).map(|i| nose[i] * way[i]).sum::<f64>() > 0.9999,
            "{nose:?}, not {way:?}"
        );
        assert!((0.3..1.05).contains(&fastest), "{fastest} rad/s");
        assert!(asleep(&world), "and rests there");
    }
    // It isn't woken by the same again, nor if nobody is to turn it.
    world.set_ship_aim(1, aim([0.8, 0.0, -0.6])).unwrap();
    assert!(asleep(&world));
    let off = Steering {
        assist: false,
        ..steering
    };
    world.set_ship_steering(1, &off).unwrap();
    world.set_ship_aim(1, aim([0.0, 0.0, 1.0])).unwrap();
    assert!(asleep(&world));
}

#[test]
fn a_parachute_lets_a_ship_down_gently_and_upright() {
    let mut world = World::new();
    let start = ShipMotion {
        rotation: quat([1.0, 0.0, 0.0], 2.0),
        linvel: [60.0, -90.0, 0.0],
        ..ShipMotion::at([0.0, 900.0, 0.0])
    };
    let blocks = boxed([3; 3], 500.0);
    world.add_ship(1, &start, &blocks).unwrap();
    let chute = Chute {
        point: [1.5, 3.5, 1.5],
        area: 1_000.0,
        most: 300_000.0,
    };
    let parts = Parts {
        chutes: vec![chute],
        ..Parts::default()
    };
    world.set_ship_parts(1, &parts).unwrap();
    run(&mut world, 60);
    assert!((motion(&world, 1).linvel[0] - 60.0).abs() < 1e-6, "no air");
    world.set_ship_air(1, Some(SEA)).unwrap();
    let (mut last, mut worst) = (motion(&world, 1).linvel, 0.0f64);
    for _ in 0..30 * 60 {
        world.step(1).unwrap();
        let now = motion(&world, 1).linvel;
        let pull = length([0, 1, 2].map(|i| (now[i] - last[i]) * 60.0));
        worst = worst.max(pull);
        last = now;
    }
    // At most what its lines hold, and what the air does to the ship itself.
    assert!(worst < 300_000.0 / 13_500.0 + 15.0, "{worst} m/s²");
    let now = motion(&world, 1);
    let slow = (2.0 * 13_500.0 * G / (SEA.density * 1_000.0)).sqrt();
    assert!((now.linvel[1] / -slow - 1.0).abs() < 0.05, "{now:?} {slow}");
    let up = turned(now.rotation, [0.0, 1.0, 0.0]);
    assert!(up[1] > 0.97, "{now:?}");
}

fn ground(world: &mut World) {
    for x in -4..8 {
        for z in -2..2 {
            let under = SectionPos { x, y: -1, z };
            world.set_section(under, &FULL, &[]).unwrap();
        }
    }
}

fn legs(rolls: [f64; 3], brake: f64) -> Parts {
    let leg = |x: f64, z: f64| Leg {
        point: [x, 0.0, z],
        way: [0.0, -1.0, 0.0],
        length: 2.0,
        stroke: 1.0,
        most: 1.5e6,
        rolls,
        brake,
    };
    Parts {
        legs: vec![
            leg(-1.0, -1.0),
            leg(4.0, -1.0),
            leg(-1.0, 4.0),
            leg(4.0, 4.0),
        ],
        ..Parts::default()
    }
}

#[test]
fn a_ship_lands_on_its_legs_and_rests_there() {
    for (speed, tilt) in [(3.0, 0.0), (7.0, 0.1), (0.0, 0.0)] {
        let mut world = World::new();
        ground(&mut world);
        let start = ShipMotion {
            rotation: quat([0.3, 0.0, 1.0], tilt),
            linvel: [0.5, -speed, 0.0],
            ..ShipMotion::at([0.0, 2.6, 0.0])
        };
        world.add_ship(1, &start, &rocket().0).unwrap();
        world.set_ship_parts(1, &legs([0.0; 3], 0.0)).unwrap();
        run(&mut world, 20 * 60);
        let now = world.ship(1).unwrap();
        // Pressed in by about a quarter of the stroke.
        let y = now.motion.position[1];
        assert!((1.65..1.85).contains(&y), "{speed} {now:?}");
        assert!(turned(now.motion.rotation, [0.0, 1.0, 0.0])[1] > 0.9999);
        assert!(now.sleeping, "{speed}: {now:?}");
        // When the ground goes, it falls.
        for x in -1..1 {
            for z in -1..1 {
                world.clear_section(SectionPos { x, y: -1, z });
            }
        }
        run(&mut world, 60);
        assert!(motion(&world, 1).position[1] < y - 2.0);
    }
}

#[test]
fn feet_hold_on_a_slope_of_steps() {
    // Pushed sideways with a third of its weight it stays, with more than all of it it doesn't.
    let after = |share: f64| {
        let mut world = World::new();
        ground(&mut world);
        world
            .add_ship(1, &ShipMotion::at([0.0, 1.8, 0.0]), &rocket().0)
            .unwrap();
        world.set_ship_parts(1, &legs([0.0; 3], 0.0)).unwrap();
        run(&mut world, 120);
        let mass = world.ship_mass(1).unwrap();
        let low = [mass.center[0], 0.0, mass.center[2]];
        let push = ShipForce {
            force: [share * mass.mass * G, 0.0, 0.0],
            point: low,
        };
        world.set_ship_controls(1, &[push], [0.0; 3]).unwrap();
        run(&mut world, 60);
        motion(&world, 1).position[0]
    };
    let (held, slid) = (after(0.33), after(1.2));
    println!("held {held:.3}, slid {slid:.3}");
    assert!(held.abs() < 0.12 && slid > 1.0, "{held} {slid}");
}

#[test]
fn wheels_roll_one_way_and_brake() {
    let roll = |linvel: [f64; 3], brake: f64| {
        let mut world = World::new();
        ground(&mut world);
        let start = ShipMotion {
            linvel,
            ..ShipMotion::at([0.0, 1.75, 0.0])
        };
        world
            .add_ship(1, &start, &boxed([3, 2, 3], 1_000.0))
            .unwrap();
        world
            .set_ship_parts(1, &legs([1.0, 0.0, 0.0], brake))
            .unwrap();
        run(&mut world, 6 * 60);
        motion(&world, 1)
    };
    let free = roll([20.0, 0.0, 0.0], 0.0);
    // Rolling costs 1.5 % of its weight: 0.9 m/s in 6 s.
    assert!((18.5..19.5).contains(&free.linvel[0]), "{free:?}");
    assert!(free.position[2].abs() < 0.05, "{free:?}");
    let braked = roll([20.0, 0.0, 0.0], 1.0);
    assert!(braked.linvel[0].abs() < 0.05, "{braked:?}");
    assert!((20.0..35.0).contains(&braked.position[0]), "{braked:?}");
    let sideways = roll([0.0, 0.0, 3.0], 0.0);
    assert!(sideways.linvel[2].abs() < 0.05, "{sideways:?}");
}

#[test]
fn a_ship_that_comes_apart_goes_on_as_it_did() {
    let (blocks, mut tanks, mut parts) = rocket();
    parts.chutes = vec![Chute {
        point: [1.5, 11.9, 1.5],
        area: 1.0,
        most: 1.0e5,
    }];
    let start = ShipMotion {
        position: [10.0, 20.0, 30.0],
        rotation: quat([1.0, 2.0, 0.5], 0.8),
        linvel: [3.0, -40.0, 7.0],
        angvel: [0.4, 0.1, -0.3],
    };
    let mut world = space(&start, &blocks);
    world.set_ship_tanks(1, &tanks).unwrap();
    world.set_ship_parts(1, &parts).unwrap();
    let whole = world.ship_mass(1).unwrap();
    let before = motion(&world, 1);
    let (kept, gone): (Vec<_>, Vec<_>) = blocks
        .iter()
        .cloned()
        .partition(|b: &ShipBlock| b.pos[1] >= 6);
    assert!(world.split_ship(1, 1, &kept, &gone).is_err());
    assert!(world.split_ship(2, 3, &kept, &gone).is_err());
    assert!(world.split_ship(1, 2, &kept, &[]).is_err());
    world.split_ship(1, 2, &kept, &gone).unwrap();
    let (a, b) = (motion(&world, 1), motion(&world, 2));
    for m in [&a, &b] {
        assert_eq!((m.position, m.rotation), (before.position, before.rotation));
        assert_eq!(m.angvel, before.angvel);
    }
    let (ma, mb) = (world.ship_mass(1).unwrap(), world.ship_mass(2).unwrap());
    assert!((ma.mass + mb.mass - whole.mass).abs() < 1e-6);
    for i in 0..3 {
        let center = (ma.center[i] * ma.mass + mb.center[i] * mb.mass) / whole.mass;
        assert!((center - whole.center[i]).abs() < 1e-9);
        let speed = (a.linvel[i] * ma.mass + b.linvel[i] * mb.mass) / whole.mass;
        assert!((speed - before.linvel[i]).abs() < 1e-9, "{a:?} {b:?}");
    }
    // The tanks went with their blocks, and the engine burns what it still has.
    tanks.retain(|t| t.pos[1] < 6);
    assert_eq!(world.ship_tanks(2).unwrap(), &tanks[..]);
    assert_eq!(world.ship_tanks(1).unwrap().len(), 18);
    run(&mut world, 60);
    assert!(world.ship_tanks(2).unwrap()[0].amount < 423.0);
    assert_eq!(world.ship_tanks(1).unwrap()[0].amount, 1_141.0);
}

#[test]
fn water_and_open_parachutes_stay_where_they_are_in_a_split() {
    // Two rooms on top of each other, both with water, and a chute on each.
    let mut blocks = boxed([5, 9, 5], 500.0);
    blocks.retain(|b| {
        let [x, y, z] = b.pos;
        !((1..4).contains(&x) && (1..4).contains(&z) && y % 4 != 0)
    });
    let mut world = space(&ShipMotion::at([0.0, 300.0, 0.0]), &blocks);
    world.set_ship_gravity(1, G).unwrap();
    world.set_ship_air(1, Some(SEA)).unwrap();
    world
        .set_ship_water(1, &[([2.5, 2.5, 2.5], 6.0), ([2.5, 6.5, 2.5], 9.0)])
        .unwrap();
    let chute = |y: f64| Chute {
        point: [2.5, y, 2.5],
        area: 800.0,
        most: 1.0e6,
    };
    let parts = Parts {
        chutes: vec![chute(3.9), chute(8.9)],
        ..Parts::default()
    };
    world.set_ship_parts(1, &parts).unwrap();
    run(&mut world, 600);
    let speed = motion(&world, 1).linvel[1];
    // The floor between them is the lower one's lid.
    let (kept, gone): (Vec<_>, Vec<_>) = blocks
        .iter()
        .cloned()
        .partition(|b: &ShipBlock| b.pos[1] > 4);
    world.split_ship(1, 2, &kept, &gone).unwrap();
    let aboard = |id: u32| -> f64 {
        let water = world.ship_water(id).unwrap();
        water.iter().map(|(_, amount)| amount).sum()
    };
    assert!((aboard(2) - 6.0).abs() < 0.05, "{}", aboard(2));
    assert!((aboard(1) - 9.0).abs() < 0.8, "{}", aboard(1));
    run(&mut world, 30);
    for id in [1, 2] {
        let now = motion(&world, id).linvel[1];
        assert!((now / speed - 1.0).abs() < 0.5, "{id}: {now} after {speed}");
    }
}

#[test]
fn what_makes_no_sense_is_refused() {
    let mut world = space(&ShipMotion::at([0.0; 3]), &boxed([2; 3], 1.0));
    let bad = |parts: Parts| {
        let mut world = space(&ShipMotion::at([0.0; 3]), &boxed([2; 3], 1.0));
        world.set_ship_parts(1, &parts).is_err()
    };
    let good = engine([0.0; 3], 1.0, 0);
    let engines = |e: Engine| Parts {
        engines: vec![e],
        ..Parts::default()
    };
    assert!(!bad(engines(good)));
    assert!(bad(engines(Engine { power: 1.5, ..good })));
    assert!(bad(engines(Engine { flow: -1.0, ..good })));
    assert!(bad(engines(Engine {
        push: [f64::NAN, 0.0, 0.0],
        ..good
    })));
    let mut long = legs([0.0; 3], 0.0);
    long.legs[0].length = 100.0;
    assert!(bad(long));
    assert!(bad(Parts {
        engines: vec![good; MAX_SHIP_PARTS + 1],
        ..Parts::default()
    }));
    let mut full = tank([0; 3], Propellant::Fuel, 1);
    full.amount = 500.0;
    assert!(world.set_ship_tanks(1, &[full]).is_err());
    let hot = Air {
        density: f64::INFINITY,
        ..SEA
    };
    assert!(world.set_ship_air(1, Some(hot)).is_err());
    let aim = Aim {
        nose: [0.0; 3],
        way: [1.0, 0.0, 0.0],
    };
    assert!(world.set_ship_aim(1, Some(aim)).is_err());
    assert!(world.set_ship_parts(9, &Parts::default()).is_err());
    assert_eq!(world.ship_tanks(9), None);
}
