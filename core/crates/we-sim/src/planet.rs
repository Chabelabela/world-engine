use crate::atmosphere::Atmosphere;
use crate::clock::Clock;
use glam::{DMat3, DQuat, DVec3};
use std::f64::consts::{PI, TAU};
use we_frames::{CubeSphere, PlanetLayout, Spin, SurfacePoint};
use we_orbit::{BodyId, CelestialSystem, MOON_MONTH};

/// Block y of every planet's datum.
pub const SEA_LEVEL: f64 = 63.0;
/// How far outside its planet's net a ship may be and still be on it: seams are crossed a little past the edge.
const PAST_THE_EDGE: f64 = 256.0;
/// Speeds in m/s: things slower than the first don't feel the planet's spin pull them outwards, and faster than the
/// second they feel all of it.
const CALM: f64 = 20.0;
const FAST: f64 = 60.0;

/// A body with a surface in the level.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Planet {
    pub body: BodyId,
    /// Its gravitational parameter, m³/s².
    pub mu: f64,
    pub sphere: CubeSphere,
    pub spin: Spin,
    pub layout: PlanetLayout,
    /// `None` for a body without air.
    pub atmosphere: Option<Atmosphere>,
}

impl Planet {
    /// The point of the surface frame at level coordinates `at`, if it is on or over this planet.
    pub fn point(&self, at: DVec3) -> Option<SurfacePoint> {
        let (face, x, z) = self.layout.near_level(at.x, at.z, PAST_THE_EDGE)?;
        let y = at.y - SEA_LEVEL;
        (y > -self.sphere.radius() / 2.0).then_some(SurfacePoint { face, x, y, z })
    }

    /// The level coordinates of a point of the surface frame.
    pub fn level(&self, p: SurfacePoint) -> DVec3 {
        let (x, z) = self.layout.to_level(p.face, p.x, p.z);
        DVec3::new(x, p.y + SEA_LEVEL, z)
    }

    /// How it moves under something at `place` (along axes that don't turn): its ground, or the air above it.
    pub fn moves(&self, place: DVec3, clock: Clock) -> DVec3 {
        let turn = self.spin.rotation_at(clock.planets);
        (turn * self.turning(clock)).cross(place)
    }

    /// How fast it turns, against the ships' clock.
    fn turning(&self, clock: Clock) -> DVec3 {
        self.spin.angular_velocity() * clock.pace
    }

    /// The rotation that turns the level's axes at `p` into axes that don't turn, now.
    pub fn attitude(&self, p: SurfacePoint, clock: Clock) -> DQuat {
        self.spin.rotation_at(clock.planets) * DQuat::from_mat3(&self.sphere.axes(p))
    }

    /// Place and velocity about the planet's centre, along axes that don't turn, of something at `p` that moves at
    /// `velocity` in the level.
    pub fn to_space(&self, p: SurfacePoint, velocity: DVec3, clock: Clock) -> (DVec3, DVec3) {
        let place = self.sphere.to_body(p);
        let velocity = self.sphere.velocity_to_body(p, velocity) + self.turning(clock).cross(place);
        let turn = self.spin.rotation_at(clock.planets);
        (turn * place, turn * velocity)
    }

    /// The other way round: the point of the surface frame, and the velocity in the level. `None` at the very centre.
    pub fn to_ground(
        &self,
        place: DVec3,
        velocity: DVec3,
        clock: Clock,
    ) -> Option<(SurfacePoint, DVec3)> {
        let turn = self.spin.rotation_at(clock.planets).inverse();
        let place = turn * place;
        let velocity = turn * velocity - self.turning(clock).cross(place);
        let p = self.sphere.to_surface(place)?;
        Some((p, self.sphere.velocity_to_surface(p, velocity)))
    }

    /// How many times as fast as in the level something really is that is at `p` and moves at `velocity` there: the
    /// higher up, the wider apart the grid's lines are.
    pub fn stretch(&self, p: SurfacePoint, velocity: DVec3) -> f64 {
        let speed = velocity.length();
        if speed < 1e-6 {
            return 1.0;
        }
        self.sphere.velocity_to_body(p, velocity).length() / speed
    }

