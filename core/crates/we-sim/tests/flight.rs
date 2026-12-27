//! Ships on their way to orbit, in it and back: what the handoff keeps, and that both frames agree.

use we_orbit::{BodyId, Conic, propagate};
use we_physics::*;
use we_sim::*;

const HOME: BodyId = BodyId(0);
const MOON: BodyId = BodyId(1);
const ID: u32 = 7;

fn cube(n: i32) -> Vec<ShipBlock> {
    let mut blocks = Vec::new();
    for x in 0..n {
        for y in 0..n {
            for z in 0..n {
                blocks.push(ShipBlock::full([x, y, z], 1_000.0));
            }
        }
    }
    blocks
}

fn quat(axis: [f64; 3], angle: f64) -> [f64; 4] {
    let l = axis.iter().map(|v| v * v).sum::<f64>().sqrt();
    let s = (angle / 2.0).sin() / l;
    [axis[0] * s, axis[1] * s, axis[2] * s, (angle / 2.0).cos()]
}

fn off(a: &[f64], b: &[f64]) -> f64 {
    a.iter()
        .zip(b)
        .map(|(a, b)| (a - b).powi(2))
        .sum::<f64>()
        .sqrt()
}

/// The angle between two attitudes.
fn turned(a: [f64; 4], b: [f64; 4]) -> f64 {
    let dot: f64 = a.iter().zip(b).map(|(a, b)| a * b).sum();
    2.0 * dot.abs().min(1.0).acos()
}

/// The planets as they would be without air, which disturbs what is to be exact.
fn airless() -> Reference {
    let mut reference = Reference::new();
    for planet in &mut reference.planets {
        planet.atmosphere = None;
    }
    reference
}

/// A sim with one ship of 3³ blocks over a planet without air.
fn sim(motion: ShipMotion) -> Sim {
    sim_with(airless(), motion)
}

fn sim_with(reference: Reference, motion: ShipMotion) -> Sim {
    let mut sim = Sim::with(reference);
    sim.world_mut().add_ship(ID, &motion, &cube(3)).unwrap();
    sim.set_over_planet(ID, true).unwrap();
    sim
}

fn motion(sim: &Sim) -> ShipMotion {
    sim.world().ship(ID).unwrap().motion
}

/// A ship in a circular orbit `altitude` m over home's equator.
fn in_orbit(altitude: f64) -> (Sim, f64) {
    let mut sim = sim(ShipMotion::at([0.0, 1_000.0, 0.0]));
    let home = sim.reference().system.body(HOME).unwrap().clone();
    let r = home.radius + altitude;
    let orbit = Orbit {
        body: HOME,
        place: [r, 0.0, 0.0],
        velocity: [0.0, 0.0, -(home.mu / r).sqrt()],
    };
    sim.put_in_orbit(ID, &orbit, [0.0, 0.0, 0.0, 1.0], [0.0; 3])
        .unwrap();
    (sim, home.mu)
}

#[test]
fn up_and_down_again_nothing_changes() {
    for (x, z, pace) in [
        (300.0, -700.0, 1.0),
        (300.0, -700.0, 0.0),
        (20_000.0, 5_000.0, 1.0),
        (-3.0, -20_000.0, 1.0),
        (100_500.0, 1_900.0, 1.0),
    ] {
        let before = ShipMotion {
            position: [x, 1_500.0, z],
            rotation: quat([1.0, 2.0, -0.5], 1.2),
            linvel: [140.0, 60.0, -80.0],
            angvel: [0.3, -0.2, 0.1],
        };
        let mut sim = sim(before);
        sim.set_clock(Clock {
            ships: 100.0,
            planets: 5_555.0,
            pace,
        })
        .unwrap();
        sim.enter_orbit(ID).unwrap();
        assert!(sim.is_orbiting(ID));
        assert_eq!(
            sim.orbiting(ID).unwrap().orbit.body,
            if x > 90_000.0 { MOON } else { HOME }
        );
        assert_eq!(sim.enter_orbit(ID), Err(OrbitError::WrongFrame(ID)));
        sim.leave_orbit(ID).unwrap();
        assert_eq!(sim.leave_orbit(ID), Err(OrbitError::WrongFrame(ID)));
        let after = motion(&sim);
        assert!(off(&after.position, &before.position) < 1e-5, "{after:?}");
        assert!(off(&after.linvel, &before.linvel) < 1e-6, "{after:?}");
        assert!(off(&after.angvel, &before.angvel) < 1e-9, "{after:?}");
        assert!(turned(after.rotation, before.rotation) < 1e-7, "{after:?}");
    }
}

#[test]
fn a_ship_in_orbit_can_be_put_on_the_ground() {
    let start = ShipMotion {
        linvel: [40.0, 0.0, 0.0],
        ..ShipMotion::at([2_000.0, 600.0, 1_000.0])
    };
    let mut there = sim(start);
    let (mut back, _) = in_orbit(2_000.0);
    // Even while time is warped, when bodies stand still.
    back.advance(3, 50.0).unwrap();
    back.set_ship_motion(ID, &start).unwrap();
    assert!(!back.is_orbiting(ID));
    back.set_clock(there.clock()).unwrap();
    for _ in 0..40 {
        there.advance(3, 1.0).unwrap();
        back.advance(3, 1.0).unwrap();
    }
    let (a, b) = (motion(&there), motion(&back));
    assert!(a.position[1] < 590.0, "it fell: {a:?}");
    assert!(off(&a.position, &b.position) < 1e-3, "{a:?} {b:?}");
}

