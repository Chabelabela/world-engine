//! Ships in the water (M2f): draught, balance, flooding, and the parts that work in it.

use we_physics::*;

/// The water's surface: a block of still water at y = 0.
const SEA: f64 = STILL_WATER as f64 / 9.0;
const G: f64 = STANDARD_GRAVITY;

/// A sea 64 blocks deep, `reach` sections every way.
fn sea(reach: i32) -> World {
    let mut world = World::new();
    let mut top = [0; SECTION_BLOCKS];
    top[..256].fill(STILL_WATER);
    for x in -reach..reach {
        for z in -reach..reach {
            for y in -4..=0 {
                let water = if y == 0 {
                    top
                } else {
                    [STILL_WATER; SECTION_BLOCKS]
                };
                let pos = SectionPos { x, y, z };
                world.set_section_water(pos, Some(&water)).unwrap();
            }
        }
    }
    world
}

/// A sea with its ground at y = `ground`, no lower than −16.
fn shallow(reach: i32, ground: i32) -> World {
    let mut world = sea(reach);
    let mut full = [0; SECTION_WORDS];
    full[..(ground + 16) as usize * 4].fill(u64::MAX);
    for x in -reach..reach {
        for z in -reach..reach {
            let pos = SectionPos { x, y: -1, z };
            world.set_section(pos, &full, &[]).unwrap();
        }
    }
    world
}

type Blocks = Vec<ShipBlock>;

fn fill(size: [i32; 3], density: f64, mut is: impl FnMut([i32; 3]) -> bool) -> Blocks {
    let mut blocks = Vec::new();
    for y in 0..size[1] {
        for z in 0..size[2] {
            for x in 0..size[0] {
                if is([x, y, z]) {
                    blocks.push(ShipBlock::full([x, y, z], density));
                }
            }
        }
    }
    blocks
}

/// A hull with walls one block thick, open at the top or `closed`.
fn hull(size: [i32; 3], density: f64, closed: bool) -> Blocks {
    fill(size, density, |[x, y, z]| {
        let wall = x == 0 || z == 0 || x == size[0] - 1 || z == size[2] - 1;
        wall || y == 0 || closed && y == size[1] - 1
    })
}

fn mass(blocks: &Blocks) -> f64 {
    blocks.iter().map(|b| b.mass).sum()
}

fn launch(world: &mut World, blocks: &Blocks, motion: ShipMotion) {
    world.add_ship(1, &motion, blocks).unwrap();
}

fn seconds(world: &mut World, seconds: f64) {
    for _ in 0..(seconds * 60.0).round() as u32 {
        world.step(1).unwrap();
    }
}

fn at(y: f64) -> ShipMotion {
    ShipMotion::at([0.0, y, 0.0])
}

/// At height `y`, turned by `degrees` about z.
fn heeled(y: f64, degrees: f64) -> ShipMotion {
    let (sin, cos) = (degrees.to_radians() / 2.0).sin_cos();
    ShipMotion {
        rotation: [0.0, 0.0, sin, cos],
        ..at(y)
    }
}

fn ship(world: &World) -> ShipState {
    world.ship(1).unwrap()
}

fn afloat(world: &World) -> Afloat {
    world.ship_afloat(1).unwrap()
}

/// The world's y of the ship's up.
fn upright(world: &World) -> f64 {
    let [x, _, z, _] = ship(world).motion.rotation;
    1.0 - 2.0 * (x * x + z * z)
}

fn length(v: [f64; 3]) -> f64 {
    v.iter().map(|x| x * x).sum::<f64>().sqrt()
}

fn near(a: f64, b: f64, by: f64) {
    assert!((a - b).abs() <= by, "{a} should be {b} ± {by}");
}

