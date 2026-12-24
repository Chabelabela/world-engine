use crate::KeplerOrbit;
use glam::DVec3;
use std::f64::consts::{PI, TAU};
use std::fmt;

/// Seconds the reference system's moon takes around home, and to turn once: 2.4 of home's days.
pub const MOON_MONTH: f64 = 2_880.0;

/// Identifies a body inside one [`CelestialSystem`]. Ids follow insertion
/// order, so a parent's id is always lower than its children's.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct BodyId(pub u32);

impl BodyId {
    pub fn index(self) -> usize {
        self.0 as usize
    }
}

impl fmt::Display for BodyId {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "#{}", self.0)
    }
}

/// How a non-root body moves: on a Keplerian orbit around its parent.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Link {
    pub parent: BodyId,
    pub orbit: KeplerOrbit,
}

/// A star, planet or moon.
#[derive(Clone, Debug, PartialEq)]
pub struct Body {
    pub name: String,
    /// Standard gravitational parameter `G·M`, m^3/s^2.
    pub mu: f64,
    /// Mean radius, metres (1 block = 1 metre).
    pub radius: f64,
    /// `None` only for the root body, which sits at the origin.
    pub link: Option<Link>,
}

/// Why a body could not be added to a [`CelestialSystem`].
#[derive(Clone, Debug, PartialEq)]
pub enum SystemError {
    RootAlreadyExists,
    NoRoot,
    UnknownParent(BodyId),
    InvalidBody { name: String, mu: f64, radius: f64 },
    InvalidOrbit { name: String },
    TooManyBodies,
}

impl fmt::Display for SystemError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::RootAlreadyExists => write!(f, "a system has exactly one root body"),
            Self::NoRoot => write!(f, "add the root body first"),
            Self::UnknownParent(id) => write!(f, "unknown parent body {id}"),
            Self::InvalidBody { name, mu, radius } => {
                write!(f, "invalid body {name}: mu={mu}, radius={radius}")
            }
            Self::InvalidOrbit { name } => write!(f, "invalid orbit for {name}"),
            Self::TooManyBodies => write!(f, "too many bodies"),
        }
    }
}

impl std::error::Error for SystemError {}

/// A hierarchy of bodies on Keplerian rails (patched-conics style).
#[derive(Clone, Debug, Default)]
pub struct CelestialSystem {
    bodies: Vec<Body>,
}

impl CelestialSystem {
    pub fn new() -> Self {
        Self::default()
    }

    /// The reference scale from docs/ROADMAP.md: a home planet whose cube-sphere faces are 16,384 blocks wide (radius
    /// 10,430 m, 1 g), and a moon of 4,096 blocks a face (2,608 m, 1.62 m/s²) that goes round it once in
    /// [`MOON_MONTH`].
    pub fn reference() -> Self {
        // One block is one metre along the equator, so the four equatorial faces span 2πR.
        let radius = |cells: f64| 2.0 * cells / PI;
        let mut system = Self::new();
        let home_radius = radius(16_384.0);
        let home_mu = 9.81 * home_radius * home_radius;
        let home = system
            .add_root("home", home_mu, home_radius)
            .expect("home is valid");
        let moon_radius = radius(4_096.0);
        let orbit = KeplerOrbit {
            // The sun stands towards +X, so it is full (opposite the sun) at the first midnight.
            mean_anomaly_at_epoch: PI - TAU * 900.0 / MOON_MONTH,
            ..KeplerOrbit::circular((home_mu * (MOON_MONTH / TAU).powi(2)).cbrt())
        };
        system
            .add_orbiting(
                "moon",
                1.62 * moon_radius * moon_radius,
                moon_radius,
                home,
                orbit,
            )
            .expect("moon is valid");
        system
    }

    fn check_body(name: &str, mu: f64, radius: f64) -> Result<(), SystemError> {
        if mu.is_finite() && mu > 0.0 && radius.is_finite() && radius > 0.0 {
            Ok(())
        } else {
            Err(SystemError::InvalidBody {
                name: name.to_owned(),
                mu,
                radius,
            })
        }
    }

