//! Free fall around one body, along any conic: closed orbits, escapes, and straight up and down.

use glam::DVec3;
use std::f64::consts::TAU;

/// `(1 − cos √z) / z` and `(√z − sin √z) / √z³`, and what they go on as where z is negative.
fn stumpff(z: f64) -> (f64, f64) {
    if z.abs() < 1.0 {
        // 1/2! − z/4! + z²/6! − …, and 1/3! − z/5! + z²/7! − …
        let series = |first: f64| {
            let (mut sum, mut term, mut n) = (0.0, first, if first == 0.5 { 2.0 } else { 3.0 });
            for _ in 0..11 {
                sum += term;
                term *= -z / ((n + 1.0) * (n + 2.0));
                n += 2.0;
            }
            sum
        };
        (series(0.5), series(1.0 / 6.0))
    } else if z > 0.0 {
        let s = z.sqrt();
        let half = (s / 2.0).sin();
        (2.0 * half * half / z, (s - s.sin()) / (z * s))
    } else {
        let s = (-z).sqrt();
        let half = (s / 2.0).sinh();
        (2.0 * half * half / -z, (s.sinh() - s) / (-z * s))
    }
}

/// Position and velocity after `dt` seconds (or before, if negative) of free fall around a body with gravitational
/// parameter `mu` at the origin, from `position` and `velocity`. Exact but for rounding, however long `dt` is.
///
/// `position` must not be the origin.
pub fn propagate(mu: f64, position: DVec3, velocity: DVec3, dt: f64) -> (DVec3, DVec3) {
    let r0 = position.length();
    let root = mu.sqrt();
    // How fast it goes away, over √μ; and one over the semi-major axis: positive for closed orbits.
    let sigma = position.dot(velocity) / root;
    let alpha = 2.0 / r0 - velocity.length_squared() / mu;
    let mut dt = dt;
    if alpha > 0.0 {
        let period = TAU / (root * alpha * alpha.sqrt());
        if period.is_finite() {
            dt -= (dt / period).round() * period;
        }
    }
    if dt == 0.0 {
        return (position, velocity);
    }
    let target = root * dt;
    // √μ·t as a function of the universal anomaly x, less the target; its slope is the distance r > 0. So it only
    // rises, and has one root.
    let at = |x: f64| {
        let z = alpha * x * x;
        let (c, s) = stumpff(z);
        let time = sigma * x * x * c + (1.0 - alpha * r0) * x * x * x * s + r0 * x;
        let r = x * x * c + sigma * x * (1.0 - z * s) + r0 * (1.0 - z * c);
        (time - target, r, c, s)
    };
    // The root lies between 0 and `far`. On an escape that starts small: its terms grow so fast that they would overflow
    // before they cancel.
    let mut near = 0.0;
    let mut far = target / r0;
    if alpha < 0.0 {
        far = far.abs().min((-alpha).sqrt().recip()).copysign(target);
    }
    for _ in 0..200 {
        let value = at(far).0;
        if value.is_nan() || value * target >= 0.0 {
            break;
        }
        near = far;
        far *= 2.0;
    }
    let mut x = if alpha > 0.0 { target * alpha } else { near };
    if (x - near) * (x - far) > 0.0 || x == 0.0 {
        x = (near + far) / 2.0;
    }
    for _ in 0..200 {
        let (value, r, ..) = at(x);
        if value * target > 0.0 || value.is_nan() {
            far = x;
        } else {
            near = x;
        }
        let mut next = x - value / r;
        if next.is_nan() || (next - near) * (next - far) > 0.0 {
            next = (near + far) / 2.0;
        }
        let step = (next - x).abs();
        x = next;
        if step <= 4.0 * f64::EPSILON * x.abs() {
            break;
        }
    }
    let (_, r, c, s) = at(x);
    let z = alpha * x * x;
    let f = 1.0 - x * x * c / r0;
    let g = dt - x * x * x * s / root;
    let df = root / (r * r0) * x * (z * s - 1.0);
    let dg = 1.0 - x * x * c / r;
    (position * f + velocity * g, position * df + velocity * dg)
}

/// The shape of a path in free fall around a body, and where on it something is.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Conic {
    /// The body's gravitational parameter, m³/s².
    pub mu: f64,
    /// One over the semi-major axis: positive for a closed orbit, 0 for a parabola, negative for an escape.
    pub inverse_axis: f64,
    pub eccentricity: f64,
    /// Distance from the body's centre at the lowest point.
    pub periapsis: f64,
    /// At the highest point; infinite for an escape.
    pub apoapsis: f64,
    /// The way it goes round: unit, along the angular momentum. Any way across the path if that is straight.
    pub normal: DVec3,
    /// The way from the body to the lowest point, unit. For a circle, to where it is now.
    pub toward_periapsis: DVec3,
    /// Seconds since it was at the lowest point; negative on the way there. On a closed orbit within half a period.
    pub since_periapsis: f64,
}