#[test]
fn a_ship_flies_the_same_in_both_frames() {
    // At all speeds: thrown up at 1.4 km, or in orbit there.
    for linvel in [[60.0, 50.0, 30.0], [240.0, 20.0, -60.0], [-330.0, 0.0, 0.0]] {
        let start = ShipMotion {
            linvel,
            ..ShipMotion::at([2_000.0, 1_463.0, 1_000.0])
        };
        for reference in [airless(), Reference::new()] {
            let air = reference.planets[0].atmosphere.is_some();
            let mut low = sim_with(reference.clone(), start);
            let mut high = sim_with(reference, start);
            if air {
                // Its drag is the same however the ship is turned: the level's axes turn as it flies, space's don't.
                let chute = Chute {
                    point: [1.5; 3],
                    area: 300.0,
                    most: 1.0e9,
                };
                let parts = Parts {
                    chutes: vec![chute],
                    ..Parts::default()
                };
                for sim in [&mut low, &mut high] {
                    sim.world_mut().set_ship_parts(ID, &parts).unwrap();
                }
            }
            high.enter_orbit(ID).unwrap();
            for _ in 0..200 {
                low.advance(3, 1.0).unwrap();
                high.advance(3, 1.0).unwrap();
            }
            high.leave_orbit(ID).unwrap();
            let (a, b) = (motion(&low), motion(&high));
            let (place, speed) = (off(&a.position, &b.position), off(&a.linvel, &b.linvel));
            // In 10 s. Rapier's steps of 1/60 s alone make 0.6 m of that (half of g·h·t).
            // And the air on the cube itself makes a little difference; the chute takes up to 60 m/s.
            assert!(
                place < if air { 2.5 } else { 0.8 } && speed < if air { 0.3 } else { 0.02 },
                "{linvel:?}: {place} m, {speed} m/s, air: {air}"
            );
        }
    }
}

#[test]
fn air_slows_a_ship_in_orbit_only_below_its_top() {
    let coasting = |altitude: f64| {
        let (still, mu) = in_orbit(altitude);
        let orbit = still.orbiting(ID).unwrap().orbit;
        let mut sim = sim_with(Reference::new(), ShipMotion::at([0.0, 1_000.0, 0.0]));
        sim.put_in_orbit(ID, &orbit, [0.0, 0.0, 0.0, 1.0], [0.0; 3])
            .unwrap();
        for _ in 0..400 {
            sim.advance(3, 1.0).unwrap();
        }
        let now = sim.orbiting(ID).unwrap();
        let orbit = Conic::of(mu, now.orbit.place.into(), now.orbit.velocity.into());
        (
            now,
            orbit.periapsis - sim.reference().planets[0].sphere.radius(),
        )
    };
    let (high, _) = coasting(2_410.0);
    assert_eq!((high.changes, high.until_low), (0, f64::INFINITY));
    let (low, periapsis) = coasting(1_500.0);
    assert!(low.changes > 1_000 && low.until_low == 0.0, "{low:?}");
    assert!(periapsis < 1_450.0, "it comes down: {periapsis}");
}

fn weight(sim: &Sim) -> f64 {
    sim.world().ship(ID).unwrap().weight
}

/// Flies on for a second with engines that push the ship up at `thrust` m/s², and says what it weighed all that time.
fn weights(sim: &mut Sim, thrust: f64) -> (f64, f64) {
    let push = ShipForce {
        force: [0.0, 27_000.0 * thrust, 0.0],
        point: [1.5; 3],
    };
    let forces = if thrust == 0.0 { &[][..] } else { &[push] };
    sim.world_mut()
        .set_ship_controls(ID, forces, [0.0; 3])
        .unwrap();
    let mut seen = (f64::INFINITY, f64::NEG_INFINITY);
    for _ in 0..20 {
        sim.advance(3, 1.0).unwrap();
        let now = weight(sim);
        seen = (seen.0.min(now), seen.1.max(now));
    }
    seen
}

fn all_about(seen: (f64, f64), wanted: f64, by: f64) {
    assert!(
        seen.0 > wanted - by && seen.1 < wanted + by,
        "{seen:?}, wanted {wanted}"
    );
}

#[test]
fn a_ship_weighs_as_much_as_something_holds_up() {
    // Falling, rising, and as fast as in orbit, where its path is a curve in the grid; from the first tick on.
    for linvel in [
        [0.0; 3],
        [30.0, 40.0, -10.0],
        [240.0, 20.0, -60.0],
        [-330.0, 0.0, 0.0],
    ] {
        let mut sim = sim(ShipMotion {
            linvel,
            ..ShipMotion::at([2_000.0, 1_000.0, 1_000.0])
        });
        all_about(weights(&mut sim, 0.0), 0.0, 1e-3);
        // Engines give it back: here the planet pulls at 8.17 m/s².
        all_about(weights(&mut sim, 8.17), 1.0, 0.03);
        all_about(weights(&mut sim, 2.0 * 8.17), 2.0, 0.06);
        all_about(weights(&mut sim, 0.0), 0.0, 1e-3);
    }
}