#[test]
fn ships_rest_as_deep_as_their_weight_asks_for() {
    for (blocks, area) in [
        (fill([5, 1, 5], 600.0, |_| true), 25.0),
        (fill([5, 1, 5], 100.0, |_| true), 25.0),
        (hull([5, 4, 9], 600.0, false), 45.0),
        (hull([9, 6, 15], 800.0, false), 135.0),
        (hull([7, 4, 9], 700.0, true), 63.0),
    ] {
        let mut world = sea(2);
        let deep = mass(&blocks) / WATER_DENSITY / area;
        launch(&mut world, &blocks, at(SEA - deep + 0.3));
        seconds(&mut world, 60.0);
        let state = ship(&world);
        near(state.motion.position[1], SEA - deep, 0.01);
        assert!(upright(&world) > 0.99999, "{}", upright(&world));
        assert!(state.sleeping, "{state:?}");
        let afloat = afloat(&world);
        near(afloat.displaced, mass(&blocks) / WATER_DENSITY, 0.01 * area);
        assert_eq!((afloat.surface, afloat.aboard), (SEA, 0.0));
    }
}

#[test]
fn a_boat_rolls_as_its_shape_asks_for_and_settles() {
    let blocks = hull([5, 4, 9], 600.0, false);
    let mut world = sea(2);
    let deep = mass(&blocks) / WATER_DENSITY / 45.0;
    launch(&mut world, &blocks, heeled(SEA - deep, 10.0));
    let (mut crossings, mut peaks, mut peak) = (vec![], vec![], 0f64);
    let mut side = 1.0;
    for step in 0..40 * 60 {
        world.step(1).unwrap();
        let q = ship(&world).motion.rotation;
        let roll = 2.0 * q[2].atan2(q[3]).to_degrees();
        peak = peak.max(roll.abs());
        if roll.signum() != side {
            side = roll.signum();
            crossings.push(f64::from(step) / 60.0);
            peaks.push(std::mem::take(&mut peak));
        }
    }
    // T = 2π √(k² / (g GM)): GM = 0.39 m and k² = 4.2 m² for the boat alone, and water that turns with it.
    let period = 2.0 * (crossings[4] - crossings[2]) / 2.0;
    near(period, 7.5, 0.8);
    assert!(peaks.windows(2).all(|p| p[1] < p[0]), "{peaks:?}");
}

#[test]
fn a_log_floats_on_its_edge() {
    // A square beam of this density has no other balance: its corners are at the top and the bottom.
    let mut world = sea(1);
    launch(
        &mut world,
        &fill([1, 1, 6], 700.0, |_| true),
        heeled(0.5, 3.0),
    );
    seconds(&mut world, 40.0);
    near(upright(&world).acos().to_degrees(), 45.0, 1.0);
    assert!(length(ship(&world).motion.angvel) < 0.01);
}

#[test]
fn iron_sinks_at_a_steady_speed() {
    let mut world = sea(1);
    launch(&mut world, &fill([1, 1, 1], 7870.0, |_| true), at(0.0));
    seconds(&mut world, 3.0);
    let early = ship(&world).motion.linvel[1];
    seconds(&mut world, 2.0);
    let late = ship(&world).motion.linvel[1];
    // Drag against weight in water: ½ ρ v² (1 + 0.3) = 6870 g, and what the waves take.
    assert!((-11.0..-7.0).contains(&late), "{late}");
    near(early, late, 0.3);
}

#[test]
fn too_much_on_one_side_turns_a_boat_over() {
    let load = |stones: i32| {
        let mut blocks = hull([5, 4, 9], 600.0, false);
        for i in 0..stones {
            blocks.push(ShipBlock::full([1, 1 + i / 7, 1 + i % 7], 2500.0));
        }
        let mut world = sea(2);
        launch(&mut world, &blocks, at(0.0));
        seconds(&mut world, 60.0);
        world
    };
    let light = load(4);
    let lean = upright(&light).acos().to_degrees();
    assert!((8.0..25.0).contains(&lean), "{lean}");
    assert_eq!(afloat(&light).aboard, 0.0);
    let heavy = load(16);
    assert!(upright(&heavy) < -0.5, "{}", upright(&heavy));
    assert!(afloat(&heavy).aboard > 20.0);
    // Wood and what air it caught keep it from going down.
    assert!(ship(&heavy).motion.position[1] > -8.0);
}

