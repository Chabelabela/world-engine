//! What a pilot, or whoever steers, asks of a ship, and the torque it takes (M2e, M5a).
//!
//! Everything that can turn a ship does so together: reaction wheels, engines that swivel, gas jets and control
//! surfaces. How they share the work is in [`Flying`](crate::flying::Flying). This only says how much there is to do.

use crate::blocks::ShipMass;
use crate::world::STEP_SECONDS;
use rapier3d_f64::prelude::{Rotation, Vector};

/// How fast, in rad/s, a pilot's full command turns a ship that is steadied.
pub const TURN_RATE: f64 = 1.0;
/// A ship settles on the rate asked for with this time constant, in seconds.
const RATE_TIME: f64 = 0.1;
/// The rate asked for, per radian off the attitude held. With [`RATE_TIME`] this is critically damped.
const HOLD_GAIN: f64 = 2.5;
/// Slower than this, in rad/s, a ship has stopped turning: the attitude it has is held from then on.
const HOLD_BELOW: f64 = 0.02;
/// Knocked further than this off the attitude held, in radians, a ship lets go of it, and holds the one it ends up in.
const HOLD_REACH: f64 = 0.6;
/// The share of what there is to turn with that stopping in time counts on.
const STOPPING_SHARE: f64 = 0.5;

/// What turns a ship from inside, its reaction wheels, and what its pilot asks of all that turns and moves it.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Steering {
    /// The most torque the wheels give about each axis of the ship, N·m; 0 for a ship without any.
    pub torque: f64,
    /// How hard the pilot turns the ship about each of its axes, −1 to 1.
    pub command: [f64; 3],
    /// Whether the ship's attitude is held while no command is given, and it turns at a steady rate while one is.
    /// Without, a command is plain torque and the ship turns freely.
    pub assist: bool,
    /// How hard gas jets push the ship along each of its axes, −1 to 1.
    pub push: [f64; 3],
}

impl Steering {
    /// No wheels, and no pilot.
    pub const NONE: Self = Self {
        torque: 0.0,
        command: [0.0; 3],
        assist: false,
        push: [0.0; 3],
    };

    pub(crate) fn is_valid(&self) -> bool {
        self.torque.is_finite()
            && self.torque >= 0.0
            && self
                .command
                .iter()
                .chain(&self.push)
                .all(|c| (-1.0..=1.0).contains(c))
    }

    /// True if the pilot is turning the ship.
    pub(crate) fn is_commanded(&self) -> bool {
        self.command != [0.0; 3]
    }
}

/// A way that a ship is to point.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Aim {
    /// What is to point there, a unit vector in the ship's frame.
    pub nose: [f64; 3],
    /// Where to, a unit vector in the world's.
    pub way: [f64; 3],
}

impl Aim {
    /// Whether a ship that follows `other` has to turn for this one, by more than about half a degree.
    pub(crate) fn is_away_from(&self, other: Option<&Self>) -> bool {
        let far = |a, b| (vector(a) - vector(b)).length() > 0.01;
        other.is_none_or(|other| far(self.nose, other.nose) || far(self.way, other.way))
    }
}

/// A symmetric 3×3 matrix times `v`.
pub(crate) fn times(m: &[[f64; 3]; 3], v: Vector) -> Vector {
    Vector::new(
        m[0][0] * v.x + m[0][1] * v.y + m[0][2] * v.z,
        m[1][0] * v.x + m[1][1] * v.y + m[1][2] * v.z,
        m[2][0] * v.x + m[2][1] * v.y + m[2][2] * v.z,
    )
}

fn vector(v: [f64; 3]) -> Vector {
    Vector::new(v[0], v[1], v[2])
}

/// How many times `able` has to be given for `wanted`, about the axis where that is the most. Axes about which nothing
/// can turn the ship don't count.
fn effort(wanted: Vector, able: Vector) -> f64 {
    [(wanted.x, able.x), (wanted.y, able.y), (wanted.z, able.z)]
        .into_iter()
        .filter(|(_, a)| *a > 0.0)
        .map(|(w, a)| w.abs() / a)
        .fold(0.0, f64::max)
}

/// `v` without its parts about axes that nothing can turn the ship about.
fn within(v: Vector, able: Vector) -> Vector {
    let part = |v: f64, a: f64| if a > 0.0 { v } else { 0.0 };
    Vector::new(part(v.x, able.x), part(v.y, able.y), part(v.z, able.z))
}

/// The rotation vector (axis times angle, at most half a turn) of `q`.
fn rotation_vector(q: Rotation) -> Vector {
    let q = if q.w < 0.0 { -q } else { q };
    let v = Vector::new(q.x, q.y, q.z);
    let sine = v.length();
    if sine < 1e-12 {
        2.0 * v
    } else {
        v * (2.0 * sine.atan2(q.w) / sine)
    }
}