#[test]
fn a_ship_that_is_carried_or_lies_somewhere_has_its_weight() {
    let mut sim = sim(ShipMotion::at([0.0, 1.0, 0.0]));
    assert_eq!(weight(&sim), 1.0, "a new one, too");
    let all = [u64::MAX; SECTION_WORDS];
    for (x, z) in [(-1, -1), (-1, 0), (0, -1), (0, 0)] {
        let under = SectionPos { x, y: -1, z };
        sim.world_mut().set_section(under, &all, &[]).unwrap();
    }
    sim.advance(3, 1.0).unwrap();
    assert!(weight(&sim) < 1e-3, "it falls: {}", weight(&sim));
    sim.advance(60, 1.0).unwrap();
    all_about(weights(&mut sim, 0.0), 1.0, 1e-3);
    sim.advance(300, 1.0).unwrap();
    assert!(sim.world().ship(ID).unwrap().sleeping);
    all_about(weights(&mut sim, 0.0), 1.0, 1e-3);
    // Held in the air by hand, as by a command or a test, and moved along so.
    for speed in [0.0, 5.0] {
        let held = ShipMotion {
            linvel: [speed, speed, 0.0],
            ..ShipMotion::at([0.0, 500.0, 0.0])
        };
        sim.set_ship_motion(ID, &held).unwrap();
        sim.advance(3, 1.0).unwrap();
        for _ in 0..20 {
            sim.set_ship_motion(ID, &held).unwrap();
            sim.advance(3, 1.0).unwrap();
            // To the east, a little less: the planet turns, too.
            assert!((weight(&sim) - 1.0).abs() < 0.02, "{}", weight(&sim));
        }
    }
    // Without gravity nothing has any weight to speak of, so all is as usual.
    sim.set_over_planet(ID, false).unwrap();
    sim.world_mut().set_ship_gravity(ID, 0.0).unwrap();
    all_about(weights(&mut sim, 3.0), 1.0, 1e-9);
}

#[test]
fn the_switch_from_orbit_and_a_change_of_blocks_weigh_nothing() {
    let (mut sim, _) = in_orbit(1_400.0);
    sim.advance(3, 1.0).unwrap();
    sim.leave_orbit(ID).unwrap();
    all_about(weights(&mut sim, 0.0), 0.0, 1e-3);
    let mut turning = motion(&sim);
    turning.angvel = [0.0, 0.0, 2.0];
    sim.set_ship_motion(ID, &turning).unwrap();
    sim.advance(3, 1.0).unwrap();
    let mut longer = cube(3);
    longer.extend((3..9).map(|x| ShipBlock::full([x, 1, 1], 5_000.0)));
    sim.rebuild_ship(ID, &longer).unwrap();
    all_about(weights(&mut sim, 0.0), 0.0, 1e-3);
}

#[test]
fn a_ship_in_orbit_stays_on_it_for_good() {
    let (mut sim, mu) = in_orbit(2_000.0);
    let start = sim.orbiting(ID).unwrap();
    let period = Conic::of(mu, start.orbit.place.into(), start.orbit.velocity.into()).period();
    for _ in 0..10_000 {
        sim.advance(3, 1.0).unwrap();
    }
    let now = sim.orbiting(ID).unwrap();
    assert_eq!(now.changes, start.changes, "it only coasted");
    let (place, _) = propagate(
        mu,
        start.orbit.place.into(),
        start.orbit.velocity.into(),
        500.0,
    );
    assert!(off(&now.orbit.place, &place.to_array()) < 1e-3);
    // A hundred turns in warp, and to the start of the next one.
    let rest = 101.0 * period - 500.0;
    let ticks = (rest / 5.0) as u32;
    for _ in 0..ticks {
        sim.advance(3, 100.0).unwrap();
    }
    let last = ((rest - f64::from(ticks) * 5.0) / STEP_SECONDS).round();
    sim.advance(last as u32, 1.0).unwrap();
    let now = sim.orbiting(ID).unwrap();
    let since = 500.0 + f64::from(ticks) * 5.0 + last * STEP_SECONDS;
    let (place, _) = propagate(
        mu,
        start.orbit.place.into(),
        start.orbit.velocity.into(),
        since - 101.0 * period,
    );
    let error = off(&now.orbit.place, &place.to_array());
    assert!(error < 1e-3, "{error}");
    assert!(off(&now.orbit.place, &start.orbit.place) < 5.0);
    assert_eq!(now.changes, start.changes);
}

#[test]
fn engines_change_the_orbit_as_they_should() {
    let (mut sim, mu) = in_orbit(2_000.0);
    // 27 t, pushed through its centre of mass along the way it goes (−z) with 10 m/s² for 2 s.
    sim.world_mut()
        .set_ship_controls(
            ID,
            &[ShipForce {
                force: [0.0, 0.0, -270_000.0],
                point: [1.5, 1.5, 1.5],
            }],
            [0.0; 3],
        )
        .unwrap();
    let start = sim.orbiting(ID).unwrap().orbit;
    for _ in 0..40 {
        sim.advance(3, 1.0).unwrap();
    }
    sim.world_mut()
        .set_ship_controls(ID, &[], [0.0; 3])
        .unwrap();
    sim.advance(3, 1.0).unwrap();
    let burnt = sim.orbiting(ID).unwrap();
    let conic = Conic::of(mu, burnt.orbit.place.into(), burnt.orbit.velocity.into());
    let speed = -start.velocity[2] + 20.0;
    let expected = 2.0 / (2.0 / start.place[0] - speed * speed / mu) - start.place[0];
    assert!(
        (conic.apoapsis / expected - 1.0).abs() < 1e-3,
        "{} {expected}",
        conic.apoapsis
    );
    let changes = burnt.changes;
    sim.advance(60, 1.0).unwrap();
    assert_eq!(
        sim.orbiting(ID).unwrap().changes,
        changes,
        "it coasts again"
    );
}

