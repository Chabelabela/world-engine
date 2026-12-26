//! What breaks ships (M5e), and what is left of them.

mod common;

use common::*;
use we_physics::*;

/// Blocks' mass in kg, and their strength in MPa.
const WOOD: (f64, f64) = (600.0, 3.0);
const FRAME: (f64, f64) = (250.0, 8.0);
const WING: (f64, f64) = (200.0, 10.0);
const SHIELD: (f64, f64) = (600.0, 6.0);
const TANK: (f64, f64) = (1150.0, 6.0);
const IRON: (f64, f64) = (7870.0, 40.0);

const FLAT: [f64; 4] = [0.0, 0.0, 0.0, 1.0];

fn of(cells: impl Iterator<Item = [i32; 3]>, what: (f64, f64)) -> Vec<ShipBlock> {
    cells.map(|p| block(p, what.0, what.1)).collect()
}

/// 5 × 5 × 5 m and 48 t, on a heat shield.
fn capsule() -> Blocks {
    let walls = |p: &[i32; 3]| p[0] % 4 == 0 || p[2] % 4 == 0 || p[1] == 4 || p[1] == 1;
    let mut b = of(all([0, 0, 0], [4, 0, 4]), SHIELD);
    b.extend(of(all([0, 1, 0], [4, 4, 4]).filter(walls), FRAME));
    b.push(block([2, 2, 2], 6000.0, 8.0));
    blocks(b)
}

/// 17 m long, with wings of 11 × 3 m.
fn plane() -> Blocks {
    let mut b = of(all([-1, 0, -8], [1, 0, 8]), FRAME);
    b.extend(of(all([-12, 0, -1], [-2, 0, 1]), WING));
    b.extend(of(all([2, 0, -1], [12, 0, 1]), WING));
    b.push(block([0, 1, 0], 6000.0, 8.0));
    blocks(b)
}

/// 7 × 7 m of planks with an engine below.
fn deck() -> Blocks {
    let mut b = of(all([-3, 1, -3], [3, 1, 3]), WOOD);
    b.push(block([0, 0, 0], 3000.0, 20.0));
    blocks(b)
}

/// 30 m high and 3 m thick, with full tanks.
fn rocket() -> Blocks {
    blocks(of(all([0, 0, 0], [2, 29, 2]), TANK))
}

fn boat() -> Blocks {
    let hull = |p: &[i32; 3]| p[1] == 0 || p[0] % 4 == 0 || p[2] % 10 == 0;
    blocks(of(all([0, 0, 0], [4, 2, 10]).filter(hull), WOOD))
}

fn turn(axis: [f64; 3], angle: f64) -> [f64; 4] {
    let s = (angle / 2.0).sin();
    [axis[0] * s, axis[1] * s, axis[2] * s, (angle / 2.0).cos()]
}

/// `ship`, turned so, meets the ground at `speed`, and lies there for a while.
fn fall(ship: Blocks, rotation: [f64; 4], speed: f64) -> Lab {
    let mut lab = Lab::new(3);
    let motion = ShipMotion {
        rotation,
        linvel: [0.0, -speed, 0.0],
        ..ShipMotion::at([0.0, 12.0, 0.0])
    };
    lab.add(1, &motion, ship);
    lab.world.set_ship_gravity(1, 0.1).unwrap();
    lab.tick((14.0 / speed * 20.0) as u32);
    for id in lab.ships.keys().copied().collect::<Vec<_>>() {
        lab.world.set_ship_gravity(id, STANDARD_GRAVITY).unwrap();
    }
    lab.tick(60);
    lab
}

fn sizes(lab: &Lab) -> Vec<usize> {
    let mut sizes: Vec<_> = lab.ships.values().map(Blocks::len).collect();
    sizes.sort_unstable_by(|a, b| b.cmp(a));
    sizes
}

