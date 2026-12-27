//! To the moon and home again (M5's exit test, without the game): one rocket, flown by a script that does what a pilot
//! would do. It starts from the ground with full tanks, and from there on nothing but its engines, wheels, legs and
//! parachutes moves it.

use glam::DVec3;
use std::collections::HashSet;
use std::f64::consts::FRAC_PI_2;
use we_frames::{Face, SurfacePoint};
use we_orbit::{BodyId, Conic, propagate};
use we_physics::*;
use we_planet::{PlanetKind, Terrain};
use we_sim::*;

const HOME: BodyId = BodyId(0);
const MOON: BodyId = BodyId(1);
const ID: u32 = 1;
/// Seconds per call of [`Sim::advance`], as in the game.
const TICK: f64 = 0.05;
const NOSE: [f64; 3] = [0.0, 1.0, 0.0];

/// Fuel and oxidizer in one block, in kg.
const FUEL: f64 = 423.0;
const OXIDIZER: f64 = 1_141.0;

fn vec(v: [f64; 3]) -> DVec3 {
    DVec3::from_array(v)
}

/// How hot a heat shield and all else may get, in kelvin.
const SHIELD_STANDS: f64 = 3_000.0;
const HULL_STANDS: f64 = 1_150.0;

/// What the engines of a stage are: how hard they push in a vacuum, in newtons, how fast their gas leaves, in m/s, and
/// how much of their push they lose at sea level.
#[derive(Clone, Copy)]
struct Kind {
    push: f64,
    gas: f64,
    dense: f64,
}

const THRUSTER: Kind = Kind {
    push: 1.25e6,
    gas: 2_812.5,
    dense: 0.8,
};
const VACUUM_ENGINE: Kind = Kind {
    push: 4.0e5,
    gas: 3_380.0,
    dense: 0.2,
};

/// A part of a rocket that is dropped as one, from its engines up.
struct Stage {
    kind: Kind,
    /// Where its engines are, in blocks from the rocket's corner.
    engines: Vec<(i32, i32)>,
    /// The layers it takes up: from its engines to below its decoupler's top.
    from: i32,
    to: i32,
    /// Whether it has legs, and whether it has fins.
    legs: bool,
    fins: bool,
}

/// A rocket, square and so many blocks wide, from the bottom up.
struct Rocket {
    wide: i32,
    blocks: Vec<ShipBlock>,
    tanks: Vec<Tank>,
    stages: Vec<Stage>,
    /// How many parachutes of 1,000 m² it has at its top.
    chutes: usize,
    /// What its wheels turn it with, in N·m.
    torque: f64,
}

impl Rocket {
    fn new(wide: i32) -> Self {
        Self {
            wide,
            blocks: Vec::new(),
            tanks: Vec::new(),
            stages: Vec::new(),
            chutes: 0,
            torque: 0.0,
        }
    }

    fn top(&self) -> i32 {
        self.blocks.iter().map(|b| b.pos[1] + 1).max().unwrap_or(0)
    }

    fn middle(&self) -> f64 {
        f64::from(self.wide) / 2.0
    }

    /// One more layer, of blocks of so many kilograms that stand `limit` kelvin.
    fn layer(&mut self, limit: f64, mass: impl Fn(i32, i32) -> f64) {
        let y = self.top();
        for x in 0..self.wide {
            for z in 0..self.wide {
                if mass(x, z) > 0.0 {
                    let block = ShipBlock::full([x, y, z], mass(x, z));
                    self.blocks.push(ShipBlock { limit, ..block });
                }
            }
        }
    }

    /// One more stage: `engines`, `pairs` of a layer of fuel and one of oxidizer, and what it is dropped by.
    fn stage(
        mut self,
        kind: Kind,
        engines: &[(i32, i32)],
        pairs: usize,
        legs: bool,
        last: bool,
    ) -> Self {
        let from = self.top();
        let number = self.stages.len() as u32 + 1;
        let one = if kind.push > 1.0e6 { 3_000.0 } else { 2_000.0 };
        self.layer(HULL_STANDS, |x, z| {
            if engines.contains(&(x, z)) {
                one
            } else {
                800.0
            }
        });
        for _ in 0..pairs {
            for (holds, capacity) in [(Propellant::Fuel, FUEL), (Propellant::Oxidizer, OXIDIZER)] {
                self.layer(HULL_STANDS, |_, _| 150.0);
                let y = self.top() - 1;
                for x in 0..self.wide {
                    for z in 0..self.wide {
                        self.tanks.push(Tank {
                            pos: [x, y, z],
                            holds,
                            tanks: number,
                            capacity,
                            amount: capacity,
                        });
                    }
                }
            }
        }
        if legs {
            self.layer(HULL_STANDS, |_, _| 800.0);
        }
        if !last {
            self.layer(HULL_STANDS, |_, _| 400.0);
        }
        self.stages.push(Stage {
            kind,
            engines: engines.to_vec(),
            from,
            to: self.top(),
            legs,
            fins: from == 0 && !last,
        });
        self
    }

