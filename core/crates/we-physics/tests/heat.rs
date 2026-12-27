//! What coming home does to a ship's skin.

use we_physics::{
    Air, SECTION_BLOCKS, STILL_WATER, SectionPos, ShipBlock, ShipMotion, SkinHeat, World, stopped,
};

/// Air as there is some 1.7 km up, thin enough not to slow a heavy ship in the time these tests take.
const THIN: Air = Air {
    density: 0.012,
    pressure: 900.0,
    temperature: 220.0,
    wind: [0.0; 3],
};

const WOOD: f64 = 620.0;
const IRON: f64 = 1_500.0;
const SHIELD: f64 = 3_000.0;

/// A tower of 5 × 5 blocks, 6 high, the lowest layer of which stands `below` kelvin and the others `above`.
fn tower(below: f64, above: f64) -> Vec<ShipBlock> {
    let mut blocks = Vec::new();
    for x in 0..5 {
        for y in 0..6 {
            for z in 0..5 {
                blocks.push(ShipBlock {
                    limit: if y == 0 { below } else { above },
                    ..ShipBlock::full([x, y, z], 1e6)
                });
            }
        }
    }
    blocks
}

fn falling(blocks: &[ShipBlock], speed: f64, air: Air) -> World {
    let mut world = World::new();
    let mut motion = ShipMotion::at([0.0, 5_000.0, 0.0]);
    motion.linvel = [0.0, -speed, 0.0];
    world.add_ship(1, &motion, blocks).unwrap();
    world.set_ship_gravity(1, 0.0).unwrap();
    world.set_ship_air(1, Some(air)).unwrap();
    world
}

fn wait(world: &mut World, seconds: u32) {
    for _ in 0..seconds {
        world.step(60).unwrap();
    }
}

fn heat(world: &World) -> SkinHeat {
    world.ship_heat(1).expect("it is hot")
}

#[test]
fn skin_warms_until_it_glows_off_what_it_gets() {
    let mut world = falling(&tower(SHIELD, SHIELD), 280.0, THIN);
    wait(&mut world, 10);
    let soon = heat(&world).hottest;
    wait(&mut world, 600);
    let late = heat(&world);
    wait(&mut world, 10);
    assert!((340.0..400.0).contains(&soon), "it takes time: {soon} K");
    assert!((heat(&world).hottest - late.hottest).abs() < 2.0, "settled");
    assert!((late.air - stopped(&THIN, 280.0)).abs() < 5.0);
    // What it gets from the air it glows off again.
    let gets = 0.002 * THIN.density * 8.5 * 280.0 * 1005.0 * (late.air - late.hottest);
    let glows = 0.8 * 5.670_374e-8 * (late.hottest.powi(4) - 220f64.powi(4));
    assert!((gets / glows - 1.0).abs() < 0.1, "{gets} W/m² and {glows}");
    assert!((1_100.0..1_500.0).contains(&late.hottest), "{late:?}");
    assert!((late.strain - late.hottest / SHIELD).abs() < 1e-9);
}

#[test]
fn slow_ships_stay_cold_and_cost_nothing() {
    let sea = Air {
        density: 3.7,
        pressure: 304_000.0,
        temperature: 288.0,
        wind: [0.0; 3],
    };
    let mut world = falling(&tower(WOOD, WOOD), 35.0, sea);
    world.step(600).unwrap();
    assert_eq!(world.ship_heat(1), None);
    // A plane gets warm at most.
    let mut world = falling(&tower(WOOD, WOOD), 90.0, sea);
    world.step(600).unwrap();
    let warm = heat(&world);
    assert!(warm.hottest < 590.0 && warm.strain < 1.0, "{warm:?}");
    assert!(world.take_ship_burnt(1, 1_000).unwrap().is_empty());
}

#[test]
fn wood_burns_away_where_it_meets_the_air() {
    let mut world = falling(&tower(WOOD, WOOD), 280.0, THIN);
    let mut burnt = Vec::new();
    let mut first = None;
    for t in 0..150 {
        wait(&mut world, 1);
        burnt.extend(world.take_ship_burnt(1, 1_000).unwrap());
        if first.is_none() && !burnt.is_empty() {
            first = Some((t, burnt.len()));
        }
    }
    let (when, some) = first.expect("something burnt");
    assert!((30..70).contains(&when), "after {when} s");
    assert!(some < 25, "not all at once: {some}");
    let below = burnt.iter().filter(|b| b[1] == 0).count();
    assert_eq!(below, 25, "all that met the air: {burnt:?}");
    let mut once = burnt.clone();
    once.sort_unstable();
    once.dedup();
    assert_eq!(once.len(), burnt.len(), "each is told once");
    assert!(
        burnt.iter().all(|b| b[1] < 5),
        "nothing burns behind: {burnt:?}"
    );
}