#[test]
fn a_boat_takes_a_level_load_and_sinks_under_too_much() {
    // 5 × 4 × 9 displaces 180 m³ with its sides awash, and weighs 70.2 t.
    let load = |tonnes: f64| {
        let mut blocks = hull([5, 4, 9], 600.0, false);
        for block in blocks.iter_mut().filter(|b| b.pos[1] == 0) {
            block.mass += tonnes * 1000.0 / 45.0;
        }
        let mut world = sea(2);
        launch(&mut world, &blocks, at(SEA - 3.6));
        seconds(&mut world, 30.0);
        world
    };
    let full = load(95.0);
    near(ship(&full).motion.position[1], SEA - 165.2 / 45.0, 0.05);
    assert_eq!(afloat(&full).aboard, 0.0);
    let over = load(120.0);
    assert!(ship(&over).motion.position[1] < -20.0);
    // It rolls over on its way down, and keeps a little air under a side.
    assert!((55.0..=63.0).contains(&afloat(&over).aboard));
}

/// A 7 × 7 × 7 hull that stands on the ground, its top above the water, with a hole at `hole`. The ground is at −4.
fn grounded(hole: [i32; 3], closed: bool, extra: impl Fn([i32; 3]) -> bool) -> World {
    let mut blocks = hull([7, 7, 7], 3000.0, closed);
    blocks.retain(|b| b.pos != hole);
    blocks.extend(fill([7, 7, 7], 3000.0, |p| {
        extra(p) && p.iter().all(|v| (1..6).contains(v))
    }));
    let mut world = shallow(2, -4);
    launch(&mut world, &blocks, at(-4.0));
    world
}

#[test]
fn a_hole_floods_a_hull_as_fast_as_its_depth_asks_for() {
    let mut world = grounded([0, 1, 3], false, |_| false);
    // The hole is 1 m² from −3 to −2: its middle is 3.39 m deep. The stream shrinks to 0.6 of it.
    let rate = 0.6 * (2.0 * G * (SEA + 2.5)).sqrt();
    seconds(&mut world, 1.0);
    let first = afloat(&world).aboard;
    seconds(&mut world, 1.0);
    near(afloat(&world).aboard - first, rate, 0.05 * rate);
    // It ends as high inside as outside, the floor of the hold being at −3.
    seconds(&mut world, 60.0);
    near(afloat(&world).aboard, 25.0 * (SEA + 3.0), 0.01);
    assert!(ship(&world).sleeping);
}

#[test]
fn water_rises_through_a_flooded_deck_into_the_one_above() {
    // A deck across the hold from −1 to 0, open by a hatch, over a hole near the bottom. The hold is open at the top.
    let mut world = grounded([0, 1, 3], false, |[x, y, z]| y == 3 && [x, z] != [3, 3]);
    seconds(&mut world, 60.0);
    near(afloat(&world).aboard, 25.0 * 2.0 + 1.0 + 25.0 * SEA, 0.02);
    assert!(ship(&world).sleeping);
}

#[test]
fn a_bulkhead_holds_water_until_it_runs_over() {
    // It stands 2 high across the hold, from −3 to −1.
    let mut world = grounded([0, 1, 3], false, |[x, y, _]| x == 3 && y <= 2);
    let levels = |world: &World| {
        let spaces = world.ship_spaces(1).unwrap();
        let levels = world.ship_levels(1).unwrap();
        let at = |x: f64, y: f64| {
            let i = spaces.iter().position(|s| {
                let p = [x, y, 3.5];
                (0..3).all(|i| s.min[i] < p[i] && p[i] < s.max[i])
            });
            levels[i.expect("a space")]
        };
        (at(1.5, 1.5), at(5.5, 1.5))
    };
    seconds(&mut world, 1.5);
    let (near_hole, behind) = levels(&world);
    assert!(near_hole > f64::NEG_INFINITY && behind == f64::NEG_INFINITY);
    seconds(&mut world, 60.0);
    near(afloat(&world).aboard, 25.0 * (SEA + 3.0) - 10.0, 0.01);
}