    /// On top, a cabin with walls, wheels and parachutes, over a heat shield if it has one.
    fn capsule(mut self, shield: bool, wheels: f64, chutes: usize) -> Self {
        let inside =
            |x: i32, z: i32, wide: i32| (1..wide - 1).contains(&x) && (1..wide - 1).contains(&z);
        let wide = self.wide;
        let m = wide / 2;
        if shield {
            self.layer(SHIELD_STANDS, |_, _| 1_000.0);
        }
        self.layer(
            HULL_STANDS,
            |x, z| if inside(x, z, wide) { 500.0 } else { 800.0 },
        );
        self.layer(
            HULL_STANDS,
            |x, z| if inside(x, z, wide) { 0.0 } else { 800.0 },
        );
        self.layer(HULL_STANDS, |x, z| match inside(x, z, wide) {
            true if (x, z) == (m, m) => 4_000.0 * wheels,
            true => 100.0,
            false => 800.0,
        });
        self.layer(
            HULL_STANDS,
            |x, z| if x == m || z == m { 500.0 } else { 0.0 },
        );
        self.torque = 1.0e6 * wheels;
        self.chutes = chutes;
        self
    }

    /// Two stages and a capsule: the rocket all others are measured by, 103 t.
    fn slim() -> Self {
        Self::new(3)
            .stage(THRUSTER, &[(0, 1), (2, 1)], 1, false, false)
            .stage(VACUUM_ENGINE, &[(1, 1)], 1, true, false)
            .capsule(true, 1.0, 5)
    }

    /// The same for a large crew: seven blocks wide, with three times the propellant in its first stage.
    fn heavy() -> Self {
        let ring = [0, 2, 4, 6].map(|i| [(i, 0), (6, i), (6 - i, 6), (0, 6 - i)]);
        let many = &ring.concat()[..12];
        Self::new(7)
            .stage(THRUSTER, many, 2, false, false)
            .stage(
                VACUUM_ENGINE,
                &[(3, 3), (1, 3), (5, 3), (3, 1), (3, 5)],
                1,
                true,
                false,
            )
            .capsule(true, 12.0, 27)
    }

    /// One that goes there and back in one piece, without a heat shield, and lands on its engines.
    fn whole() -> Self {
        Self::new(3)
            .stage(THRUSTER, &[(0, 1), (2, 1)], 2, true, true)
            .capsule(false, 1.0, 0)
    }
}

/// What the pilot sees of where the ship is and how it moves, along axes that don't turn, about `body`.
#[derive(Clone, Copy, Debug)]
struct Seen {
    body: BodyId,
    place: DVec3,
    velocity: DVec3,
}

struct Pilot {
    sim: Sim,
    terrain: [Terrain; 2],
    known: HashSet<SectionPos>,
    rocket: Rocket,
    /// Which of its stages is at work, from 1 on; one more than it has for the capsule alone.
    stage: u32,
    power: f64,
    legs: bool,
    chutes: bool,
    heading: Option<Heading>,
    /// The hardest pull since this was last set to 0, in m/s².
    worst: f64,
    hottest: f64,
    strain: f64,
    speed: Option<(BodyId, bool, DVec3)>,
    log: bool,
}

impl Pilot {
    fn new(rocket: Rocket) -> Self {
        let sim = Sim::new();
        let sphere = |i: usize| sim.reference().planets[i].sphere;
        let terrain = [
            Terrain::new(42, PlanetKind::Terrestrial, sphere(0)),
            Terrain::new(43, PlanetKind::Barren, sphere(1)),
        ];
        Self {
            sim,
            terrain,
            known: HashSet::new(),
            rocket,
            stage: 1,
            power: 0.0,
            legs: false,
            chutes: false,
            heading: None,
            worst: 0.0,
            hottest: 0.0,
            strain: 0.0,
            speed: None,
            log: std::env::var_os("MISSION_LOG").is_some(),
        }
    }

    fn say(&self, what: &str) {
        if self.log {
            let seen = self.seen();
            let conic = self.conic();
            let radius = self.radius(seen.body);
            println!(
                "{:.1} s {:>4} km {:6.1} m/s, orbit {:.0} to {:.0} m, {:.1} t, {:.0} m/s left: {what}",
                self.now(),
                ((seen.place.length() - radius) / 100.0).round() / 10.0,
                seen.velocity.length(),
                conic.periapsis - radius,
                conic.apoapsis - radius,
                self.mass() / 1_000.0,
                self.worth(),
            );
        }
    }

    // -------------------------------------------------------------------------------------- what the pilot can see

    fn now(&self) -> f64 {
        self.sim.clock().ships
    }

    fn mass(&self) -> f64 {
        self.sim.world().ship_mass(ID).unwrap().mass
    }

    fn mu(&self, body: BodyId) -> f64 {
        self.sim.reference().system.body(body).unwrap().mu
    }

    fn radius(&self, body: BodyId) -> f64 {
        self.sim.reference().system.body(body).unwrap().radius
    }