/// The rotation vector that turns the unit vector `from` into `to` the shortest way.
fn between(from: Vector, to: Vector) -> Vector {
    let axis = from.cross(to);
    let sine = axis.length();
    let cosine = from.dot(to);
    if sine > 1e-9 {
        axis * (sine.atan2(cosine) / sine)
    } else if cosine > 0.0 {
        Vector::ZERO
    } else {
        // Straight back: any way round will do.
        let aside = if from.x.abs() < 0.7 {
            Vector::X
        } else {
            Vector::Y
        };
        from.cross(aside).normalize() * std::f64::consts::PI
    }
}

/// How a ship turns right now, in its own frame.
#[derive(Clone, Copy)]
pub(crate) struct Turning {
    pub rotation: Rotation,
    /// rad/s.
    pub spin: Vector,
    /// The torques that act on it anyway, in N·m.
    pub known: Vector,
}

/// The torque wanted this step, in the ship's frame, for a ship of `mass` about whose axes there is `able` to turn it
/// with. `held` is the attitude being held, which this keeps from step to step; `aim` goes before it.
pub(crate) fn wanted(
    steering: &Steering,
    aim: Option<&Aim>,
    held: &mut Option<Rotation>,
    mass: &ShipMass,
    turning: &Turning,
    able: Vector,
) -> Vector {
    let Turning {
        rotation,
        spin,
        known,
    } = *turning;
    let command = vector(steering.command);
    if !steering.assist {
        *held = None;
        return command * able;
    }
    let mut rate = Vector::ZERO;
    if steering.is_commanded() {
        *held = None;
        rate = command * TURN_RATE;
    } else {
        let mut error = match aim {
            Some(aim) => {
                // Once it lets go of the way, it holds what it has.
                *held = None;
                between(vector(aim.nose), rotation.inverse() * vector(aim.way))
            }
            None => held.map_or(Vector::ZERO, |h| rotation_vector(rotation.inverse() * h)),
        };
        if aim.is_none() {
            if error.length() > HOLD_REACH {
                *held = None;
                error = Vector::ZERO;
            }
            if held.is_none() && spin.length() < HOLD_BELOW {
                *held = Some(rotation);
            }
        }
        error = within(error, able);
        let angle = error.length();
        if angle > 0.0 {
            let axis = error / angle;
            // Never faster than it can be stopped in the angle that is left.
            let effort = effort(times(&mass.inertia, axis), able);
            let braking = if effort > 0.0 {
                STOPPING_SHARE / effort
            } else {
                0.0
            };
            // Nor faster than a pilot would turn it, or what sticks out would be torn off.
            rate = axis
                * (HOLD_GAIN * angle)
                    .min((2.0 * braking * angle).sqrt())
                    .min(TURN_RATE);
        }
    }
    // The torque that gets the ship to that rate, whatever else turns it and however it precesses.
    let settle = RATE_TIME.max(STEP_SECONDS);
    let wanted = times(&mass.inertia, (rate - spin) / settle)
        + spin.cross(times(&mass.inertia, spin))
        - known;
    let wanted = within(wanted, able);
    let effort = effort(wanted, able);
    if effort > 1.0 {
        wanted / effort
    } else {
        wanted
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rotation_vectors_take_the_short_way() {
        let q = Rotation::from_axis_angle(Vector::Y, 0.3);
        assert!((rotation_vector(q) - Vector::new(0.0, 0.3, 0.0)).length() < 1e-12);
        assert!((rotation_vector(-q) - Vector::new(0.0, 0.3, 0.0)).length() < 1e-12);
        let far = Rotation::from_axis_angle(Vector::X, 6.0);
        let left = 6.0 - std::f64::consts::TAU;
        assert!((rotation_vector(far) - Vector::new(left, 0.0, 0.0)).length() < 1e-9);
        assert_eq!(rotation_vector(Rotation::IDENTITY), Vector::ZERO);
    }

    #[test]
    fn the_shortest_way_from_one_direction_to_another() {
        assert_eq!(between(Vector::X, Vector::X), Vector::ZERO);
        let quarter = between(Vector::X, Vector::Y);
        assert!((quarter - Vector::Z * std::f64::consts::FRAC_PI_2).length() < 1e-12);
        for from in [Vector::X, Vector::Y, Vector::Z] {
            let back = between(from, -from);
            assert!((back.length() - std::f64::consts::PI).abs() < 1e-12);
            assert!(back.dot(from).abs() < 1e-12);
        }
    }

    #[test]
    fn what_cannot_turn_a_ship_is_not_counted_on() {
        let able = Vector::new(2.0, 0.0, 4.0);
        assert_eq!(effort(Vector::new(1.0, 9.0, 1.0), able), 0.5);
        assert_eq!(
            within(Vector::new(1.0, 9.0, 1.0), able),
            Vector::new(1.0, 0.0, 1.0)
        );
        assert_eq!(effort(Vector::ONE, Vector::ZERO), 0.0);
    }
}