#[test]
fn air_that_cannot_get_out_keeps_water_out() {
    // Closed at the top, a hull floods up to the upper edge of its hole, at −2, and no further.
    let mut world = grounded([0, 1, 3], true, |_| false);
    seconds(&mut world, 30.0);
    near(afloat(&world).aboard, 25.0, 0.05);
    // With a second hole above the water, it floods as an open one does.
    let mut blocks = hull([7, 7, 7], 3000.0, true);
    blocks.retain(|b| b.pos != [0, 1, 3] && b.pos != [3, 6, 3]);
    world.rebuild_ship(1, &blocks).unwrap();
    near(afloat(&world).aboard, 25.0, 0.05);
    seconds(&mut world, 60.0);
    near(afloat(&world).aboard, 25.0 * (SEA + 3.0), 0.01);
}

#[test]
fn a_boat_upside_down_floats_on_its_air() {
    let blocks = hull([5, 4, 9], 600.0, false);
    let mut world = sea(2);
    launch(
        &mut world,
        &blocks,
        ShipMotion {
            // Exactly upside down, it would stand on its rim for a while first.
            position: [5.0, 3.0, 0.0],
            ..heeled(3.0, 178.0)
        },
    );
    seconds(&mut world, 60.0);
    assert!(ship(&world).motion.position[1] > -3.0, "{:?}", ship(&world));
    assert!(upright(&world) < -0.9);
    let afloat = afloat(&world);
    assert!(afloat.aboard < 25.0, "{afloat:?}");
    near(
        afloat.displaced - afloat.aboard,
        mass(&blocks) / WATER_DENSITY,
        1.0,
    );
}

#[test]
fn water_aboard_neither_comes_nor_goes_by_itself() {
    // A closed tank with bulkheads, thrown about in the air and in the sea.
    let size = [6, 5, 11];
    let mut blocks = hull(size, 500.0, true);
    blocks.extend(fill(size, 500.0, |[x, y, z]| {
        z == 5 && (1..5).contains(&x) && (1..3).contains(&y)
    }));
    let mut world = sea(2);
    world
        .add_ship(
            1,
            &ShipMotion {
                angvel: [1.5, 0.3, 2.0],
                ..at(12.0)
            },
            &blocks,
        )
        .unwrap();
    world
        .set_ship_water(1, &[([2.5, 1.5, 2.5], 20.0), ([2.5, 3.5, 7.5], 9.0)])
        .unwrap();
    for _ in 0..40 {
        seconds(&mut world, 0.5);
        near(afloat(&world).aboard, 29.0, 1e-6);
        assert!(length(ship(&world).motion.position) < 200.0);
    }
}

#[test]
fn water_stays_where_it_is_when_the_ship_is_changed() {
    let size = [7, 5, 7];
    let mut blocks = hull(size, 800.0, true);
    let mut world = sea(2);
    launch(&mut world, &blocks, at(-1.0));
    seconds(&mut world, 5.0);
    world.set_ship_water(1, &[([3.5, 1.5, 3.5], 30.0)]).unwrap();
    seconds(&mut world, 40.0);
    let before = ship(&world).motion;
    // A block more on the roof changes nothing inside.
    blocks.push(ShipBlock::full([3, 5, 3], 800.0));
    world.rebuild_ship(1, &blocks).unwrap();
    near(afloat(&world).aboard, 30.0, 0.05);
    seconds(&mut world, 1.0);
    near(ship(&world).motion.position[1], before.position[1], 0.1);
    // A block set down in the water takes the place of what it held, 1 m³ at most.
    blocks.push(ShipBlock::full([3, 1, 3], 800.0));
    world.rebuild_ship(1, &blocks).unwrap();
    world.step(1).unwrap();
    let left = afloat(&world).aboard;
    assert!((28.9..29.5).contains(&left), "{left}");
    // It can be read and put into a new ship of the same blocks.
    let water = world.ship_water(1).unwrap();
    let motion = ship(&world).motion;
    world.remove_ship(1).unwrap();
    world.add_ship(1, &motion, &blocks).unwrap();
    world.set_ship_water(1, &water).unwrap();
    world.step(1).unwrap();
    near(afloat(&world).aboard, left, 1e-3);
}