    fn center(&self) -> DVec3 {
        vec(self.sim.world().ship_center(ID).unwrap())
    }

    fn seen(&self) -> Seen {
        if let Some(now) = self.sim.orbiting(ID) {
            return Seen {
                body: now.orbit.body,
                place: vec(now.orbit.place),
                velocity: vec(now.orbit.velocity),
            };
        }
        let (planet, p) = self.sim.reference().planet_at(self.center()).unwrap();
        let velocity = vec(self.sim.world().ship(ID).unwrap().motion.linvel);
        let (place, velocity) = planet.to_space(p, velocity, self.sim.clock());
        Seen {
            body: planet.body,
            place,
            velocity,
        }
    }

    fn conic(&self) -> Conic {
        let seen = self.seen();
        Conic::of(self.mu(seen.body), seen.place, seen.velocity)
    }

    fn altitude(&self) -> f64 {
        let seen = self.seen();
        seen.place.length() - self.radius(seen.body)
    }

    /// The stage at work, if there is one.
    fn at_work(&self) -> Option<&Stage> {
        self.rocket.stages.get(self.stage as usize - 1)
    }

    /// The push of the engines of this stage in a vacuum, in newtons, and how fast their gas leaves, in m/s.
    fn engine(&self) -> (f64, f64) {
        self.at_work().map_or((0.0, 1.0), |s| {
            (s.kind.push * s.engines.len() as f64, s.kind.gas)
        })
    }

    fn gravity(&self) -> f64 {
        let body = self.seen().body;
        self.mu(body) / self.radius(body).powi(2)
    }

    fn load(&self) -> f64 {
        let tanks = self.sim.world().ship_tanks(ID).unwrap();
        let of = |t: &&Tank| t.tanks == self.stage;
        tanks.iter().filter(of).map(|t| t.amount).sum()
    }

    /// How much this stage can still change its speed.
    fn worth(&self) -> f64 {
        let mass = self.mass();
        self.engine().1 * (mass / (mass - self.load())).ln()
    }

    /// How high the ground is under level coordinates `at`, and whether that is water.
    fn ground(&self, at: DVec3) -> (i32, bool) {
        let (planet, p) = self.sim.reference().planet_at(at).unwrap();
        let sphere = planet.sphere;
        // Past the edge of a face the ground is that of the next one.
        let p = sphere.fold(p).map_or(p, |f| f.point);
        let terrain = self.terrain[planet.body.index()];
        let height = terrain
            .sample(sphere.direction(p.face, p.x, p.z))
            .height_block();
        let wet = planet.body == HOME && height < 0;
        (63 + if wet { 0 } else { height }, wet)
    }

    // -------------------------------------------------------------------------------------- what the pilot can do

    /// Tells the ship what it has at work.
    fn set(&mut self) {
        let mut parts = Parts::default();
        let (wide, middle) = (f64::from(self.rocket.wide), self.rocket.middle());
        if let Some(stage) = self.at_work() {
            let from = f64::from(stage.from);
            for (x, z) in &stage.engines {
                parts.engines.push(Engine {
                    point: [f64::from(*x) + 0.5, from, f64::from(*z) + 0.5],
                    push: [0.0, stage.kind.push, 0.0],
                    dense: stage.kind.dense,
                    flow: stage.kind.push / stage.kind.gas,
                    swivel: 0.1,
                    power: self.power,
                    tanks: self.stage,
                });
            }
            if stage.fins {
                for side in [-1.0, wide + 1.0] {
                    for (point, normal) in [
                        ([side, 0.5, middle], [0.0, 0.0, 1.0]),
                        ([middle, 0.5, side], [1.0, 0.0, 0.0]),
                    ] {
                        parts.surfaces.push(Surface {
                            point,
                            normal,
                            area: 4.0 * wide / 3.0,
                            turns: 0.0,
                        });
                    }
                }
            }
            if self.legs && stage.legs {
                for x in [-0.5, wide + 0.5] {
                    for z in [-0.5, wide + 0.5] {
                        let out =
                            DVec3::new((x - middle).signum(), -4.0 / 2.0, (z - middle).signum());
                        parts.legs.push(Leg {
                            point: [x, from + 1.0, z],
                            way: out.normalize().to_array(),
                            length: 4.0,
                            stroke: 1.0,
                            most: 1.0e6 * (wide / 3.0).powi(2),
                            rolls: [0.0; 3],
                            brake: 0.0,
                        });
                    }
                }
            }
        }
        if self.chutes {
            let across = (self.rocket.chutes as f64).sqrt().ceil() as usize;
            for i in 0..self.rocket.chutes {
                let at = |i: usize| (i as f64 + 0.5) * wide / across as f64;
                parts.chutes.push(Chute {
                    point: [at(i % across), f64::from(self.rocket.top()), at(i / across)],
                    area: 1_000.0,
                    most: 3.0e5,
                });
            }
        }
        self.sim.world_mut().set_ship_parts(ID, &parts).unwrap();
        let steering = Steering {
            torque: self.rocket.torque,
            assist: true,
            ..Steering::NONE
        };
        self.sim
            .world_mut()
            .set_ship_steering(ID, &steering)
            .unwrap();
        self.sim
            .set_heading(ID, self.heading.map(|heading| (NOSE, heading)))
            .unwrap();
    }