#[test]
fn landings_break_nothing() {
    for (ship, rotation) in [
        (capsule(), FLAT),
        (capsule(), turn([1.0, 0.0, 0.0], 0.35)),
        (plane(), FLAT),
        (plane(), turn([1.0, 0.0, 0.0], 0.5)),
        (deck(), FLAT),
        (rocket(), FLAT),
        (boat(), turn([1.0, 0.0, 0.0], 1.57)),
    ] {
        for speed in [2.0, 3.5, 5.0] {
            let lab = fall(ship.clone(), rotation, speed);
            assert!(lab.damage.is_empty(), "{speed} m/s: {:?}", lab.damage);
            assert_eq!(lab.count(), ship.len());
            let jolt = lab.jolts[&1];
            assert!(jolt > 0.4 * speed && jolt < 1.5 * speed + 1.0, "{jolt}");
        }
    }
}

#[test]
fn the_faster_the_fall_the_less_is_left() {
    for ship in [capsule(), deck(), rocket(), boat()] {
        let mut most = ship.len();
        for speed in [10.0, 30.0, 60.0, 120.0] {
            let left = fall(ship.clone(), FLAT, speed).count();
            assert!(left <= most, "{left} of {most} left at {speed} m/s");
            most = left;
        }
        assert!(most < ship.len() / 4, "{most} of {}", ship.len());
    }
}

#[test]
fn a_heavy_ship_is_crushed_from_below() {
    let lab = fall(rocket(), FLAT, 12.0);
    let first = &lab.damage[0].1;
    assert!((first.speed - 12.0).abs() < 1.0, "{}", first.speed);
    assert!(first.torn.is_empty());
    let mut layers: Vec<i32> = first.crushed.iter().map(|p| p[1]).collect();
    layers.dedup();
    assert!(!layers.is_empty() && layers.len() <= 4, "{layers:?}");
    assert_eq!(first.crushed.len(), 9 * layers.len(), "whole layers");
    // Crushing 9 blocks takes 5.4 MJ, and stopping 310 t from 12 m/s takes 22.
    let left = lab.count() / 9;
    assert!((24..=27).contains(&left), "{left} of 30 layers");
    assert!(lab.jolts[&1] < 12.5, "{:?}", lab.jolts);
}

#[test]
fn both_wings_tear_off_alike() {
    let lab = fall(plane(), FLAT, 17.0);
    assert_eq!(sizes(&lab), [52, 33, 33]);
    assert_eq!(lab.damage.len(), 1);
    assert!(lab.damage[0].1.crushed.is_empty());
    // On its nose, they go on a while.
    let lab = fall(plane(), turn([1.0, 0.0, 0.0], 0.5), 8.0);
    assert_eq!(sizes(&lab).len(), 3, "{:?}", sizes(&lab));
}

#[test]
fn a_tower_breaks_when_it_falls_over() {
    let mut lab = Lab::new(4);
    let motion = ShipMotion {
        rotation: turn([1.0, 0.0, 0.0], 0.15),
        ..ShipMotion::at([0.0, 1.0, 0.0])
    };
    lab.add(1, &motion, rocket());
    lab.tick(40);
    assert!(lab.damage.is_empty(), "not yet");
    lab.tick(260);
    assert!(lab.ships.len() > 1, "{:?}", sizes(&lab));
}

#[test]
fn what_is_not_knocked_goes_on() {
    // A heavy ball on a thin stick: the stick stops, the ball doesn't.
    let mut b = of(all([0, 0, 0], [0, 5, 0]), WOOD);
    b.extend(of(all([-1, 6, -1], [1, 8, 1]), IRON));
    let mut lab = Lab::new(2);
    let motion = ShipMotion {
        linvel: [30.0, 0.0, 0.0],
        ..ShipMotion::at([-14.0, 0.5, 0.0])
    };
    lab.add(1, &motion, blocks(b));
    lab.world.set_ship_gravity(1, 0.0).unwrap();
    // A post.
    let post = blocks(all([0, 0, 0], [3, 3, 3]).map(|p| ShipBlock::full(p, 1e5)));
    lab.add(2, &ShipMotion::at([0.0, 0.0, -2.0]), post);
    lab.tick(30);
    let (id, ball) = lab
        .ships
        .iter()
        .find(|(_, s)| s.contains_key(&[0, 8, 0]))
        .unwrap();
    assert!(ball.len() <= 28, "{}", ball.len());
    let speed = lab.world.ship(*id).unwrap().motion.linvel[0];
    assert!(speed > 24.0, "the ball goes on at {speed} m/s");
}