#[test]
fn it_spins_on_after_a_warp_but_not_in_it() {
    let (mut sim, _) = in_orbit(2_000.0);
    let orbit = sim.orbiting(ID).unwrap().orbit;
    sim.put_in_orbit(ID, &orbit, [0.0, 0.0, 0.0, 1.0], [0.0, 0.1, 0.0])
        .unwrap();
    sim.advance(60, 1.0).unwrap();
    let turn = turned(sim.orbiting(ID).unwrap().rotation, [0.0, 0.0, 0.0, 1.0]);
    assert!((turn - 0.1).abs() < 1e-6, "{turn}");
    sim.advance(60, 50.0).unwrap();
    let now = sim.orbiting(ID).unwrap();
    assert!((turned(now.rotation, [0.0, 0.0, 0.0, 1.0]) - turn).abs() < 1e-12);
    assert!(off(&now.spin, &[0.0, 0.1, 0.0]) < 1e-12);
    sim.advance(60, 1.0).unwrap();
    let after = turned(sim.orbiting(ID).unwrap().rotation, [0.0, 0.0, 0.0, 1.0]);
    assert!((after - 0.2).abs() < 1e-6, "{after}");
    assert!((sim.clock().ships - 52.0).abs() < 1e-9 && (sim.clock().planets - 52.0).abs() < 1e-9);
}

#[test]
fn a_change_of_blocks_leaves_the_rest_where_it_was() {
    let (mut sim, _) = in_orbit(2_000.0);
    let orbit = sim.orbiting(ID).unwrap().orbit;
    sim.put_in_orbit(ID, &orbit, quat([0.0, 0.0, 1.0], 0.5), [0.0, 0.0, 0.2])
        .unwrap();
    // Three more layers on top: the centre of mass goes up by 1.5 along the ship.
    let mut blocks = cube(3);
    blocks.extend(cube(3).into_iter().map(|mut b| {
        b.pos[1] += 3;
        b
    }));
    sim.rebuild_ship(ID, &blocks).unwrap();
    let now = sim.orbiting(ID).unwrap().orbit;
    let (sin, cos) = 0.5f64.sin_cos();
    let way = [-1.5 * sin, 1.5 * cos, 0.0];
    let expected: Vec<f64> = (0..3).map(|i| orbit.place[i] + way[i]).collect();
    assert!(off(&now.place, &expected) < 1e-6, "{now:?}");
    let gain = [-0.2 * way[1], 0.2 * way[0], 0.0];
    let expected: Vec<f64> = (0..3).map(|i| orbit.velocity[i] + gain[i]).collect();
    assert!(off(&now.velocity, &expected) < 1e-6, "{now:?}");
}

#[test]
fn to_the_moon_and_round_it_in_warp_as_without() {
    let launch = |warp: f64| {
        let (mut sim, _) = in_orbit(1_500.0);
        // Where the moon is when it gets there, give or take: found by trying.
        let angle: f64 = 0.375 * std::f64::consts::PI - 1.725;
        let r = sim.orbiting(ID).unwrap().orbit.place[0];
        let speed = 392.0;
        let orbit = Orbit {
            body: HOME,
            place: [r * angle.cos(), 0.0, -r * angle.sin()],
            velocity: [-speed * angle.sin(), 0.0, -speed * angle.cos()],
        };
        sim.put_in_orbit(ID, &orbit, [0.0, 0.0, 0.0, 1.0], [0.0; 3])
            .unwrap();
        let mut seen = vec![HOME];
        while sim.clock().ships < 1_499.99 {
            sim.advance(3, warp).unwrap();
            let body = sim.orbiting(ID).unwrap().orbit.body;
            if *seen.last().unwrap() != body {
                seen.push(body);
            }
        }
        (sim.orbiting(ID).unwrap().orbit, seen, sim.clock().ships)
    };
    let (slow, seen, _) = launch(1.0);
    assert_eq!(seen, [HOME, MOON, HOME], "past the moon and back");
    let (fast, seen, _) = launch(100.0);
    assert_eq!(seen, [HOME, MOON, HOME]);
    assert_eq!(slow.body, fast.body);
    assert!(off(&slow.place, &fast.place) < 0.001, "{slow:?} {fast:?}");
}

#[test]
fn ships_on_the_ground_go_on_as_ever_while_others_warp() {
    let mut sim = Sim::new();
    let full = [u64::MAX; SECTION_WORDS];
    let pos = SectionPos { x: 0, y: 3, z: 0 };
    sim.world_mut().set_section(pos, &full, &[]).unwrap();
    let start = ShipMotion::at([6.0, 65.0, 6.0]);
    sim.world_mut().add_ship(1, &start, &cube(3)).unwrap();
    sim.set_over_planet(1, true).unwrap();
    for _ in 0..200 {
        sim.advance(3, 100.0).unwrap();
    }
    let state = sim.world().ship(1).unwrap();
    assert!(
        (state.motion.position[1] - 64.0).abs() < 1e-3 && state.sleeping,
        "{state:?}"
    );
    assert!(sim.leave_orbit(1).is_err() && sim.orbiting(1).is_none());
}