    /// One tick, as the game does it: with the ground there where the ship is low, and the frame that fits.
    fn tick(&mut self, warp: f64) {
        self.set();
        if !self.sim.is_orbiting(ID) {
            self.see_ground();
        }
        self.sim.advance(3, warp).unwrap();
        let altitude = self.altitude();
        if self.sim.is_orbiting(ID) {
            if altitude < 1_200.0 {
                self.sim.leave_orbit(ID).unwrap();
            }
        } else if altitude > 1_500.0 {
            self.sim.enter_orbit(ID).unwrap();
        } else {
            // Past the edge of a face it goes on on the next one.
            let (planet, p) = self.sim.reference().planet_at(self.center()).unwrap();
            if planet
                .sphere
                .fold(p)
                .is_some_and(|f| f.point.face != p.face)
            {
                self.sim.enter_orbit(ID).unwrap();
                self.sim.leave_orbit(ID).unwrap();
            }
        }
        if let Some(heat) = self.sim.world().ship_heat(ID) {
            self.hottest = self.hottest.max(heat.hottest);
            self.strain = self.strain.max(heat.strain);
        }
        let burnt = self.sim.world_mut().take_ship_burnt(ID, 1_000).unwrap();
        assert!(burnt.is_empty(), "burnt through: {burnt:?}");
        // What the crew feels: how its speed changes, but for gravity.
        let seen = self.seen();
        let frame = (seen.body, self.sim.is_orbiting(ID), seen.velocity);
        if let Some((body, orbiting, before)) = self.speed
            && (body, orbiting) == (frame.0, frame.1)
            && warp == 1.0
        {
            let r = seen.place.length();
            let gravity = seen.place * (-self.mu(body) / r.powi(3));
            let felt = ((seen.velocity - before) / TICK - gravity).length();
            self.worst = self.worst.max(felt);
        }
        self.speed = Some(frame);
    }

    /// Puts the ground under the ship into the world, 5 × 5 sections of it.
    fn see_ground(&mut self) {
        let at = self.center();
        if at.y - f64::from(self.ground(at).0) > 60.0 {
            return;
        }
        let section = |v: f64| (v / 16.0).floor() as i32;
        for sx in section(at.x) - 2..=section(at.x) + 2 {
            for sz in section(at.z) - 2..=section(at.z) + 2 {
                let column = SectionPos {
                    x: sx,
                    y: i32::MAX,
                    z: sz,
                };
                if !self.known.insert(column) {
                    continue;
                }
                let place = |x: i32, z: i32| {
                    DVec3::new(
                        f64::from(sx * 16 + x) + 0.5,
                        63.0,
                        f64::from(sz * 16 + z) + 0.5,
                    )
                };
                let columns: Vec<(i32, bool)> = (0..256)
                    .map(|i| self.ground(place(i % 16, i / 16)))
                    .collect();
                let low = columns.iter().map(|c| c.0).min().unwrap() - 24;
                let high = columns.iter().map(|c| c.0).max().unwrap();
                for sy in low.div_euclid(16)..=high.div_euclid(16) {
                    let pos = SectionPos {
                        x: sx,
                        y: sy,
                        z: sz,
                    };
                    let mut full = [0; SECTION_WORDS];
                    let mut water = [0; SECTION_BLOCKS];
                    for y in 0..16 {
                        for (i, (top, wet)) in columns.iter().enumerate() {
                            let index = y as usize * 256 + i;
                            if sy * 16 + y < *top {
                                if *wet {
                                    water[index] = STILL_WATER;
                                } else {
                                    full[index / 64] |= 1 << (index % 64);
                                }
                            }
                        }
                    }
                    let world = self.sim.world_mut();
                    world.set_section(pos, &full, &[]).unwrap();
                    let wet = water.iter().any(|w| *w > 0);
                    world.set_section_water(pos, wet.then_some(&water)).unwrap();
                }
            }
        }
    }

    /// Lets go of the stage at work.
    fn split(&mut self) {
        let y = self.at_work().expect("there is a stage to drop").to;
        let new = ID + self.stage;
        let (kept, gone): (Vec<_>, Vec<_>) = self
            .rocket
            .blocks
            .iter()
            .cloned()
            .partition(|b| b.pos[1] >= y);
        self.sim.split_ship(ID, new, &kept, &gone).unwrap();
        self.sim
            .world_mut()
            .set_ship_parts(new, &Parts::default())
            .unwrap();
        let state = self.sim.world().ship(new).unwrap();
        assert!(state.motion.position.iter().all(|v| v.is_finite()));
        // What is left behind is not looked after any more.
        self.sim.remove_ship(new).unwrap();
        self.rocket.blocks = kept;
        self.stage += 1;
        self.legs = false;
        self.say("let go of a stage");
    }