    pub fn add_root(&mut self, name: &str, mu: f64, radius: f64) -> Result<BodyId, SystemError> {
        if !self.bodies.is_empty() {
            return Err(SystemError::RootAlreadyExists);
        }
        Self::check_body(name, mu, radius)?;
        self.push(Body {
            name: name.to_owned(),
            mu,
            radius,
            link: None,
        })
    }

    pub fn add_orbiting(
        &mut self,
        name: &str,
        mu: f64,
        radius: f64,
        parent: BodyId,
        orbit: KeplerOrbit,
    ) -> Result<BodyId, SystemError> {
        if self.bodies.is_empty() {
            return Err(SystemError::NoRoot);
        }
        if parent.index() >= self.bodies.len() {
            return Err(SystemError::UnknownParent(parent));
        }
        Self::check_body(name, mu, radius)?;
        if !orbit.is_valid() {
            return Err(SystemError::InvalidOrbit {
                name: name.to_owned(),
            });
        }
        self.push(Body {
            name: name.to_owned(),
            mu,
            radius,
            link: Some(Link { parent, orbit }),
        })
    }

    fn push(&mut self, body: Body) -> Result<BodyId, SystemError> {
        let id = u32::try_from(self.bodies.len()).map_err(|_| SystemError::TooManyBodies)?;
        self.bodies.push(body);
        Ok(BodyId(id))
    }

    pub fn len(&self) -> usize {
        self.bodies.len()
    }

    pub fn is_empty(&self) -> bool {
        self.bodies.is_empty()
    }

    pub fn body(&self, id: BodyId) -> Option<&Body> {
        self.bodies.get(id.index())
    }

    /// Position and velocity of `id` relative to its parent at time `t`: at rest at the origin for the root, `None` for
    /// an unknown id.
    pub fn state_about_parent(&self, id: BodyId, t: f64) -> Option<(DVec3, DVec3)> {
        Some(match self.body(id)?.link {
            Some(link) => link.orbit.state_at(self.bodies[link.parent.index()].mu, t),
            None => (DVec3::ZERO, DVec3::ZERO),
        })
    }

    /// How far from `id` its own pull counts for more than its parent's (Laplace): beyond, things orbit the parent.
    /// Infinite for the root, `None` for an unknown id.
    pub fn sphere_of_influence(&self, id: BodyId) -> Option<f64> {
        let body = self.body(id)?;
        Some(match body.link {
            Some(link) => {
                let parent = &self.bodies[link.parent.index()];
                link.orbit.semi_major_axis * (body.mu / parent.mu).powf(0.4)
            }
            None => f64::INFINITY,
        })
    }

    /// The ids of all bodies, parents before their children.
    pub fn ids(&self) -> impl Iterator<Item = BodyId> + use<> {
        (0..self.bodies.len() as u32).map(BodyId)
    }

