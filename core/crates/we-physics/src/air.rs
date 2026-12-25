//! The air around a ship (M5a), and what it does to the ship's skin.
//!
//! The skin is that of [`Hull`](crate::hull::Hull), in patches with smoothed directions, and air pushes on it by the
//! same law as water: a face that moves into it is pushed back with the square of the cosine it meets it at, one that
//! moves away from it is sucked back a little. So a pointed nose has a tenth of a flat one's drag.

use crate::hull::Skin;
use crate::six::Six;
use rapier3d_f64::prelude::Vector;

/// The pressure at which engines give what they give at sea level, in pascals: the home planet's.
pub const SEA_PRESSURE: f64 = 304_000.0;
/// How hard air pushes back on skin that moves into it, and pulls on skin that moves away, as shares of ½ρv².
const PUSH: f64 = 1.2;
const PULL: f64 = 0.25;
/// How hard it holds skin that slides along it. Ships of blocks are rough.
const SLIDE: f64 = 0.008;

/// The air where a ship is.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Air {
    /// kg/m³; 0 where there is none.
    pub density: f64,
    /// Pascals.
    pub pressure: f64,
    /// Kelvin.
    pub temperature: f64,
    /// How it moves in the world's frame, in m/s.
    pub wind: [f64; 3],
}

impl Air {
    /// No air.
    pub const NONE: Self = Self {
        density: 0.0,
        pressure: 0.0,
        temperature: 0.0,
        wind: [0.0; 3],
    };

    pub(crate) fn is_valid(&self) -> bool {
        let amount = |v: f64| v.is_finite() && v >= 0.0;
        amount(self.density)
            && amount(self.pressure)
            && amount(self.temperature)
            && self.wind.iter().all(|v| v.is_finite())
    }
}

/// A patch of skin as air meets it.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Panel {
    center: Vector,
    normal: Vector,
    size: [f64; 3],
    area: f64,
    /// How much of it nothing of the ship stands in front of.
    open: f64,
}

impl Panel {
    pub fn of(skin: &Skin) -> Self {
        let v = |a: [f64; 3]| Vector::new(a[0], a[1], a[2]);
        Self {
            center: v(skin.center),
            normal: v(skin.normal),
            size: skin.size,
            area: skin.area,
            open: skin.open,
        }
    }

    /// Adds how air of `density` slows this patch of a ship that moves at `flow` through it and turns at `spin`, about
    /// its centre of mass `middle`. All in the ship's frame.
    fn resist(&self, density: f64, flow: Vector, spin: Vector, middle: Vector, drag: &mut Six) {
        let arm = self.center - middle;
        let v = flow + spin.cross(arm);
        let out = v.dot(self.normal);
        let along = (v - self.normal * out).length();
        let k = density / 2.0 * self.area;
        // The patch's edges move faster than its middle when it turns.
        let turning = spin.length() * self.size[0].max(self.size[1]).max(self.size[2]) / 4.0;
        let share = if out > 0.0 { PUSH * self.open } else { PULL };
        let slow = k * share * (out.abs() + turning);
        drag.along(self.normal, arm, slow);
        drag.point(arm, k * SLIDE * along);
    }
}

/// How air of `density` slows a ship with these `panels` that moves at `flow` through it: force and torque against its
/// motion, for each m/s and rad/s of it. All in the ship's frame, `middle` being its centre of mass.
pub(crate) fn resistance(
    panels: &[Panel],
    density: f64,
    flow: Vector,
    spin: Vector,
    middle: Vector,
) -> Six {
    let mut drag = Six::ZERO;
    for panel in panels {
        panel.resist(density, flow, spin, middle, &mut drag);
    }
    drag
}