    /// The way its nose points, along axes that don't turn.
    fn nose(&self) -> DVec3 {
        let rotation = glam::DQuat::from_array(self.sim.world().ship(ID).unwrap().motion.rotation);
        let nose = rotation * DVec3::Y;
        if self.sim.is_orbiting(ID) {
            return nose;
        }
        let (planet, p) = self.sim.reference().planet_at(self.center()).unwrap();
        planet.attitude(p, self.sim.clock()) * nose
    }

    /// Coasts until the ships' clock says `until`.
    fn wait(&mut self, until: f64) {
        self.power = 0.0;
        while self.now() < until - TICK / 2.0 {
            let left = until - self.now();
            let low = self.sim.orbiting(ID).map_or(0.0, |o| o.until_low);
            let warp = if low > 20.0 { left / TICK } else { 1.0 };
            self.tick(warp.clamp(1.0, 100.0));
        }
    }

    /// Changes the ship's speed by `gain` when the clock says `at`, on its way there: half of it before, half after.
    fn burn(&mut self, at: f64, gain: DVec3) {
        let (push, gas) = self.engine();
        let mass = self.mass();
        let seconds = mass * (1.0 - (-gain.length() / gas).exp()) / (push / gas);
        let start = at - seconds / 2.0;
        let mut way = gain.normalize();
        self.heading = Some(Heading::Fixed(way.to_array()));
        // Time to turn round.
        self.wait(start - 20.0);
        while self.now() < start - 1e-6 {
            self.tick(1.0);
        }
        let off = self.nose().angle_between(way);
        assert!(off < 0.05, "it points the way: {off}");
        let seen = self.seen();
        let mu = self.mu(seen.body);
        let (place, velocity) = propagate(mu, seen.place, seen.velocity, at - self.now());
        let goal = velocity + gain;
        loop {
            let seen = self.seen();
            let left = propagate(mu, place, goal, self.now() - at).1 - seen.velocity;
            if left.dot(way) <= 0.0 {
                break;
            }
            if self.load() < 1.0 {
                assert_eq!(self.stage, 1, "it ran dry");
                self.split();
            }
            // The last bit gently.
            let step = self.engine().0 / self.mass() * TICK;
            self.power = (left.length() / step).min(1.0);
            if left.length() > 3.0 {
                way = left.normalize();
                self.heading = Some(Heading::Fixed(way.to_array()));
            }
            self.tick(1.0);
        }
        self.power = 0.0;
        self.tick(1.0);
        self.say(&format!("burnt {:.0} m/s in {seconds:.0} s", gain.length()));
    }

    /// Up from the ground, over to the east, until its orbit reaches up to `altitude`; then round, at that height.
    fn ascend(&mut self, altitude: f64, over: f64) {
        self.power = 1.0;
        let ground = self.altitude();
        loop {
            let seen = self.seen();
            let up = seen.place.normalize();
            let east = DVec3::Y.cross(up).normalize();
            let h = (self.altitude() - ground).max(0.0);
            let lean = FRAC_PI_2 * ((h - 20.0).max(0.0) / over).sqrt().min(1.0) * 0.97;
            let way = up * lean.cos() + east * lean.sin();
            self.heading = Some(Heading::Fixed(way.to_array()));
            let conic = self.conic();
            let to_go = altitude + self.radius(seen.body) - conic.apoapsis;
            if to_go <= 0.0 {
                break;
            }
            // Not so hard that it is up before it has leant over.
            let most = 4.0 * self.gravity() * self.mass() / self.engine().0;
            self.power = (to_go / 100.0).clamp(0.05, 1.0).min(most);
            self.tick(1.0);
            if self.load() < 1.0 {
                assert_eq!(self.stage, 1, "it ran dry");
                self.split();
            }
        }
        self.power = 0.0;
        self.say("its orbit is high enough");
        // Out of the air first, which slows it a little.
        while self.altitude() < 2_400.0 && self.seen().body == HOME {
            self.tick(1.0);
        }
        let conic = self.conic();
        let at = self.now() + conic.until_apoapsis().unwrap();
        let seen = self.seen();
        let (place, velocity) = propagate(conic.mu, seen.place, seen.velocity, at - self.now());
        let along = velocity - place * (velocity.dot(place) / place.length_squared());
        let round = along.normalize() * (conic.mu / place.length()).sqrt();
        self.burn(at, round - velocity);
    }

