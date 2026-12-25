//! What a ship has to fly with (M5a): engines and their tanks, gas jets, wings, parachutes and legs.

/// The share of oxidizer in what engines burn, by mass. An oxidizer tank and a fuel tank of the same size hold just what
/// burns together: liquid oxygen has 1,141 kg/m³, liquid methane 423.
pub const OXIDIZER_SHARE: f64 = 1_141.0 / (1_141.0 + 423.0);
/// Engines with tanks of this number need none.
pub const ENDLESS: u32 = u32::MAX;

/// An engine that burns what is in its tanks, in the ship's frame.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Engine {
    pub point: [f64; 3],
    /// How it pushes the ship at full power in a vacuum, in newtons.
    pub push: [f64; 3],
    /// The share of that which is left under [`SEA_PRESSURE`](crate::SEA_PRESSURE). Less where the pressure is higher.
    pub dense: f64,
    /// What it burns at full power, in kg/s, whatever the pressure.
    pub flow: f64,
    /// How far it can swivel to steer, in radians.
    pub swivel: f64,
    /// How hard it burns, 0 to 1.
    pub power: f64,
    /// Which tanks it draws from: those with the same number, or [`ENDLESS`].
    pub tanks: u32,
}

/// Gas jets that push the ship whichever way is wanted, a little.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Jet {
    pub point: [f64; 3],
    /// The most they push with, in newtons.
    pub push: f64,
    /// What they burn at that, in kg/s.
    pub flow: f64,
    pub tanks: u32,
}

/// A thin plate that air flows past: a wing, or a control surface.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Surface {
    pub point: [f64; 3],
    /// Across the plate, a unit vector.
    pub normal: [f64; 3],
    /// In m².
    pub area: f64,
    /// How far it can turn to steer, in radians; 0 for a fixed wing.
    pub turns: f64,
}

/// A parachute that has been let out.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Chute {
    /// Where its lines are fixed to the ship.
    pub point: [f64; 3],
    /// Its area times its drag coefficient, in m², once it is wide open.
    pub area: f64,
    /// The most it pulls with, in newtons: in a fast wind it opens only so far.
    pub most: f64,
}

/// A leg that is out, with a foot or a wheel, on a spring.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Leg {
    /// Where it is fixed to the ship.
    pub point: [f64; 3],
    /// Which way it stands out, a unit vector.
    pub way: [f64; 3],
    /// How far it reaches when nothing pushes it in, in metres, and how much of that it gives way.
    pub length: f64,
    pub stroke: f64,
    /// The most it holds, in newtons.
    pub most: f64,
    /// For a wheel, which way it rolls, a unit vector; zero for a foot.
    pub rolls: [f64; 3],
    /// How hard a wheel is braked, 0 to 1.
    pub brake: f64,
}

/// What a tank holds.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Propellant {
    Fuel,
    Oxidizer,
}

/// A tank that fills a block.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Tank {
    pub pos: [i32; 3],
    pub holds: Propellant,
    /// Engines with this number draw from it.
    pub tanks: u32,
    /// Kilograms that fit in, and that are in.
    pub capacity: f64,
    pub amount: f64,
}

/// All a ship has to fly with, but for its tanks.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Parts {
    pub engines: Vec<Engine>,
    pub jets: Vec<Jet>,
    pub surfaces: Vec<Surface>,
    pub chutes: Vec<Chute>,
    pub legs: Vec<Leg>,
}

fn finite(v: &[f64; 3]) -> bool {
    v.iter().all(|x| x.is_finite())
}

fn amount(v: f64) -> bool {
    v.is_finite() && v >= 0.0
}

fn share(v: f64) -> bool {
    (0.0..=1.0).contains(&v)
}

fn unit(v: &[f64; 3]) -> bool {
    (0.99..=1.01).contains(&v.iter().map(|x| x * x).sum::<f64>())
}

impl Parts {
    /// How many there are.
    pub fn len(&self) -> usize {
        self.engines.len()
            + self.jets.len()
            + self.surfaces.len()
            + self.chutes.len()
            + self.legs.len()
    }

    pub fn is_empty(&self) -> bool {
        self.len() == 0
    }

    pub(crate) fn is_valid(&self) -> bool {
        let angle = |v: f64| (0.0..=1.0).contains(&v);
        self.engines.iter().all(|e| {
            finite(&e.point)
                && finite(&e.push)
                && share(e.dense)
                && amount(e.flow)
                && angle(e.swivel)
                && share(e.power)
        }) && self
            .jets
            .iter()
            .all(|j| finite(&j.point) && amount(j.push) && amount(j.flow))
            && self
                .surfaces
                .iter()
                .all(|s| finite(&s.point) && unit(&s.normal) && amount(s.area) && angle(s.turns))
            && self
                .chutes
                .iter()
                .all(|c| finite(&c.point) && amount(c.area) && amount(c.most))
            && self.legs.iter().all(|l| {
                finite(&l.point)
                    && unit(&l.way)
                    && l.stroke > 0.0
                    && l.stroke <= l.length
                    && l.length <= 16.0
                    && amount(l.most)
                    && (l.rolls == [0.0; 3] || unit(&l.rolls))
                    && share(l.brake)
            })
    }
}

impl Tank {
    pub(crate) fn is_valid(&self) -> bool {
        amount(self.capacity) && (0.0..=self.capacity).contains(&self.amount)
    }
}