#[test]
fn water_aboard_and_wheels_dont_move_a_ship_in_orbit() {
    let (mut sim, _) = in_orbit(2_000.0);
    sim.rebuild_ship(ID, &{
        let mut hull = cube(5);
        hull.retain(|b| b.pos.iter().any(|&v| v == 0 || v == 4));
        hull
    })
    .unwrap();
    sim.advance(3, 1.0).unwrap();
    sim.world_mut()
        .set_ship_water(ID, &[([2.5, 2.5, 2.5], 10.0)])
        .unwrap();
    let steering = Steering {
        torque: 2.0e6,
        ..Steering::NONE
    };
    sim.world_mut().set_ship_steering(ID, &steering).unwrap();
    let before = sim.orbiting(ID).unwrap();
    sim.advance(600, 1.0).unwrap();
    let after = sim.orbiting(ID).unwrap();
    assert_eq!(after.changes, before.changes, "{after:?}");
    assert!(turned(after.rotation, before.rotation) < 1e-6);
}

#[test]
fn it_says_when_a_ship_comes_down() {
    let (still, mu) = in_orbit(3_000.0);
    let orbit = still.orbiting(ID).unwrap().orbit;
    let one = [0.0, 0.0, 0.0, 1.0];
    let mut sim = sim_with(Reference::new(), ShipMotion::at([0.0, 1_000.0, 0.0]));
    sim.put_in_orbit(ID, &orbit, one, [0.0; 3]).unwrap();
    sim.advance(3, 1.0).unwrap();
    assert_eq!(sim.orbiting(ID).unwrap().until_low, f64::INFINITY);
    // Slower, it comes down on the other side.
    let slow = Orbit {
        velocity: [0.0, 0.0, 0.8 * orbit.velocity[2]],
        ..orbit
    };
    sim.put_in_orbit(ID, &slow, one, [0.0; 3]).unwrap();
    assert_eq!(sim.orbiting(ID).unwrap().until_low, 0.0, "not known yet");
    sim.advance(3, 1.0).unwrap();
    let left = sim.orbiting(ID).unwrap().until_low;
    let (place, _) = propagate(mu, slow.place.into(), slow.velocity.into(), left + 0.05);
    let radius = sim.reference().planets[0].sphere.radius();
    let top = Atmosphere::HOME.top;
    assert!((place.length() - radius - top).abs() < 0.01, "{place}");
    // In warp and later too.
    sim.advance(60, 10.0).unwrap();
    assert!((sim.orbiting(ID).unwrap().until_low - (left - 10.0)).abs() < 1e-6);
    // Straight at the moon, it is the moon it comes down on, though that is another sphere.
    let moon = sim
        .reference()
        .system
        .position_at(MOON, 0.0)
        .unwrap()
        .normalize();
    sim.set_planets(0.0, 0.0).unwrap();
    let away = Orbit {
        place: (moon * 45_000.0).to_array(),
        velocity: (moon * 200.0).to_array(),
        ..orbit
    };
    sim.put_in_orbit(ID, &away, one, [0.0; 3]).unwrap();
    sim.advance(3, 1.0).unwrap();
    let mut now = sim.orbiting(ID).unwrap();
    assert!(now.orbit.body == HOME && now.until_low < 100.0, "{now:?}");
    let left = now.until_low;
    while now.until_low > 0.0 {
        sim.advance(3, 1.0).unwrap();
        now = sim.orbiting(ID).unwrap();
    }
    assert_eq!(now.orbit.body, MOON);
    assert!(
        (sim.clock().ships - 10.1 - left).abs() < 0.1 + 0.05,
        "{left}"
    );
    let height = off(&now.orbit.place, &[0.0; 3]) - sim.reference().planets[1].sphere.radius();
    assert!((height - LOW).abs() < 20.0, "{height}");
}

#[test]
fn setting_the_day_leaves_ships_where_they_are() {
    let (mut sim, _) = in_orbit(3_000.0);
    sim.advance(600, 100.0).unwrap();
    let before = sim.orbiting(ID).unwrap();
    sim.set_planets(5_000.0, 1.0).unwrap();
    let after = sim.orbiting(ID).unwrap();
    assert!(off(&after.orbit.place, &before.orbit.place) < 1e-6);
    assert_eq!(after.changes, before.changes);
    assert!((sim.clock().ships - 1_000.0).abs() < 1e-6);
    // And on the way it would have been without.
    sim.advance(3, 1.0).unwrap();
    assert!(sim.orbiting(ID).unwrap().until_low == f64::INFINITY);
    assert!(sim.set_planets(f64::NAN, 1.0).is_err());
}