    /// What orbit about `into` a ship gets on that coasts from `seen` on at `from`, and when it gets there; `None` if it
    /// doesn't within `horizon` seconds.
    fn arrival(&self, seen: Seen, from: f64, into: BodyId, horizon: f64) -> Option<(Conic, f64)> {
        let mut sim = Sim::new();
        let start = ShipMotion::at([0.0, 5_000.0, 0.0]);
        let world = sim.world_mut();
        world
            .add_ship(ID, &start, &[ShipBlock::full([0; 3], 1.0)])
            .unwrap();
        let clock = self.sim.clock();
        sim.set_clock(Clock {
            ships: from,
            planets: clock.planets_at(from),
            ..clock
        })
        .unwrap();
        let orbit = Orbit {
            body: seen.body,
            place: seen.place.to_array(),
            velocity: seen.velocity.to_array(),
        };
        sim.put_in_orbit(ID, &orbit, [0.0, 0.0, 0.0, 1.0], [0.0; 3])
            .unwrap();
        while sim.clock().ships < from + horizon {
            sim.advance(1, 600.0).unwrap();
            let now = sim.orbiting(ID).unwrap();
            if now.orbit.body == into {
                let mu = self.mu(into);
                let conic = Conic::of(mu, now.orbit.place.into(), now.orbit.velocity.into());
                return Some((conic, sim.clock().ships));
            }
        }
        None
    }

    /// Finds when, on this orbit, `gain` m/s along the way takes the ship to `into` so that its lowest point there is
    /// `radius` from the middle; and the change of speed.
    fn find(&self, into: BodyId, radius: f64, gains: &[f64], horizon: f64) -> (f64, DVec3) {
        let seen = self.seen();
        let mu = self.mu(seen.body);
        let period = self.conic().period();
        let low = |after: f64, gain: f64| {
            let (place, velocity) = propagate(mu, seen.place, seen.velocity, after);
            let velocity = velocity + velocity.normalize() * gain;
            let then = Seen {
                place,
                velocity,
                ..seen
            };
            let (conic, _) = self.arrival(then, self.now() + after, into, horizon)?;
            Some(conic.periapsis)
        };
        let steps = 72;
        let time = |i: u32| 60.0 + period * f64::from(i) / f64::from(steps);
        for &gain in gains {
            let lows: Vec<Option<f64>> = (0..=steps).map(|i| low(time(i), gain)).collect();
            for i in 0..steps {
                let (Some(a), Some(b)) = (lows[i as usize], lows[i as usize + 1]) else {
                    continue;
                };
                if (a - radius) * (b - radius) > 0.0 {
                    continue;
                }
                // Between the two.
                let (mut from, mut to) = (time(i), time(i + 1));
                for _ in 0..12 {
                    let middle = (from + to) / 2.0;
                    match low(middle, gain) {
                        Some(m) if (m - radius) * (a - radius) > 0.0 => from = middle,
                        Some(_) => to = middle,
                        None => break,
                    }
                }
                let after = (from + to) / 2.0;
                let velocity = propagate(mu, seen.place, seen.velocity, after).1;
                return (self.now() + after, velocity.normalize() * gain);
            }
        }
        panic!("no way there");
    }

    /// Corrects the course by a little so that the lowest point at `into` is `radius` from its middle.
    fn correct(&mut self, into: BodyId, radius: f64, horizon: f64) {
        let at = self.now() + 40.0;
        let seen = self.seen();
        let mu = self.mu(seen.body);
        let (place, velocity) = propagate(mu, seen.place, seen.velocity, at - self.now());
        let along = velocity.normalize();
        let aside = place.cross(velocity).normalize().cross(along);
        let off = |gain: DVec3| {
            let then = Seen {
                body: seen.body,
                place,
                velocity: velocity + gain,
            };
            if seen.body == into {
                return Some(Conic::of(mu, place, then.velocity).periapsis - radius);
            }
            let (conic, _) = self.arrival(then, at, into, horizon)?;
            Some(conic.periapsis - radius)
        };
        let mut best = (f64::INFINITY, DVec3::ZERO);
        for i in -40..=40 {
            for way in [along, aside] {
                let gain = way * f64::from(i) * 0.25;
                if let Some(off) = off(gain) {
                    let cost = off.abs() + 20.0 * gain.length();
                    if cost < best.0 {
                        best = (cost, gain);
                    }
                }
            }
        }
        if best.1.length() > 0.2 {
            self.burn(at, best.1);
        }
    }