#[test]
fn a_shield_keeps_what_is_behind_it() {
    let mut world = falling(&tower(SHIELD, WOOD), 250.0, THIN);
    wait(&mut world, 200);
    let hot = heat(&world);
    assert!(hot.hottest > 900.0, "{hot:?}");
    let burnt = world.take_ship_burnt(1, 1_000).unwrap();
    assert!(burnt.is_empty(), "{burnt:?}");
    // Falling sideways, it doesn't.
    let mut world = falling(&tower(SHIELD, WOOD), 0.0, THIN);
    let mut motion = ShipMotion::at([0.0, 5_000.0, 0.0]);
    motion.linvel = [250.0, 0.0, 0.0];
    world.set_ship_motion(1, &motion).unwrap();
    wait(&mut world, 200);
    let burnt = world.take_ship_burnt(1, 1_000).unwrap();
    assert_eq!(burnt.iter().filter(|b| b[0] == 4).count(), 25, "{burnt:?}");
}

#[test]
fn it_cools_in_space_in_air_and_at_once_in_water() {
    let hot = || {
        let mut world = falling(&tower(IRON, IRON), 280.0, THIN);
        wait(&mut world, 200);
        world
    };
    let mut world = hot();
    let start = heat(&world).hottest;
    world.set_ship_air(1, None).unwrap();
    wait(&mut world, 20);
    let dark = heat(&world).hottest;
    assert!(
        dark < start - 60.0 && dark > 600.0,
        "{start} K, then {dark}"
    );
    wait(&mut world, 3_000);
    assert_eq!(world.ship_heat(1), None, "cold in the end");
    // In the sea it hisses and is cold.
    let mut world = hot();
    for (x, z) in (-1..=1).flat_map(|x| (-1..=1).map(move |z| (x, z))) {
        for y in 0..4 {
            let water = [STILL_WATER; SECTION_BLOCKS];
            let pos = SectionPos { x, y, z };
            world.set_section_water(pos, Some(&water)).unwrap();
        }
    }
    let there = ShipMotion::at([0.0, 30.0, 0.0]);
    world.set_ship_motion(1, &there).unwrap();
    wait(&mut world, 30);
    assert_eq!(world.ship_heat(1), None, "quenched");
}

#[test]
fn a_ship_that_changes_or_comes_apart_stays_as_hot() {
    let blocks = tower(IRON, IRON);
    let mut world = falling(&blocks, 280.0, THIN);
    wait(&mut world, 200);
    let before = heat(&world);
    let (low, high): (Vec<_>, Vec<_>) = blocks.iter().cloned().partition(|b| b.pos[1] < 2);
    world.split_ship(1, 2, &low, &high).unwrap();
    world.step(1).unwrap();
    assert!((heat(&world).hottest - before.hottest).abs() < 5.0);
    let other = world.ship_heat(2).expect("still warm");
    assert!(
        other.hottest < before.hottest - 200.0,
        "only its side was hot: {other:?}"
    );
    // The lowest layer is knocked off: what it covered was cool, and warms up in its turn.
    let (_, rest): (Vec<_>, Vec<_>) = low.into_iter().partition(|b| b.pos[1] == 0);
    world.rebuild_ship(1, &rest).unwrap();
    world.step(1).unwrap();
    let bare = heat(&world).hottest;
    assert!(bare < before.hottest - 200.0, "{bare} K at once");
    wait(&mut world, 200);
    assert!((heat(&world).hottest - before.hottest).abs() < 30.0);
}

#[test]
fn what_burnt_skin_covered_is_in_the_same_fire() {
    let blocks = tower(WOOD, WOOD);
    let mut world = falling(&blocks, 280.0, THIN);
    let mut burnt = Vec::new();
    while burnt.is_empty() {
        wait(&mut world, 1);
        burnt = world.take_ship_burnt(1, 1_000).unwrap();
    }
    let before = heat(&world);
    let rest: Vec<_> = blocks
        .into_iter()
        .filter(|b| !burnt.contains(&b.pos))
        .collect();
    world.rebuild_ship(1, &rest).unwrap();
    world.step(1).unwrap();
    assert!((heat(&world).hottest - before.hottest).abs() < 5.0);
}

#[test]
fn a_hot_ship_that_loses_its_shield_on_landing_does_not_burn_down() {
    let blocks = tower(SHIELD, WOOD);
    let mut world = falling(&blocks, 280.0, THIN);
    wait(&mut world, 400);
    let hot = heat(&world);
    assert!(hot.hottest > 2.0 * WOOD - 200.0, "{hot:?}");
    assert!(world.take_ship_burnt(1, 1_000).unwrap().is_empty());
    // It stands on the ground, and some of its shield is gone.
    world
        .set_ship_motion(1, &ShipMotion::at([0.0, 5_000.0, 0.0]))
        .unwrap();
    let rest: Vec<_> = blocks
        .into_iter()
        .filter(|b| b.pos[1] > 0 || b.pos[0] > 1)
        .collect();
    world.rebuild_ship(1, &rest).unwrap();
    wait(&mut world, 1);
    let stands = heat(&world);
    assert!(stands.hottest > WOOD, "it is hot still: {stands:?}");
    assert!(stands.strain < 1.0, "but nothing burns: {stands:?}");
    wait(&mut world, 60);
    let burnt = world.take_ship_burnt(1, 1_000).unwrap();
    assert!(burnt.is_empty(), "{burnt:?}");
}
