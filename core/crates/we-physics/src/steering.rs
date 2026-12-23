//! How a ship's reaction wheels turn it and hold it steady (M2e).

use crate::blocks::ShipMass;
use crate::world::STEP_SECONDS;
use rapier3d_f64::prelude::{Rotation, Vector};

/// How fast, in rad/s, a pilot's full command turns a ship whose wheels are steadied.
pub const TURN_RATE: f64 = 1.0;
/// The wheels settle on the rate asked for with this time constant, in seconds.
const RATE_TIME: f64 = 0.1;
/// The rate asked for, per radian off the attitude held. With [`RATE_TIME`] this is critically damped.
const HOLD_GAIN: f64 = 2.5;
/// Slower than this, in rad/s, a ship has stopped turning: the attitude it has is held from then on.
const HOLD_BELOW: f64 = 0.02;
/// Knocked further than this off the attitude held, in radians, a ship lets go of it, and holds the one it ends up in.
const HOLD_REACH: f64 = 0.6;
/// The share of what the wheels can give that stopping in time counts on.
const STOPPING_SHARE: f64 = 0.5;

/// What turns a ship from inside: its reaction wheels, and what its pilot asks of them.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Steering {
    /// The most torque the wheels give about each axis of the ship, N·m; 0 for a ship without any.
    pub torque: f64,
    /// How hard the pilot turns the ship about each of its axes, −1 to 1.
    pub command: [f64; 3],
    /// Whether the wheels hold the ship's attitude while no command is given, and turn it at a steady rate while one
    /// is. Without, a command is plain torque and the ship turns freely.
    pub assist: bool,
}

impl Steering {
    /// No wheels.
    pub const NONE: Self = Self {
        torque: 0.0,
        command: [0.0; 3],
        assist: false,
    };

    pub(crate) fn is_valid(&self) -> bool {
        self.torque.is_finite()
            && self.torque >= 0.0
            && self.command.iter().all(|c| (-1.0..=1.0).contains(c))
    }

    /// True if the pilot is turning the ship.
    pub(crate) fn is_commanded(&self) -> bool {
        self.torque > 0.0 && self.command != [0.0; 3]
    }

    /// True if the wheels may have something to do.
    pub(crate) fn is_active(&self) -> bool {
        self.torque > 0.0 && (self.assist || self.is_commanded())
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

fn largest(v: Vector) -> f64 {
    v.x.abs().max(v.y.abs()).max(v.z.abs())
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

/// The wheels' torque this step, in the ship's frame, for a ship of `mass` turned by `rotation` and turning at `spin`
/// (rad/s, in the ship's frame), that other torques `known` act on (also in its frame). `held` is the attitude being
/// held, which this keeps from step to step.
pub(crate) fn torque(
    steering: &Steering,
    held: &mut Option<Rotation>,
    mass: &ShipMass,
    rotation: Rotation,
    spin: Vector,
    known: Vector,
) -> Vector {
    let command = Vector::new(
        steering.command[0],
        steering.command[1],
        steering.command[2],
    );
    if !steering.assist {
        *held = None;
        return command * steering.torque;
    }
    let mut rate = Vector::ZERO;
    if steering.is_commanded() {
        *held = None;
        rate = command * TURN_RATE;
    } else {
        let mut error = held.map_or(Vector::ZERO, |h| rotation_vector(rotation.inverse() * h));
        if error.length() > HOLD_REACH {
            *held = None;
            error = Vector::ZERO;
        }
        if held.is_none() && spin.length() < HOLD_BELOW {
            *held = Some(rotation);
        }
        let angle = error.length();
        if angle > 0.0 {
            let axis = error / angle;
            // Never faster than the wheels can stop in the angle that is left.
            let braking = STOPPING_SHARE * steering.torque / largest(times(&mass.inertia, axis));
            rate = axis * (HOLD_GAIN * angle).min((2.0 * braking * angle).sqrt());
        }
    }
    // The torque that gets the ship to that rate, whatever else turns it and however it precesses.
    let settle = RATE_TIME.max(STEP_SECONDS);
    let wanted = times(&mass.inertia, (rate - spin) / settle)
        + spin.cross(times(&mass.inertia, spin))
        - known;
    let most = largest(wanted);
    if most > steering.torque {
        wanted * (steering.torque / most)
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
}