#[test]
fn a_ship_that_falls_on_another_breaks_both() {
    let mut lab = Lab::new(2);
    lab.add(1, &ShipMotion::at([0.0, 0.0, 0.0]), boat());
    lab.tick(40);
    let motion = ShipMotion {
        linvel: [0.0, -30.0, 0.0],
        ..ShipMotion::at([1.0, 8.0, 3.0])
    };
    lab.add(2, &motion, capsule());
    lab.tick(60);
    let hit: Vec<u32> = lab.damage.iter().map(|d| d.0).collect();
    assert!(hit.contains(&1) && hit.contains(&2), "{hit:?}");
}

#[test]
fn pieces_that_fall_together_break_as_the_lower_one_stops() {
    let lab = fall(rocket(), FLAT, 70.0);
    assert!(lab.count() < 40, "{:?}", sizes(&lab));
    for jolt in lab.jolts.values() {
        assert!(*jolt < 75.0, "{:?}", lab.jolts);
    }
}

#[test]
fn a_strong_engine_tears_off_what_is_too_heavy_for_its_mast() {
    let mast = |payload: f64| {
        // An engine room of iron, so that the push gets to the mast's foot.
        let mut b = of(all([0, 0, 0], [4, 0, 0]), (500.0, 40.0));
        b.extend(of(all([0, 1, 0], [0, 6, 0]), WOOD));
        b.push(block([0, 7, 0], payload, 8.0));
        // The load hangs beside the mast's top.
        b.extend(of(all([1, 7, 0], [4, 7, 0]), (payload, 8.0)));
        let mut lab = Lab::new(1);
        lab.add(1, &ShipMotion::at([0.0, 40.0, 0.0]), blocks(b));
        let mass = lab.world.ship_mass(1).unwrap();
        let push = 30.0 * mass.mass;
        let force = ShipForce {
            force: [0.0, push, 0.0],
            point: [mass.center[0], 0.0, 0.5],
        };
        lab.world.set_ship_controls(1, &[force], [0.0; 3]).unwrap();
        lab.tick(20);
        lab
    };
    let light = mast(100.0);
    assert!(light.damage.is_empty(), "{:?}", light.damage);
    assert!(light.strain > 0.01, "{}", light.strain);
    let heavy = mast(20_000.0);
    assert!(!heavy.damage.is_empty(), "{}", heavy.strain);
    assert_eq!(heavy.damage[0].1.speed, 0.0, "nothing hit it");
}

#[test]
fn a_pull_up_that_is_too_hard_tears_wings_off() {
    let fly = |speed: f64| {
        let mut lab = Lab::new(1);
        let motion = ShipMotion {
            linvel: [0.0, -speed * 0.35, -speed],
            ..ShipMotion::at([0.0, 200.0, 0.0])
        };
        lab.add(1, &motion, plane());
        let surfaces = [-7.5, 7.5]
            .map(|x| Surface {
                point: [x, 0.5, 0.5],
                normal: [0.0, 1.0, 0.0],
                area: 33.0,
                turns: 0.0,
            })
            .to_vec();
        let parts = Parts {
            surfaces,
            ..Parts::default()
        };
        lab.world.set_ship_parts(1, &parts).unwrap();
        let air = Air {
            density: 3.675,
            pressure: SEA_PRESSURE,
            temperature: 288.0,
            wind: [0.0; 3],
        };
        lab.world.set_ship_air(1, Some(air)).unwrap();
        lab.world.step(1).unwrap();
        lab.tick(9);
        lab
    };
    let slow = fly(30.0);
    assert!(
        slow.damage.is_empty() && slow.strain > 0.02,
        "{}",
        slow.strain
    );
    let fast = fly(200.0);
    assert!(fast.ships.len() >= 3, "{:?}, {}", sizes(&fast), fast.strain);
}