#[test]
fn a_hull_closed_under_water_keeps_the_water_in_it() {
    let blocks = hull([5, 5, 5], 3000.0, true);
    let open: Blocks = blocks
        .iter()
        .filter(|b| b.pos[1] < 4 && b.pos[2] > 0)
        .cloned()
        .collect();
    let mut world = shallow(2, -10);
    launch(&mut world, &open, at(-10.0));
    seconds(&mut world, 1.0);
    world.rebuild_ship(1, &blocks).unwrap();
    world.step(1).unwrap();
    near(afloat(&world).aboard, 27.0, 1e-4);
}

/// A closed hull 5 × 5 × 12 that weighs `tonnes`, most of it low, at `depth` below the surface.
fn submarine(tonnes: f64, depth: f64) -> World {
    let mut blocks = hull([5, 5, 12], 800.0, true);
    let more = tonnes * 1000.0 - mass(&blocks);
    for block in blocks.iter_mut().filter(|b| b.pos[1] == 0) {
        block.mass += more / 60.0;
    }
    let mut world = sea(2);
    launch(&mut world, &blocks, at(SEA - depth));
    world
}

#[test]
fn a_submarine_floats_dives_and_surfaces_by_its_ballast() {
    let mut world = submarine(280.0, 4.0);
    let tank = |tonnes: f64| Fittings {
        ballast: vec![Ballast {
            point: [2.5, 1.5, 6.0],
            mass: tonnes * 1000.0,
        }],
        ..Fittings::default()
    };
    seconds(&mut world, 60.0);
    near(ship(&world).motion.position[1], SEA - 280.0 / 60.0, 0.02);
    // 300 t is all it displaces: 5 t more take it down, and with 20 t it hangs where it is.
    world.set_ship_fittings(1, &tank(25.0)).unwrap();
    seconds(&mut world, 20.0);
    let deep = ship(&world).motion.position[1];
    assert!(deep < -8.0, "{deep}");
    world.set_ship_fittings(1, &tank(20.0)).unwrap();
    seconds(&mut world, 30.0);
    let hangs = ship(&world).motion;
    assert!(hangs.linvel[1].abs() < 0.05, "{hangs:?}");
    world.set_ship_fittings(1, &Fittings::default()).unwrap();
    seconds(&mut world, 90.0);
    near(ship(&world).motion.position[1], SEA - 280.0 / 60.0, 0.05);
    assert_eq!(afloat(&world).aboard, 0.0);
}

#[test]
fn propellers_push_only_in_water_and_less_the_faster_it_goes() {
    let propeller = |push: f64, y: f64| Fittings {
        propellers: vec![Propeller {
            point: [2.5, y, -0.5],
            push: [0.0, 0.0, push],
        }],
        ..Fittings::default()
    };
    let speed = |fittings: Fittings, y: f64| {
        let mut world = sea(8);
        launch(&mut world, &hull([5, 4, 9], 600.0, false), at(y));
        world.set_ship_fittings(1, &fittings).unwrap();
        seconds(&mut world, 12.0);
        ship(&world).motion.linvel[2]
    };
    let slow = speed(propeller(1.0e5, 0.5), -0.6);
    let fast = speed(propeller(2.0e5, 0.5), -0.6);
    // Twice the push would make it twice as fast if water slowed it only by how fast it is, not by the square of that.
    assert!(
        slow > 2.0 && fast > 1.2 * slow && fast < 1.6 * slow,
        "{slow} {fast}"
    );
    assert!(fast < PROPELLER_SPEED);
    // Above the water it does nothing.
    near(speed(propeller(2.0e5, 3.5), -0.6), 0.0, 0.01);
}

#[test]
fn a_rudder_turns_a_ship_that_moves() {
    let turned = |push: f64, lean: f64| {
        let (sin, cos) = f64::to_radians(lean).sin_cos();
        let mut world = sea(8);
        launch(&mut world, &hull([5, 4, 9], 600.0, false), at(-0.6));
        let fittings = Fittings {
            propellers: vec![Propeller {
                point: [2.5, 0.5, -0.5],
                push: [0.0, 0.0, push],
            }],
            rudders: vec![Rudder {
                point: [2.5, 0.5, -1.0],
                normal: [cos, 0.0, sin],
                area: 2.0,
            }],
            ..Fittings::default()
        };
        world.set_ship_fittings(1, &fittings).unwrap();
        seconds(&mut world, 8.0);
        ship(&world).motion.angvel[1]
    };
    let left = turned(2.0e5, 30.0);
    let right = turned(2.0e5, -30.0);
    assert!(left.abs() > 0.05, "{left}");
    near(left, -right, 0.02);
    near(turned(2.0e5, 0.0), 0.0, 0.01);
    near(turned(0.0, 30.0), 0.0, 1e-3);
}