    /// How something falls that is at `p` and moves at `velocity` in the level: its gravity in m/s², downwards, and
    /// what comes to that because the level's grid is bent and turns with the planet.
    ///
    /// The planet's spin also pulls outwards on what stands still, and between the equator and the poles sideways: boats
    /// would drift. So that pull comes in only as things get faster, from [`CALM`] to [`FAST`].
    pub fn fall(&self, p: SurfacePoint, velocity: DVec3, clock: Clock) -> (f64, DVec3) {
        let gravity = self.mu / (self.sphere.radius() + p.y).powi(2);
        if velocity == DVec3::ZERO {
            return (gravity, DVec3::ZERO);
        }
        // Its velocity seen from the centre changes by gravity and the frame's turning, and because the grid's axes
        // change on the way: J a = g − 2ω×Jv − (dJ/dt) v. That is a in the grid's terms.
        let columns = |after: f64| {
            let [a, b, c] = self.sphere.jacobian(SurfacePoint {
                x: p.x + velocity.x * after,
                y: p.y + velocity.y * after,
                z: p.z + velocity.z * after,
                ..p
            });
            DMat3::from_cols(a, b, c)
        };
        let step = 1e-3;
        let now = columns(0.0);
        let bend = (columns(step) * velocity - columns(-step) * velocity) / (2.0 * step);
        let turning = self.turning(clock);
        let outwards = turning.cross(self.sphere.to_body(p)).cross(turning);
        let share = ((velocity.length() - CALM) / (FAST - CALM)).clamp(0.0, 1.0);
        let pull = outwards * share - 2.0 * turning.cross(now * velocity) - bend;
        (gravity, now.inverse() * pull)
    }
}

/// The home planet, its moon, and where their faces are in the universe level: as `Planets.java` has them.
#[derive(Clone, Debug)]
pub struct Reference {
    pub system: CelestialSystem,
    pub planets: Vec<Planet>,
}

impl Reference {
    pub fn new() -> Self {
        let system = CelestialSystem::reference();
        let planet = |index: u32, cells: u32, x: i64, z: i64, day: f64, phase: f64| {
            let body = BodyId(index);
            let sphere = CubeSphere::new(cells);
            Planet {
                body,
                mu: system.body(body).expect("it is there").mu,
                sphere,
                spin: Spin {
                    sidereal_period: day,
                    phase_at_epoch: phase,
                },
                layout: PlanetLayout::new(x, z, sphere),
                atmosphere: (index == 0).then_some(Atmosphere::HOME),
            }
        };
        let moon = system.body(BodyId(1)).expect("there is a moon");
        let month = moon.link.expect("it goes round home").orbit;
        let planets = vec![
            // The sun stands towards +X. The day clock is the time at the middle of face E1, where it rises at 0.
            planet(0, 16_384, -24_576, -8_192, 1_200.0, PI),
            // Always the same side to home: the middle of E1 has it overhead.
            planet(
                1,
                4_096,
                100_000,
                -2_048,
                MOON_MONTH,
                (month.mean_anomaly_at_epoch + PI / 2.0).rem_euclid(TAU),
            ),
        ];
        Self { system, planets }
    }

    /// The planet whose surface is at level coordinates `at`, and the point of it.
    pub fn planet_at(&self, at: DVec3) -> Option<(&Planet, SurfacePoint)> {
        self.planets
            .iter()
            .find_map(|planet| Some((planet, planet.point(at)?)))
    }

    /// The surface of `body`, if it has one.
    pub fn planet_of(&self, body: BodyId) -> Option<&Planet> {
        self.planets.iter().find(|planet| planet.body == body)
    }
}

impl Default for Reference {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use we_frames::Face;
    use we_orbit::propagate;

    const NOON: f64 = 300.0;

    fn middle(face: Face, planet: &Planet) -> SurfacePoint {
        let half = f64::from(planet.sphere.cells()) / 2.0;
        SurfacePoint {
            face,
            x: half,
            y: 0.0,
            z: half,
        }
    }

    fn up(planet: &Planet, face: Face, planets: f64) -> DVec3 {
        let clock = Clock {
            planets,
            ..Clock::START
        };
        planet.attitude(middle(face, planet), clock) * DVec3::Y
    }

    #[test]
    fn it_is_noon_where_the_day_clock_says_so() {
        let reference = Reference::new();
        let home = &reference.planets[0];
        assert!((up(home, Face::E1, NOON) - DVec3::X).length() < 1e-9);
        // A quarter of a day later, a quarter further west.
        assert!((up(home, Face::E0, NOON + 300.0) - DVec3::X).length() < 1e-9);
        // At sunrise the sun is on the eastern horizon.
        let clock = Clock::START;
        let east = home.attitude(middle(Face::E1, home), clock) * DVec3::X;
        assert!((east - DVec3::X).length() < 1e-9, "{east}");
    }