impl Conic {
    /// The path of something at `position` moving at `velocity`, around a body with parameter `mu` at the origin.
    pub fn of(mu: f64, position: DVec3, velocity: DVec3) -> Self {
        let r = position.length();
        let out = position / r;
        let momentum = position.cross(velocity);
        let inverse_axis = 2.0 / r - velocity.length_squared() / mu;
        let lean = velocity.cross(momentum) / mu - out;
        let eccentricity = lean.length();
        let periapsis = momentum.length_squared() / mu / (1.0 + eccentricity);
        let straight = momentum.length() <= 1e-12 * r * velocity.length();
        let normal = if straight || momentum == DVec3::ZERO {
            out.any_orthonormal_vector()
        } else {
            momentum.normalize()
        };
        let mut conic = Self {
            mu,
            inverse_axis,
            eccentricity,
            periapsis,
            apoapsis: if inverse_axis > 0.0 {
                2.0 / inverse_axis - periapsis
            } else {
                f64::INFINITY
            },
            normal,
            toward_periapsis: if eccentricity > 1e-12 {
                lean / eccentricity
            } else {
                out
            },
            since_periapsis: 0.0,
        };
        conic.since_periapsis = conic.time(r, position.dot(velocity) / mu.sqrt());
        conic
    }

    /// Seconds per turn; infinite if it never comes back.
    pub fn period(&self) -> f64 {
        if self.inverse_axis > 0.0 {
            TAU / (self.mu * self.inverse_axis.powi(3)).sqrt()
        } else {
            f64::INFINITY
        }
    }

    /// Seconds since the lowest point where the distance is `r` and it goes away at `sigma`·√μ/r.
    fn time(&self, r: f64, sigma: f64) -> f64 {
        let a = self.inverse_axis;
        // The universal anomaly from the lowest point, and Kepler's equation from there: right for every kind of conic,
        // however near it is to another.
        let x = if a > 0.0 {
            (sigma * a.sqrt()).atan2(1.0 - r * a) / a.sqrt()
        } else if a < 0.0 {
            (sigma * (-a).sqrt() / self.eccentricity).asinh() / (-a).sqrt()
        } else {
            sigma
        };
        let (_, s) = stumpff(a * x * x);
        (self.eccentricity * x * x * x * s + self.periapsis * x) / self.mu.sqrt()
    }

    /// Seconds from the lowest point to the distance `radius`; the path is there as long before the lowest point, too.
    /// `None` if it never gets there.
    pub fn time_to_radius(&self, radius: f64) -> Option<f64> {
        if !(radius >= self.periapsis && radius <= self.apoapsis) {
            return None;
        }
        let p = self.periapsis * (1.0 + self.eccentricity);
        let sigma = (2.0 * radius - p - self.inverse_axis * radius * radius).max(0.0);
        Some(self.time(radius, sigma.sqrt()))
    }

    /// Seconds from now until it next goes through `radius` from below (`up`) or from above. `None` if it never does.
    pub fn until_radius(&self, radius: f64, up: bool) -> Option<f64> {
        let half = self.time_to_radius(radius)?;
        self.until(if up { half } else { -half })
    }

    /// Seconds from now to the lowest point. `None` if it is past it and never comes back.
    pub fn until_periapsis(&self) -> Option<f64> {
        self.until(0.0)
    }

    /// Seconds from now to the highest point. `None` if there is none.
    pub fn until_apoapsis(&self) -> Option<f64> {
        let period = self.period();
        period
            .is_finite()
            .then(|| self.until(period / 2.0))
            .flatten()
    }

    /// Seconds from now until `time` seconds after the lowest point.
    fn until(&self, time: f64) -> Option<f64> {
        let wait = time - self.since_periapsis;
        let period = self.period();
        if period.is_finite() {
            Some(wait.rem_euclid(period))
        } else {
            (wait >= 0.0).then_some(wait)
        }
    }