    /// Down on the engine, which begins as late as it safely can; how fast it is when it gets there.
    fn land(&mut self) -> f64 {
        self.heading = Some(Heading::Retrograde);
        self.legs = true;
        self.worst = 0.0;
        // The legs reach 2.3 m below the engines.
        let engines = self.at_work().expect("it has engines").from;
        let feet = self.sim.world().ship_mass(ID).unwrap().center[1] - f64::from(engines) + 2.3;
        let gravity = self.gravity();
        let mut braking = false;
        let mut still = 0;
        while self.sim.is_orbiting(ID) {
            self.tick(1.0);
        }
        let touch = loop {
            self.tick(1.0);
            assert!(!self.sim.is_orbiting(ID), "it went up again");
            let motion = self.sim.world().ship(ID).unwrap().motion;
            let velocity = vec(motion.linvel);
            let at = self.center();
            let (ground, wet) = self.ground(at);
            let height = at.y - feet - f64::from(ground);
            let most = self.engine().0 / self.mass();
            let speed = velocity.length();
            // On a slope a leg is down before the middle is.
            still = if speed < 0.3 { still + 1 } else { 0 };
            if height < 0.6 && (wet || speed < 2.0) || still > 10 {
                break speed;
            }
            assert!(self.load() > 1.0, "it ran dry at {height} m");
            if speed > 6.0 && height > 6.0 {
                let sinking = (-velocity.y).max(0.1) / speed;
                let path = (height - 5.0).max(1.0) / sinking;
                let wanted = speed * speed / (2.0 * path) + gravity * sinking;
                braking |= wanted > 0.6 * most;
                self.heading = Some(Heading::Retrograde);
                self.power = if braking {
                    (wanted / most).clamp(0.0, 1.0)
                } else {
                    0.0
                };
            } else {
                // The last metres straight down, leaning against what is left of the way along.
                braking = true;
                let wanted = -(0.15 * height).clamp(1.0, 5.0);
                let up = gravity + 1.5 * (wanted - velocity.y);
                let aside = DVec3::new(velocity.x, 0.0, velocity.z) * -0.5;
                let push = DVec3::Y * up.max(0.3) + aside.clamp_length_max(0.3 * gravity);
                let (planet, p) = self.sim.reference().planet_at(at).unwrap();
                let way = planet.attitude(p, self.sim.clock()) * push.normalize();
                self.heading = Some(Heading::Fixed(way.to_array()));
                self.power = (push.length() / most).clamp(0.0, 1.0);
            }
        };
        self.power = 0.0;
        self.heading = None;
        self.say(&format!("down at {touch:.1} m/s"));
        for _ in 0..30 * 20 {
            self.tick(1.0);
        }
        touch
    }

    /// Through the air on its heat shield, then on its parachutes; how fast it is when it is down.
    fn come_down(&mut self) -> f64 {
        let mut hit = None;
        for _ in 0..600 * 20 {
            self.tick(1.0);
            if self.sim.is_orbiting(ID) {
                continue;
            }
            let speed = vec(self.sim.world().ship(ID).unwrap().motion.linvel).length();
            if !self.chutes && self.altitude() < 700.0 && speed < 220.0 {
                self.say(&format!("chutes out at {speed:.0} m/s"));
                self.chutes = true;
            }
            let at = self.center();
            if at.y - f64::from(self.ground(at).0) < 4.0 && hit.is_none() {
                hit = Some((speed, self.now()));
                self.say(&format!("down at {speed:.1} m/s, {:.0} m/s²", self.worst));
                self.worst = 0.0;
            }
            if hit.is_some_and(|(_, at)| self.now() > at + 20.0) {
                break;
            }
            assert!(hit.is_some() || self.worst < 60.0, "{} m/s²", self.worst);
        }
        hit.expect("it came down").0
    }

    fn upright(&self) -> f64 {
        let motion = self.sim.world().ship(ID).unwrap().motion;
        (glam::DQuat::from_array(motion.rotation) * DVec3::Y).y
    }
}

/// How a mission is flown that isn't the same for every rocket.
struct Plan {
    /// How far it has leant over when it is this high, in metres.
    over: f64,
    /// The lowest point of its way home, over the ground, in metres.
    entry: f64,
    /// How much it slows down with its engines before it meets the air, in m/s.
    brake: f64,
}

#[test]
fn to_the_moon_and_home_again() {
    fly(
        Rocket::slim(),
        Plan {
            over: 1_800.0,
            entry: 500.0,
            brake: 0.0,
        },
    );
}

/// 49 blocks a layer, and so heavy that it hardly leaves the ground.
#[test]
fn a_heavy_rocket_gets_there_too() {
    fly(
        Rocket::heavy(),
        Plan {
            over: 1_800.0,
            entry: 500.0,
            brake: 0.0,
        },
    );
}

/// Nothing is dropped, and nothing but its engines slows it down.
#[test]
fn one_without_stages_gets_there_too() {
    fly(
        Rocket::whole(),
        Plan {
            over: 1_800.0,
            entry: 500.0,
            brake: 120.0,
        },
    );
}