    #[test]
    fn the_moon_always_shows_the_same_side() {
        let reference = Reference::new();
        for t in [0.0, 700.0, 5_000.0, 1.0e6] {
            let moon = reference.system.position_at(BodyId(1), t).unwrap();
            let near = up(&reference.planets[1], Face::E1, t);
            assert!((near + moon.normalize()).length() < 1e-6, "{t}: {near}");
        }
    }

    #[test]
    fn there_and_back_is_the_same_place_and_speed() {
        let reference = Reference::new();
        for pace in [0.0, 1.0] {
            let clock = Clock {
                ships: 5.0,
                planets: 4_321.0,
                pace,
            };
            for planet in &reference.planets {
                for face in Face::ALL {
                    let p = SurfacePoint {
                        x: 100.0,
                        y: 1_500.0,
                        ..middle(face, planet)
                    };
                    let v = DVec3::new(150.0, 20.0, -90.0);
                    assert_eq!(planet.point(planet.level(p)), Some(p));
                    let (place, velocity) = planet.to_space(p, v, clock);
                    let (q, w) = planet.to_ground(place, velocity, clock).unwrap();
                    assert_eq!(q.face, face);
                    let off = DVec3::new(q.x - p.x, q.y - p.y, q.z - p.z);
                    assert!(off.length() < 1e-6 && (w - v).length() < 1e-8, "{off} {w}");
                }
            }
        }
    }

    #[test]
    fn what_falls_in_the_level_falls_as_in_space() {
        // Flown over the level step by step, against the exact orbit.
        let reference = Reference::new();
        let home = &reference.planets[0];
        let starts = [
            (Face::E1, 9_000.0, 8_000.0, DVec3::new(200.0, 30.0, 60.0)),
            (
                Face::North,
                2_000.0,
                3_000.0,
                DVec3::new(-90.0, 0.0, -250.0),
            ),
            (Face::E1, 9_000.0, 14_000.0, DVec3::new(3.0, 90.0, 70.0)),
        ];
        for (face, x, z, v) in starts {
            for pace in [0.0, 1.0] {
                let clock = Clock {
                    pace,
                    ..Clock::START
                };
                let mut p = SurfacePoint {
                    face,
                    x,
                    y: 1_400.0,
                    z,
                };
                let mut w = v;
                let (r0, v0) = home.to_space(p, v, clock);
                let h = 1.0 / 60.0;
                let steps = 600;
                for _ in 0..steps {
                    // The midpoint method, so that the steps are not what is tested.
                    let acceleration = |p: SurfacePoint, w: DVec3| {
                        let (gravity, pull) = home.fall(p, w, clock);
                        pull + DVec3::NEG_Y * gravity
                    };
                    let after = |v: DVec3, h: f64| SurfacePoint {
                        x: p.x + v.x * h,
                        y: p.y + v.y * h,
                        z: p.z + v.z * h,
                        ..p
                    };
                    let half = w + acceleration(p, w) * (h / 2.0);
                    w += acceleration(after(w, h / 2.0), half) * h;
                    p = after(half, h);
                }
                let seconds = f64::from(steps) * h;
                let (r, u) = propagate(home.mu, r0, v0, seconds);
                let (a, b) = home.to_space(p, w, clock.after(seconds));
                assert!((a - r).length() < 0.02, "{v} {pace}: {}", (a - r).length());
                assert!((b - u).length() < 0.005, "{v} {pace}: {}", (b - u).length());
            }
        }
    }

    #[test]
    fn a_planet_that_turns_adds_its_coriolis_pull() {
        let reference = Reference::new();
        let home = &reference.planets[0];
        let p = middle(Face::E1, home);
        // Eastwards on the equator, faster than the ground: lighter by (v + ωR)²/R.
        let (gravity, pull) = home.fall(p, DVec3::X * 100.0, Clock::START);
        assert!((gravity - 9.81).abs() < 1e-9);
        let radius = home.sphere.radius();
        let expected = (100.0 + TAU / 1_200.0 * radius).powi(2) / radius;
        assert!(
            (pull - DVec3::Y * expected).length() < 1e-4,
            "{pull} {expected}"
        );
        assert_eq!(home.fall(p, DVec3::ZERO, Clock::START).1, DVec3::ZERO);
    }
}