#[test]
fn bad_orbits_are_refused() {
    let (mut sim, _) = in_orbit(2_000.0);
    let good = sim.orbiting(ID).unwrap().orbit;
    let one = [0.0, 0.0, 0.0, 1.0];
    for bad in [
        Orbit {
            place: [0.0; 3],
            ..good
        },
        Orbit {
            velocity: [f64::NAN, 0.0, 0.0],
            ..good
        },
        Orbit {
            body: BodyId(9),
            ..good
        },
    ] {
        assert!(sim.put_in_orbit(ID, &bad, one, [0.0; 3]).is_err());
    }
    assert!(sim.put_in_orbit(99, &good, one, [0.0; 3]).is_err());
    assert_eq!(sim.orbiting(ID).unwrap().orbit, good);
    assert!(sim.advance(3, 0.5).is_err() && sim.advance(3, f64::NAN).is_err());
}

/// Turns `v` from the ship's frame into the one it is in.
fn turn(q: [f64; 4], v: [f64; 3]) -> glam::DVec3 {
    glam::DQuat::from_array(q) * glam::DVec3::from(v)
}

#[test]
fn a_ship_that_comes_apart_in_orbit_stays_there_in_two() {
    let (mut sim, _) = in_orbit(3_000.0);
    let orbit = sim.orbiting(ID).unwrap().orbit;
    let mut blocks = cube(3);
    blocks.extend(cube(3).into_iter().map(|mut b| {
        b.pos[1] += 3;
        b
    }));
    sim.rebuild_ship(ID, &blocks).unwrap();
    let spin = [0.1, 0.0, 0.3];
    sim.put_in_orbit(ID, &orbit, quat([1.0, 0.0, 1.0], 0.7), spin)
        .unwrap();
    let whole = sim.orbiting(ID).unwrap();
    let (kept, gone): (Vec<_>, Vec<_>) = blocks.iter().cloned().partition(|b| b.pos[1] >= 3);
    sim.split_ship(ID, 9, &kept, &gone).unwrap();
    for (id, side) in [(ID, 1.5), (9, -1.5)] {
        let part = sim.orbiting(id).unwrap();
        let arm = turn(whole.rotation, [0.0, side, 0.0]);
        let place = glam::DVec3::from(whole.orbit.place) + arm;
        let speed = glam::DVec3::from(whole.orbit.velocity) + glam::DVec3::from(spin).cross(arm);
        assert!(off(&part.orbit.place, &place.to_array()) < 1e-6, "{part:?}");
        assert!(off(&part.orbit.velocity, &speed.to_array()) < 1e-6);
        assert!(turned(part.rotation, whole.rotation) < 1e-6 && part.spin == whole.spin);
    }
    // They drift apart, each on its own.
    for _ in 0..200 {
        sim.advance(3, 1.0).unwrap();
    }
    let (a, b) = (sim.orbiting(ID).unwrap(), sim.orbiting(9).unwrap());
    let apart = off(&a.orbit.place, &b.orbit.place);
    assert!((8.0..11.0).contains(&apart), "{apart}");
    sim.remove_ship(9).unwrap();
    assert!(sim.orbiting(9).is_none());
}

#[test]
fn a_push_moves_and_turns_a_ship_in_both_frames() {
    // At the middle of its side, across, and at the end of its arm, which also turns it.
    for (at, turns) in [([1.5, 1.5, 0.0], false), ([1.5, 3.0, 0.0], true)] {
        let (mut sim, _) = in_orbit(3_000.0);
        sim.rebuild_ship(ID, &cube(3)).unwrap();
        let rotation = quat([1.0, 0.0, 1.0], 0.7);
        let orbit = sim.orbiting(ID).unwrap().orbit;
        sim.put_in_orbit(ID, &orbit, rotation, [0.0; 3]).unwrap();
        let mass = sim.world().ship_mass(ID).unwrap().mass;
        sim.push_ship(ID, [0.0, 0.0, 2.0 * mass], at).unwrap();
        let after = sim.orbiting(ID).unwrap();
        let gained = glam::DVec3::from(after.orbit.velocity) - glam::DVec3::from(orbit.velocity);
        assert!((gained - turn(rotation, [0.0, 0.0, 2.0])).length() < 1e-9);
        assert_eq!(glam::DVec3::from(after.spin).length() > 0.1, turns);

        let mut world = we_physics::World::new();
        world
            .add_ship(1, &ShipMotion::at([0.0, 500.0, 0.0]), &cube(3))
            .unwrap();
        world.push_ship(1, [0.0, 0.0, 2.0 * mass], at).unwrap();
        let motion = world.ship(1).unwrap().motion;
        assert!((motion.linvel[2] - 2.0).abs() < 1e-9);
        assert_eq!(motion.angvel[0].abs() > 0.1, turns);
        assert!(world.push_ship(2, [0.0; 3], at).is_err());
        assert!(world.push_ship(1, [f64::NAN, 0.0, 0.0], at).is_err());
    }
}