    /// Position of `id` relative to the root body at time `t`, or `None` for
    /// an unknown id.
    pub fn position_at(&self, id: BodyId, t: f64) -> Option<DVec3> {
        let mut body = self.body(id)?;
        let mut position = DVec3::ZERO;
        while let Some(link) = body.link {
            let parent = &self.bodies[link.parent.index()];
            position += link.orbit.position_at(parent.mu, t);
            body = parent;
        }
        Some(position)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const HOME: BodyId = BodyId(0);
    const MOON: BodyId = BodyId(1);

    #[test]
    fn there_is_home_and_a_moon() {
        let system = CelestialSystem::reference();
        assert_eq!(system.len(), 2);
        assert_eq!(system.body(HOME).unwrap().name, "home");
        let moon = system.body(MOON).unwrap();
        assert_eq!(moon.name, "moon");
        assert_eq!(moon.link.unwrap().parent, HOME);
    }

    #[test]
    fn root_stays_at_origin() {
        let system = CelestialSystem::reference();
        assert_eq!(system.position_at(HOME, 12_345.0), Some(DVec3::ZERO));
    }

    #[test]
    fn the_moon_goes_round_in_its_month_and_is_full_at_the_first_midnight() {
        let system = CelestialSystem::reference();
        let orbit = system.body(MOON).unwrap().link.unwrap().orbit;
        let period = orbit.period(system.body(HOME).unwrap().mu);
        assert!((period - MOON_MONTH).abs() < 1e-6, "period {period}");
        for i in 0..10 {
            let d = system.position_at(MOON, f64::from(i) * 300.0).unwrap();
            assert!((d.length() - 60_752.0).abs() < 1.0, "distance {d}");
        }
        let full = system.position_at(MOON, 900.0).unwrap().normalize();
        assert!((full - DVec3::NEG_X).length() < 1e-9, "{full}");
    }

    #[test]
    fn the_moon_has_a_sphere_of_influence_of_its_own() {
        let system = CelestialSystem::reference();
        assert_eq!(system.sphere_of_influence(HOME), Some(f64::INFINITY));
        let moon = system.sphere_of_influence(MOON).unwrap();
        assert!((moon - 9_750.0).abs() < 10.0, "{moon}");
        assert_eq!(system.sphere_of_influence(BodyId(7)), None);
    }

    #[test]
    fn unknown_ids_have_no_body_or_position() {
        let system = CelestialSystem::reference();
        assert!(system.body(BodyId(7)).is_none());
        assert!(system.position_at(BodyId(7), 0.0).is_none());
    }

    #[test]
    fn three_level_hierarchy_sums_positions() {
        let mut system = CelestialSystem::new();
        let star = system.add_root("star", 1.0e12, 50_000.0).unwrap();
        let planet = system
            .add_orbiting(
                "planet",
                1.0e9,
                10_000.0,
                star,
                KeplerOrbit::circular(1.0e6),
            )
            .unwrap();
        let moon = system
            .add_orbiting(
                "moon",
                1.0e7,
                2_000.0,
                planet,
                KeplerOrbit::circular(40_000.0),
            )
            .unwrap();
        let t = 1_234.0;
        let expected = KeplerOrbit::circular(1.0e6).position_at(1.0e12, t)
            + KeplerOrbit::circular(40_000.0).position_at(1.0e9, t);
        assert!((system.position_at(moon, t).unwrap() - expected).length() < 1e-6);
    }

    #[test]
    fn rejects_bad_construction() {
        let mut system = CelestialSystem::new();
        let circular = KeplerOrbit::circular(10.0);
        assert_eq!(
            system.add_orbiting("early", 1.0, 1.0, HOME, circular),
            Err(SystemError::NoRoot)
        );
        assert!(matches!(
            system.add_root("bad", -1.0, 1.0),
            Err(SystemError::InvalidBody { .. })
        ));
        let home = system.add_root("home", 1.0, 1.0).unwrap();
        assert_eq!(
            system.add_root("second", 1.0, 1.0),
            Err(SystemError::RootAlreadyExists)
        );
        assert_eq!(
            system.add_orbiting("lost", 1.0, 1.0, BodyId(7), circular),
            Err(SystemError::UnknownParent(BodyId(7)))
        );
        let eccentric = KeplerOrbit {
            eccentricity: 1.5,
            ..circular
        };
        assert_eq!(
            system.add_orbiting("bad", 1.0, 1.0, home, eccentric),
            Err(SystemError::InvalidOrbit {
                name: "bad".to_owned()
            })
        );
        assert_eq!(system.len(), 1, "failed adds must not change the system");
    }

    #[test]
    fn errors_have_readable_messages() {
        assert_eq!(
            SystemError::UnknownParent(BodyId(7)).to_string(),
            "unknown parent body #7"
        );
        assert_eq!(
            SystemError::RootAlreadyExists.to_string(),
            "a system has exactly one root body"
        );
    }
}