#[test]
fn nothing_breaks_what_may_not_break() {
    let mut lab = Lab::new(2);
    lab.world.set_breaking(false);
    let motion = ShipMotion {
        linvel: [0.0, -80.0, 0.0],
        ..ShipMotion::at([0.0, 12.0, 0.0])
    };
    lab.add(1, &motion, rocket());
    let full = blocks(all([0, 0, 0], [2, 2, 2]).map(|p| ShipBlock::full(p, 500.0)));
    lab.tick(30);
    assert!(lab.damage.is_empty());
    lab.world.set_breaking(true);
    let motion = ShipMotion::at([20.0, 12.0, 0.0]);
    let linvel = [0.0, -80.0, 0.0];
    lab.add(2, &ShipMotion { linvel, ..motion }, full);
    lab.tick(30);
    assert!(lab.damage.is_empty());
    assert!(lab.jolts[&2] > 70.0, "but it is felt: {:?}", lab.jolts);
}

#[test]
fn damage_nobody_takes_is_forgotten() {
    let mut world = World::new();
    world
        .set_section(
            SectionPos { x: 0, y: -1, z: 0 },
            &[u64::MAX; SECTION_WORDS],
            &[],
        )
        .unwrap();
    let list: Vec<_> = capsule().into_values().collect();
    let motion = ShipMotion {
        linvel: [0.0, -30.0, 0.0],
        ..ShipMotion::at([4.0, 3.0, 4.0])
    };
    world.add_ship(1, &motion, &list).unwrap();
    world.step(12).unwrap();
    assert!(world.ship(1).unwrap().damaged > 0);
    world.step(90).unwrap();
    assert_eq!(world.ship(1).unwrap().damaged, 0);
    assert_eq!(world.take_ship_damage(1), Ok(None));
    assert!(world.take_ship_damage(2).is_err());
}

/// How deep a box of `what`, 6 m wide, sinks before its walls give in.
fn crush_depth(what: (f64, f64)) -> f64 {
    let mut lab = Lab::new(0);
    for x in -1..2 {
        for z in -1..2 {
            for y in -40..0 {
                let water = [STILL_WATER; SECTION_BLOCKS];
                lab.world
                    .set_section_water(SectionPos { x, y, z }, Some(&water))
                    .unwrap();
            }
        }
    }
    let shell = |p: &[i32; 3]| p.iter().any(|c| c % 5 == 0);
    let mut b = of(all([0, 0, 0], [5, 5, 5]).filter(shell), what);
    b[21].mass += 400_000.0;
    lab.add(1, &ShipMotion::at([0.0, -8.0, 0.0]), blocks(b));
    for _ in 0..8_000 {
        lab.tick(1);
        let at = lab.world.ship(1).unwrap().motion;
        if !lab.damage.is_empty() || at.position[1] < -600.0 {
            return -at.position[1];
        }
    }
    panic!("it doesn't sink");
}

#[test]
fn water_breaks_in_at_some_depth() {
    let (wood, frame) = (crush_depth(WOOD), crush_depth(FRAME));
    let iron = crush_depth(IRON);
    println!("wood {wood:.0} m, airframe {frame:.0} m, iron {iron:.0} m");
    assert!(wood > 8.0 && wood < 30.0, "{wood}");
    assert!(frame > 1.8 * wood, "{frame}");
    assert!(iron > 180.0, "{iron}");
}