#[test]
fn a_ship_holds_every_direction_in_both_frames() {
    let steering = Steering {
        torque: 2.0e6,
        assist: true,
        ..Steering::NONE
    };
    let nose = [0.0, 0.0, 1.0];
    let slanted = [0.6, 0.0, 0.8];
    let all = [
        Heading::Prograde,
        Heading::Retrograde,
        Heading::Normal,
        Heading::Antinormal,
        Heading::Outwards,
        Heading::Inwards,
        Heading::Up,
        Heading::Fixed(slanted),
    ];
    for heading in all {
        // In orbit, and flying over the ground: east and up.
        let (mut high, _) = in_orbit(3_000.0);
        let mut low = sim(ShipMotion {
            linvel: [80.0, 60.0, 0.0],
            ..ShipMotion::at([0.0, 700.0, 0.0])
        });
        for sim in [&mut high, &mut low] {
            sim.world_mut().set_ship_steering(ID, &steering).unwrap();
            sim.set_heading(ID, Some((nose, heading))).unwrap();
            for _ in 0..100 {
                sim.advance(3, 1.0).unwrap();
            }
        }
        let now = high.orbiting(ID).unwrap();
        let (place, velocity) = (
            glam::DVec3::from(now.orbit.place),
            glam::DVec3::from(now.orbit.velocity),
        );
        let ground = motion(&low);
        let home = low.reference().planets[0];
        let p = home.point(ground.position.into()).unwrap();
        let level = home.attitude(p, low.clock()).inverse();
        for (up, along, seen, fixed) in [
            (place, velocity, turn(now.rotation, nose), slanted.into()),
            (
                glam::DVec3::Y,
                ground.linvel.into(),
                turn(ground.rotation, nose),
                level * glam::DVec3::from(slanted),
            ),
        ] {
            let normal = up.cross(along);
            let wanted = match heading {
                Heading::Prograde => along,
                Heading::Retrograde => -along,
                Heading::Normal => normal,
                Heading::Antinormal => -normal,
                Heading::Outwards => along.cross(normal),
                Heading::Inwards => -along.cross(normal),
                Heading::Up => up,
                Heading::Fixed(_) => fixed,
            };
            let off = seen.angle_between(wanted);
            assert!(off < 0.03, "{heading:?}: {off} rad off, {seen} {wanted}");
        }
    }
    // One after the other, each long enough for the ship to come to rest: the next one wakes it.
    let (mut sim, _) = in_orbit(3_000.0);
    sim.world_mut().set_ship_steering(ID, &steering).unwrap();
    for heading in [
        Heading::Normal,
        Heading::Antinormal,
        Heading::Fixed(slanted),
        Heading::Prograde,
        Heading::Normal,
    ] {
        sim.set_heading(ID, Some((nose, heading))).unwrap();
        for _ in 0..300 {
            sim.advance(3, 1.0).unwrap();
        }
        let now = sim.orbiting(ID).unwrap();
        let along = glam::DVec3::from(now.orbit.velocity);
        let normal = glam::DVec3::from(now.orbit.place).cross(along);
        let wanted = match heading {
            Heading::Prograde => along,
            Heading::Normal => normal,
            Heading::Antinormal => -normal,
            _ => slanted.into(),
        };
        let off = turn(now.rotation, nose).angle_between(wanted);
        assert!(off < 0.03, "{heading:?} after another: {off} rad off");
    }
    // North is north: an orbit to the east has its normal at the north pole.
    let (mut sim, _) = in_orbit(3_000.0);
    assert!(sim.set_heading(ID, Some(([0.0; 3], Heading::Up))).is_err());
    assert!(sim.set_heading(8, None).is_err());
    let orbit = sim.orbiting(ID).unwrap().orbit;
    let normal = glam::DVec3::from(orbit.place).cross(orbit.velocity.into());
    assert!(normal.y > 0.0);
    // Let go of, it holds what it has.
    sim.world_mut().set_ship_steering(ID, &steering).unwrap();
    sim.set_heading(ID, Some((nose, Heading::Prograde)))
        .unwrap();
    for _ in 0..100 {
        sim.advance(3, 1.0).unwrap();
    }
    sim.set_heading(ID, None).unwrap();
    sim.advance(30, 1.0).unwrap();
    let before = sim.orbiting(ID).unwrap().rotation;
    for _ in 0..200 {
        sim.advance(3, 1.0).unwrap();
    }
    assert!(turned(before, sim.orbiting(ID).unwrap().rotation) < 0.01);
}