    /// The place on the path at `angle` radians from the lowest point, the way it goes round. Infinite or behind the
    /// body where an escape's path never is.
    pub fn position_at_angle(&self, angle: f64) -> DVec3 {
        let (sin, cos) = angle.sin_cos();
        let r = self.periapsis * (1.0 + self.eccentricity) / (1.0 + self.eccentricity * cos);
        let along = self.normal.cross(self.toward_periapsis);
        (self.toward_periapsis * cos + along * sin) * r
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::KeplerOrbit;

    const MU: f64 = 1.0672e9;
    const R: f64 = 12_000.0;

    /// Speeds as parts of a circular orbit's, ways, and so conics of all kinds, straight ones too.
    fn starts() -> Vec<(DVec3, DVec3)> {
        let circular = (MU / R).sqrt();
        let mut all = Vec::new();
        for speed in [
            0.0,
            0.3,
            0.999,
            1.0,
            1.2,
            2f64.sqrt() * 0.999_999,
            2f64.sqrt(),
            1.6,
            5.0,
        ] {
            for way in [
                DVec3::new(0.0, 0.0, -1.0),
                DVec3::new(0.0, 0.8, -0.6),
                DVec3::new(0.6, 0.0, 0.8),
                DVec3::new(-0.6, 0.64, 0.48),
                DVec3::X,
                DVec3::NEG_X,
            ] {
                all.push((DVec3::X * R, way * speed * circular));
            }
        }
        all
    }

    fn energy(r: DVec3, v: DVec3) -> f64 {
        v.length_squared() / 2.0 - MU / r.length()
    }

    #[test]
    fn free_fall_agrees_with_small_steps_of_gravity() {
        // A fourth-order integration of the equation of motion, as an independent witness.
        let pull = |r: DVec3| -r * (MU / r.length().powi(3));
        for (r0, v0) in starts() {
            let (mut r, mut v) = (r0, v0);
            let h = 0.001;
            let mut lowest = R;
            for _ in 0..20_000 {
                let (k1, l1) = (v, pull(r));
                let (k2, l2) = (v + l1 * (h / 2.0), pull(r + k1 * (h / 2.0)));
                let (k3, l3) = (v + l2 * (h / 2.0), pull(r + k2 * (h / 2.0)));
                let (k4, l4) = (v + l3 * h, pull(r + k3 * h));
                r += (k1 + 2.0 * k2 + 2.0 * k3 + k4) * (h / 6.0);
                v += (l1 + 2.0 * l2 + 2.0 * l3 + l4) * (h / 6.0);
                lowest = lowest.min(r.length());
            }
            if lowest < 1_000.0 {
                continue; // the witness itself is wrong that near the centre
            }
            let (a, b) = propagate(MU, r0, v0, 20.0);
            assert!((a - r).length() < 1e-5, "{v0}: {}", (a - r).length());
            assert!((b - v).length() < 1e-6, "{v0}: {}", (b - v).length());
        }
    }

    #[test]
    fn there_and_back_again_and_in_two_halves() {
        for (r0, v0) in starts() {
            if v0.cross(r0).length() < 1.0 {
                continue; // through the centre
            }
            for dt in [1.0 / 60.0, 1.0, 97.0, 5_000.0, 1.0e6] {
                let (r, v) = propagate(MU, r0, v0, dt);
                let (a, b) = propagate(MU, r, v, -dt);
                let far = r.length().max(R) / R;
                assert!((a - r0).length() < 1e-4 * far, "{v0} {dt}: {}", a - r0);
                assert!((b - v0).length() < 1e-5 * far, "{v0} {dt}: {}", b - v0);
                let (r1, v1) = propagate(MU, r0, v0, 0.37 * dt);
                let (a, _) = propagate(MU, r1, v1, dt - 0.37 * dt);
                assert!((a - r).length() < 1e-4 * far, "{v0} {dt}: {}", a - r);
                assert!((energy(r, v) - energy(r0, v0)).abs() < 1e-9 * MU / R);
            }
        }
    }

    #[test]
    fn it_agrees_with_the_classical_elements() {
        for eccentricity in [0.0, 0.01, 0.4, 0.9, 0.99] {
            let orbit = KeplerOrbit {
                eccentricity,
                inclination: 0.7,
                longitude_of_ascending_node: 1.1,
                argument_of_periapsis: 2.0,
                ..KeplerOrbit::circular(40_000.0)
            };
            let period = orbit.period(MU);
            for i in 0..24 {
                let t = f64::from(i) / 24.0 * period;
                let (r0, v0) = orbit.state_at(MU, t);
                let (r, v) = orbit.state_at(MU, t + 1_234.5);
                let (a, b) = propagate(MU, r0, v0, 1_234.5);
                assert!((a - r).length() < 1e-5, "e {eccentricity}: {}", a - r);
                assert!((b - v).length() < 1e-6, "e {eccentricity}: {}", b - v);
                let conic = Conic::of(MU, r0, v0);
                let close = |x: f64, y: f64| (x - y).abs() < 1e-9 * 40_000.0;
                assert!((conic.eccentricity - eccentricity).abs() < 1e-12);
                assert!(close(conic.periapsis, 40_000.0 * (1.0 - eccentricity)));
                assert!(close(conic.apoapsis, 40_000.0 * (1.0 + eccentricity)));
                assert!((conic.period() - period).abs() < 1e-8 * period);
                if eccentricity > 0.0 {
                    let since = (conic.since_periapsis - t).rem_euclid(period);
                    assert!(since.min(period - since) < 1e-6 / eccentricity, "{since}");
                }
            }
        }
    }

    #[test]
    fn a_hundred_orbits_in_steps_keep_their_energy() {
        let v0 = DVec3::new(20.0, 100.0, -290.0);
        let r0 = DVec3::X * R;
        let (mut r, mut v) = (r0, v0);
        let period = Conic::of(MU, r0, v0).period();
        let steps = (100.0 * period * 60.0) as u32;
        let mut worst: f64 = 0.0;
        for _ in 0..steps {
            (r, v) = propagate(MU, r, v, 1.0 / 60.0);
            worst = worst.max((energy(r, v) / energy(r0, v0) - 1.0).abs());
        }
        assert!(worst < 1e-10, "{worst}");
        // And it is where the orbit says, not only at the right height.
        let (a, _) = propagate(MU, r0, v0, f64::from(steps) / 60.0);
        assert!((r - a).length() < 0.01, "{}", (r - a).length());
    }

    #[test]
    fn times_to_heights_are_when_it_is_there() {
        for (r0, v0) in starts() {
            let conic = Conic::of(MU, r0, v0);
            for radius in [3_000.0, 8_000.0, 11_999.0, 12_500.0, 20_000.0, 60_000.0] {
                for up in [true, false] {
                    let Some(wait) = conic.until_radius(radius, up) else {
                        continue;
                    };
                    if wait == 0.0
                        || conic.periapsis < 1.0
                            && wait > conic.until_periapsis().unwrap_or(f64::INFINITY)
                    {
                        continue; // through the centre
                    }
                    let (r, v) = propagate(MU, r0, v0, wait);
                    // Waits for paths that are nearly an escape are thousands of years long.
                    let rounding = 1e-12 * wait * v.length();
                    assert!(
                        (r.length() - radius).abs() < 1e-3 + rounding,
                        "{v0} {radius} {up}: {}",
                        r.length()
                    );
                    assert!(
                        (r.dot(v) > -1e-3) == up || r.dot(v).abs() < 1.0,
                        "{v0} {radius} {up}"
                    );
                }
            }
            if let (Some(wait), true) = (conic.until_apoapsis(), conic.periapsis > 1.0) {
                let (r, _) = propagate(MU, r0, v0, wait);
                assert!(
                    (r.length() - conic.apoapsis).abs() < 1e-3,
                    "{v0}: {}",
                    r.length()
                );
            }
            if let (Some(wait), true) = (conic.until_periapsis(), conic.periapsis > 1.0) {
                let (r, _) = propagate(MU, r0, v0, wait);
                assert!(
                    (r.length() - conic.periapsis).abs() < 1e-3,
                    "{v0}: {}",
                    r.length()
                );
            }
        }
    }

    #[test]
    fn a_path_goes_through_where_it_was_taken_from() {
        for (r0, v0) in starts() {
            let conic = Conic::of(MU, r0, v0);
            if conic.periapsis < 1.0 {
                continue;
            }
            let along = conic.normal.cross(conic.toward_periapsis);
            let angle = r0.dot(along).atan2(r0.dot(conic.toward_periapsis));
            assert!(
                (conic.position_at_angle(angle) - r0).length() < 1e-5,
                "{v0}"
            );
        }
    }

    #[test]
    fn a_stone_thrown_up_comes_down() {
        let conic = Conic::of(MU, DVec3::Y * R, DVec3::Y * 50.0);
        let up = 1.0 / (1.0 / R - 50.0 * 50.0 / (2.0 * MU));
        assert!((conic.apoapsis - up).abs() < 1e-6, "{}", conic.apoapsis);
        let wait = conic.until_radius(R - 0.001, false).unwrap();
        let (r, v) = propagate(MU, DVec3::Y * R, DVec3::Y * 50.0, wait);
        assert!(
            (r - DVec3::Y * (R - 0.001)).length() < 1e-6 && (v.y + 50.0).abs() < 1e-3,
            "{r} {v}"
        );
    }
}