#[test]
fn a_pump_empties_the_space_it_stands_in() {
    let blocks = hull([5, 4, 9], 600.0, false);
    let mut world = sea(2);
    launch(&mut world, &blocks, at(-0.6));
    world.set_ship_water(1, &[([2.5, 1.5, 4.5], 5.0)]).unwrap();
    // It stands on the hull's floor in place of a block of it.
    let pumps = vec![Pump {
        point: [2.5, 0.5, 4.5],
        rate: 0.5,
    }];
    world
        .set_ship_fittings(
            1,
            &Fittings {
                pumps,
                ..Fittings::default()
            },
        )
        .unwrap();
    seconds(&mut world, 4.0);
    near(afloat(&world).aboard, 3.0, 0.02);
    near(afloat(&world).pumped, 0.5, 0.01);
    seconds(&mut world, 8.0);
    near(afloat(&world).aboard, 0.0, 1e-9);
    assert_eq!(afloat(&world).pumped, 0.0);
}

#[test]
fn hitting_the_sea_stops_a_ship_and_throws_nothing_back() {
    for density in [100.0, 600.0] {
        let mut world = sea(2);
        let motion = ShipMotion {
            linvel: [30.0, -100.0, 0.0],
            ..heeled(10.0, 20.0)
        };
        launch(&mut world, &hull([5, 4, 9], density, false), motion);
        let mut last = 200.0;
        for _ in 0..120 {
            world.step(1).unwrap();
            let state = ship(&world);
            let v = length(state.motion.linvel);
            assert!(v < last + 1.0 && v.is_finite(), "{state:?}");
            last = v;
        }
        assert!(last < 25.0, "{last}");
    }
}

#[test]
fn uneven_water_holds_up_what_is_over_it() {
    // Water only where x < 0: a raft half over it is held up at that half alone, and tips.
    let mut world = World::new();
    let mut top = [0; SECTION_BLOCKS];
    top[..256].fill(STILL_WATER);
    for (x, z) in [(-1, 0), (-1, -1)] {
        world
            .set_section_water(SectionPos { x, y: 0, z }, Some(&top))
            .unwrap();
        let deep = [STILL_WATER; SECTION_BLOCKS];
        world
            .set_section_water(SectionPos { x, y: -1, z }, Some(&deep))
            .unwrap();
    }
    launch(
        &mut world,
        &fill([8, 1, 4], 400.0, |_| true),
        ShipMotion::at([-4.0, 0.0, 0.0]),
    );
    seconds(&mut world, 1.0);
    let q = ship(&world).motion.rotation;
    assert!(q[2] < -0.05, "{q:?}");
    // Out of the water, and with water in two heights, nothing breaks.
    seconds(&mut world, 5.0);
    assert!(ship(&world).motion.position[1] < -5.0);
}

#[test]
fn water_that_rises_wakes_a_ship_and_lifts_it() {
    let mut world = World::new();
    let mut low = [0; SECTION_BLOCKS];
    low[..512].fill(STILL_WATER);
    let mut high = [0; SECTION_BLOCKS];
    high[..1024].fill(STILL_WATER);
    let sections = [(0, 0), (0, -1), (-1, 0), (-1, -1)].map(|(x, z)| SectionPos { x, y: 0, z });
    for pos in sections {
        world.set_section_water(pos, Some(&low)).unwrap();
    }
    launch(&mut world, &fill([5, 1, 5], 600.0, |_| true), at(1.5));
    seconds(&mut world, 60.0);
    assert!(ship(&world).sleeping);
    near(ship(&world).motion.position[1], 1.0 + SEA - 0.6, 0.02);
    for pos in sections {
        world.set_section_water(pos, Some(&high)).unwrap();
    }
    seconds(&mut world, 60.0);
    near(ship(&world).motion.position[1], 3.0 + SEA - 0.6, 0.05);
    // And when it goes, the ship falls.
    for pos in sections {
        world.clear_section(pos);
    }
    seconds(&mut world, 2.0);
    assert!(ship(&world).motion.linvel[1] < -15.0);
}