/// Not a check: prints what orbits cost. Run it with `cargo test --release -p we-sim --test flight -- --ignored --nocapture`.
#[test]
#[ignore = "a measurement"]
fn cost() {
    for (kind, push) in [("coasting", 0.0), ("under thrust", 1.0e5)] {
        let mut sim = Sim::new();
        let r = 12_500.0;
        let speed = (sim.reference().planets[0].mu / r).sqrt();
        for id in 0..20 {
            sim.world_mut()
                .add_ship(id, &ShipMotion::at([0.0, 1_000.0, 0.0]), &cube(10))
                .unwrap();
            let orbit = Orbit {
                body: HOME,
                place: [r, 0.0, 0.0],
                velocity: [0.0, 0.0, -speed * (1.0 + 0.3 * f64::from(id) / 20.0)],
            };
            sim.put_in_orbit(id, &orbit, [0.0, 0.0, 0.0, 1.0], [0.0, 0.1, 0.0])
                .unwrap();
            let force = ShipForce {
                force: [push, 0.0, 0.0],
                point: [5.0; 3],
            };
            sim.world_mut()
                .set_ship_controls(id, &vec![force; usize::from(push > 0.0)], [0.0; 3])
                .unwrap();
        }
        let start = std::time::Instant::now();
        for _ in 0..1_000 {
            sim.advance(3, 1.0).unwrap();
        }
        println!(
            "20 ships {kind}: {:.4} ms per tick",
            start.elapsed().as_secs_f64()
        );
    }
    // In thick air at 100 m/s, with everything a rocket has at work: 1,000 blocks each.
    for (kind, speed) in [("in air", 100.0), ("on legs", 0.0)] {
        let mut sim = Sim::new();
        let full = [u64::MAX; SECTION_WORDS];
        let blocks: Vec<_> = (0..1_000)
            .map(|i| ShipBlock::full([i % 5, i / 25, i / 5 % 5], 400.0))
            .collect();
        for id in 0..20 {
            let x = f64::from(id) * 64.0;
            for (sx, sz) in [(-1, -1), (-1, 0), (0, -1), (0, 0)] {
                let pos = SectionPos {
                    x: id as i32 * 4 + sx,
                    y: 3,
                    z: sz,
                };
                sim.world_mut().set_section(pos, &full, &[]).unwrap();
            }
            let start = ShipMotion {
                linvel: [0.0, speed, 5.0],
                ..ShipMotion::at([x, if speed > 0.0 { 100.0 } else { 65.8 }, 0.0])
            };
            sim.world_mut().add_ship(id, &start, &blocks).unwrap();
            sim.set_over_planet(id, true).unwrap();
            let engine = |x: f64, z: f64| Engine {
                point: [x, 0.0, z],
                push: [0.0, 1.0e6, 0.0],
                dense: 0.8,
                flow: 300.0,
                swivel: 0.1,
                power: if speed > 0.0 { 1.0 } else { 0.0 },
                tanks: ENDLESS,
            };
            let parts = Parts {
                engines: (0..5).map(|i| engine(f64::from(i) + 0.5, 2.5)).collect(),
                jets: (0..8)
                    .map(|i| Jet {
                        point: [f64::from(i % 2) * 6.0, 35.0, f64::from(i / 2)],
                        push: 2.0e4,
                        flow: 7.0,
                        tanks: ENDLESS,
                    })
                    .collect(),
                surfaces: (0..16)
                    .map(|i| Surface {
                        point: [f64::from(i % 4) - 6.0, 1.0, 2.5],
                        normal: [0.0, 0.0, 1.0],
                        area: 1.0,
                        turns: 0.3,
                    })
                    .collect(),
                legs: (0..4)
                    .map(|i| Leg {
                        point: [f64::from(i % 2) * 5.0, 0.0, f64::from(i / 2) * 5.0],
                        way: [0.0, -1.0, 0.0],
                        length: 2.0,
                        stroke: 1.0,
                        most: 2.0e6,
                        rolls: [0.0; 3],
                        brake: 0.0,
                    })
                    .collect(),
                ..Parts::default()
            };
            let steering = Steering {
                assist: true,
                torque: 1.0e6,
                ..Steering::NONE
            };
            let world = sim.world_mut();
            world.set_ship_parts(id, &parts).unwrap();
            world.set_ship_steering(id, &steering).unwrap();
        }
        let start = std::time::Instant::now();
        sim.advance(3, 1.0).unwrap();
        let first = start.elapsed().as_secs_f64() * 1_000.0;
        let start = std::time::Instant::now();
        for _ in 0..100 {
            sim.advance(3, 1.0).unwrap();
        }
        println!(
            "20 rockets {kind}: {first:.2} ms in the first tick, then {:.3} ms per tick",
            start.elapsed().as_secs_f64() * 10.0
        );
    }
}

#[test]
fn a_ship_that_drifts_at_sea_does_not_turn_after_that() {
    let blocks: Vec<_> = cube(3)
        .into_iter()
        .map(|b| ShipBlock::full(b.pos, 400.0))
        .collect();
    for heading in [
        Heading::Prograde,
        Heading::Retrograde,
        Heading::Normal,
        Heading::Antinormal,
        Heading::Outwards,
        Heading::Inwards,
    ] {
        let mut sim = Sim::with(airless());
        let falls = ShipMotion {
            linvel: [2.0, -1.0, 0.5],
            ..ShipMotion::at([0.0, 62.0, 0.0])
        };
        sim.world_mut().add_ship(ID, &falls, &blocks).unwrap();
        sim.set_over_planet(ID, true).unwrap();
        for (x, z) in (-2..=2).flat_map(|x| (-2..=2).map(move |z| (x, z))) {
            for y in 1..4 {
                let water = [STILL_WATER; SECTION_BLOCKS];
                let pos = SectionPos { x, y, z };
                let world = sim.world_mut();
                world.set_section_water(pos, Some(&water)).unwrap();
            }
        }
        // Its pilot chose that on the way down, and has other things to think of now.
        let steering = Steering {
            torque: 1.0e6,
            assist: true,
            ..Steering::NONE
        };
        sim.world_mut().set_ship_steering(ID, &steering).unwrap();
        let nose = [0.0, 1.0, 0.0];
        sim.set_heading(ID, Some((nose, heading))).unwrap();
        let mut tumbled = 0.0;
        for _ in 0..20 * 30 {
            let before = motion(&sim).rotation;
            sim.advance(3, 1.0).unwrap();
            tumbled += turned(before, motion(&sim).rotation);
        }
        assert!(
            tumbled < 0.3,
            "{heading:?}: it turned by {tumbled} rad in half a minute"
        );
    }
}