fn fly(rocket: Rocket, plan: Plan) {
    let mut pilot = Pilot::new(rocket);
    let wide = f64::from(pilot.rocket.wide);

    // On land, near the equator, where the ground is even.
    let home = pilot.sim.reference().planets[0];
    let level = |x: f64, z: f64| {
        let face = Face::E1;
        home.level(SurfacePoint { face, x, y: 0.0, z })
    };
    let pad = (0..4_000)
        .map(|i| level(1_000.0 + 3.0 * f64::from(i), 8_192.0))
        .find(|at| {
            let spots = [-wide, 0.0, wide].map(|d| pilot.ground(*at + DVec3::new(d, 0.0, d)));
            spots.iter().all(|s| !s.1 && s.0 == spots[0].0)
        })
        .expect("there is land");
    let start = pad + DVec3::Y * (f64::from(pilot.ground(pad).0) - pad.y);
    let world = pilot.sim.world_mut();
    world
        .add_ship(ID, &ShipMotion::at(start.to_array()), &pilot.rocket.blocks)
        .unwrap();
    world.set_ship_tanks(ID, &pilot.rocket.tanks).unwrap();
    pilot.sim.set_over_planet(ID, true).unwrap();
    for _ in 0..100 {
        pilot.tick(1.0);
    }
    assert!(pilot.upright() > 0.999, "it stands on its pad");
    let full = pilot.mass();
    pilot.say("on the pad");

    // Into orbit.
    pilot.worst = 0.0;
    pilot.ascend(2_970.0, plan.over);
    pilot.say(&format!(
        "hot to {:.0} K, {:.2}",
        pilot.hottest, pilot.strain
    ));
    assert!(pilot.strain < 0.5, "{} on the way up", pilot.strain);
    assert!(pilot.worst < 40.0, "{} m/s²", pilot.worst);
    let conic = pilot.conic();
    let radius = pilot.radius(HOME);
    assert!(conic.periapsis > radius + 2_500.0, "{conic:?}");
    let last = pilot.rocket.stages.len() as u32;
    assert!(pilot.rocket.wide > 3 || pilot.stage == last);

    // To the moon.
    let low = pilot.radius(MOON) + 1_000.0;
    let (at, gain) = pilot.find(MOON, low, &[78.0, 80.0, 82.0, 85.0], 1_500.0);
    pilot.burn(at, gain);
    pilot.wait(pilot.now() + 100.0);
    pilot.correct(MOON, low, 1_500.0);
    while pilot.stage < last {
        pilot.split(); // what was still in it got it here
    }
    while pilot.seen().body == HOME {
        pilot.wait(pilot.now() + 10.0);
    }
    pilot.say("at the moon");
    let conic = pilot.conic();
    let at = pilot.now() + conic.until_periapsis().unwrap();
    let seen = pilot.seen();
    let (place, velocity) = propagate(conic.mu, seen.place, seen.velocity, at - pilot.now());
    let round = velocity.normalize() * (conic.mu / place.length()).sqrt();
    pilot.burn(at, round - velocity);
    let conic = pilot.conic();
    assert!(conic.apoapsis < low + 500.0 && conic.periapsis > low - 500.0);

    // Down.
    let seen = pilot.seen();
    let (r, v) = (seen.place.length(), seen.velocity.length());
    let to = pilot.radius(MOON) - 300.0;
    let slower = (2.0 * conic.mu * (1.0 / r - 1.0 / (r + to))).sqrt();
    let at = pilot.now() + 60.0;
    let there = propagate(conic.mu, seen.place, seen.velocity, 60.0).1;
    pilot.burn(at, there.normalize() * (slower - v));
    pilot.land();
    let state = pilot.sim.world().ship(ID).unwrap();
    assert!(pilot.upright() > 0.9, "it stands: {state:?}");
    let speed = vec(state.motion.linvel).length();
    assert!(speed < 0.05, "it stands still: {state:?}");
    assert_eq!(pilot.seen().body, MOON);
    pilot.say("on the moon");
    assert!(pilot.worst < 60.0, "{} m/s²", pilot.worst);

    // And home.
    pilot.legs = false;
    pilot.ascend(900.0, 400.0);
    let entry = radius + plan.entry;
    let gains: Vec<f64> = (0..20).map(|i| 24.0 + 2.0 * f64::from(i)).collect();
    let (at, gain) = pilot.find(HOME, entry, &gains, 1_500.0);
    pilot.burn(at, gain);
    while pilot.seen().body == MOON {
        pilot.wait(pilot.now() + 10.0);
    }
    pilot.say("homewards");
    pilot.correct(HOME, entry, 0.0);
    let conic = pilot.conic();
    let at = pilot.now() + conic.until_radius(radius + 3_500.0, false).unwrap();
    if plan.brake > 0.0 {
        let conic = pilot.conic();
        let seen = pilot.seen();
        let there = propagate(conic.mu, seen.place, seen.velocity, at - pilot.now()).1;
        pilot.burn(at, there.normalize() * -plan.brake);
    } else {
        pilot.wait(at);
        pilot.split();
    }
    pilot.heading = Some(Heading::Retrograde);
    pilot.worst = 0.0;
    (pilot.hottest, pilot.strain) = (0.0, 0.0);
    let speed = if pilot.rocket.chutes > 0 {
        pilot.come_down()
    } else {
        pilot.land()
    };
    pilot.say(&format!(
        "home: {:.0} K, {:.2} of what the worst stands, {:.0} m/s² on touchdown; {:.0} t at the start",
        pilot.hottest,
        pilot.strain,
        pilot.worst,
        full / 1_000.0
    ));
    assert_eq!(pilot.seen().body, HOME);
    assert!(speed < 8.0, "{speed} m/s");
    // Plating alone would burn.
    let hot = pilot.hottest;
    assert!(
        plan.brake > 0.0 || (1_600.0..2_600.0).contains(&hot),
        "{hot} K"
    );
    assert!(pilot.strain < 0.9, "{} of what it stands", pilot.strain);
    let rest = vec(pilot.sim.world().ship(ID).unwrap().motion.linvel).length();
    assert!(rest < 1.0, "{rest}");
}