#[test]
fn strange_shapes_do_no_harm() {
    // Random blocks, half blocks and panes, in and out of the water, changed as they go.
    let mut seed = 7u64;
    let mut random = move |n: u64| {
        seed = seed
            .wrapping_mul(6364136223846793005)
            .wrapping_add(1442695040888963407);
        (seed >> 33) % n
    };
    for round in 0..12 {
        let size = [
            3 + random(8) as i32,
            2 + random(6) as i32,
            3 + random(12) as i32,
        ];
        let mut build = || {
            let mut blocks = fill(size, 200.0 + 100.0 * random(20) as f64, |_| {
                random(10) < 4 + round % 5
            });
            for block in &mut blocks {
                let boxes = match random(8) {
                    0 => Cuboid::new([0.0; 3], [1.0, 0.5, 1.0]),
                    1 => Cuboid::new([0.4375, 0.0, 0.0], [0.5625, 1.0, 1.0]),
                    2 => Cuboid::new([0.25; 3], [0.75, 1.5, 0.75]),
                    _ => continue,
                };
                block.shape = BlockShape::Boxes(vec![boxes]);
            }
            blocks.push(ShipBlock::full([0, -1, 0], 500.0));
            blocks
        };
        let mut world = sea(3);
        let motion = ShipMotion {
            angvel: [1.0, -2.0, 0.5],
            ..heeled(1.0, 37.0 * round as f64)
        };
        launch(&mut world, &build(), motion);
        for _ in 0..4 {
            seconds(&mut world, 1.0);
            let state = ship(&world);
            let speed = length(state.motion.linvel);
            assert!(speed < 40.0, "round {round}: {state:?}");
            let afloat = afloat(&world);
            assert!(afloat.aboard >= 0.0 && afloat.aboard <= afloat.capacity + 1e-9);
            world.rebuild_ship(1, &build()).unwrap();
        }
    }
}

#[test]
fn bad_arguments_change_nothing() {
    let mut world = sea(1);
    let pos = SectionPos { x: 0, y: 0, z: 0 };
    assert!(
        world
            .set_section_water(pos, Some(&[9; SECTION_BLOCKS]))
            .is_err()
    );
    launch(&mut world, &hull([3, 3, 3], 600.0, true), at(0.0));
    assert!(world.set_ship_water(1, &[([0.0; 3], -1.0)]).is_err());
    assert!(world.set_ship_water(2, &[]).is_err());
    let rudder = Rudder {
        point: [0.0; 3],
        normal: [2.0, 0.0, 0.0],
        area: 1.0,
    };
    let bad = Fittings {
        rudders: vec![rudder],
        ..Fittings::default()
    };
    assert!(world.set_ship_fittings(1, &bad).is_err());
    assert!(world.set_ship_fittings(2, &Fittings::default()).is_err());
    assert!(world.rebuild_ship(1, &[]).is_err());
    assert!(
        world
            .rebuild_ship(2, &hull([3, 3, 3], 600.0, true))
            .is_err()
    );
    assert!(world.ship_afloat(2).is_none() && world.ship_levels(2).is_none());
    seconds(&mut world, 1.0);
    assert_eq!(world.ship_count(), 1);
}

#[test]
fn a_boat_that_leaps_out_of_the_sea_comes_down_level() {
    // The same on all sides, nothing may push it to one of them.
    for size in [[5, 4, 5], [6, 4, 6], [7, 3, 12]] {
        let mut world = sea(2);
        launch(&mut world, &hull(size, 600.0, false), at(SEA - 3.8));
        for _ in 0..360 {
            world.step(10).unwrap();
            let motion = ship(&world).motion;
            assert!(upright(&world) > 0.999_999, "{size:?} {motion:?}");
            assert!(
                motion.position[0].hypot(motion.position[2]) < 0.01,
                "{size:?} {motion:?}"
            );
        }
        assert!(ship(&world).sleeping, "{size:?}");
    }
}
