//! Looking ahead: when a ship that coasts gets from one sphere of influence into another.

use crate::clock::Clock;
use glam::DVec3;
use we_orbit::{BodyId, CelestialSystem, Conic, propagate};

/// Something that is inside a sphere for less than this many seconds may be missed.
const FINEST: f64 = 1e-3;
/// How often the last step is halved to find the crossing itself, so that it is the same from wherever it is looked for:
/// a little earlier or later makes a great difference after a moon.
const HALVINGS: u32 = 40;
/// Most looks at one path: some 0.1 ms.
const MOST_LOOKS: u32 = 2_000;

/// A coasting ship gets into another sphere of influence.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Crossing {
    /// Seconds from now, by the ships' clock.
    pub after: f64,
    /// The body whose sphere it gets into: a child of the one it was at, or that one's parent.
    pub into: BodyId,
}

/// The next crossing of a ship that coasts from `place` and `velocity` about `body`, and how far ahead in seconds the
/// path has been looked at: up to there, nothing else happens.
pub fn next_crossing(
    system: &CelestialSystem,
    clock: Clock,
    body: BodyId,
    place: DVec3,
    velocity: DVec3,
    horizon: f64,
) -> (Option<Crossing>, f64) {
    let Some(center) = system.body(body) else {
        return (None, horizon);
    };
    let conic = Conic::of(center.mu, place, velocity);
    let mut first = None;
    let mut end = horizon;
    if let (Some(link), Some(sphere)) = (center.link, system.sphere_of_influence(body)) {
        let out = if place.length() >= sphere && place.dot(velocity) >= 0.0 {
            Some(0.0)
        } else {
            conic.until_radius(sphere, true)
        };
        if let Some(after) = out.filter(|&after| after < end) {
            end = after;
            first = Some(Crossing {
                after,
                into: link.parent,
            });
        }
    }
    for child in system.ids() {
        let Some(link) = system.body(child).and_then(|b| b.link) else {
            continue;
        };
        if link.parent != body {
            continue;
        }
        let sphere = system.sphere_of_influence(child).expect("it is a body");
        let orbit = link.orbit;
        let lowest = orbit.semi_major_axis * (1.0 - orbit.eccentricity) - sphere;
        let highest = orbit.semi_major_axis * (1.0 + orbit.eccentricity) + sphere;
        if conic.apoapsis < lowest || conic.periapsis > highest {
            continue;
        }
        // Nothing gets nearer than at the sum of the greatest speeds, so stepping by that never jumps over the sphere.
        let fastest = |conic: &Conic| {
            let inner = conic.periapsis.max(center.radius / 2.0);
            (center.mu * (2.0 / inner - conic.inverse_axis)).sqrt()
        };
        let (at, moves) = orbit.state_at(center.mu, clock.planets);
        let closing =
            fastest(&conic) + fastest(&Conic::of(center.mu, at, moves)) * clock.pace.abs();
        let off = |after: f64| {
            let (ship, _) = propagate(center.mu, place, velocity, after);
            let (moon, _) = orbit.state_at(center.mu, clock.planets_at(clock.ships + after));
            (ship - moon).length() - sphere
        };
        let (mut before, mut after) = (0.0, 0.0);
        // One that has just come out of it is at its edge, on one side or the other by rounding.
        if off(0.0) < 1.0 && (place - at).dot(velocity - moves * clock.pace) > 0.0 {
            after = 1.0;
        }
        for look in 1.. {
            let left = off(after);
            if left <= 0.0 {
                for _ in 0..HALVINGS {
                    let middle = (before + after) / 2.0;
                    if off(middle) <= 0.0 {
                        after = middle
                    } else {
                        before = middle
                    }
                }
                end = after;
                first = Some(Crossing { after, into: child });
                break;
            }
            before = after;
            after += (left / closing).max(FINEST);
            if after >= end {
                break;
            }
            if look == MOST_LOOKS {
                end = after;
                first = None;
                break;
            }
        }
    }
    (first, end)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::Reference;
    use std::f64::consts::{PI, TAU};

    const HOME: BodyId = BodyId(0);
    const MOON: BodyId = BodyId(1);

    /// A start 1.5 km above home, `ahead` radians before where the moon is now, fast enough to reach it.
    fn shot(system: &CelestialSystem, ahead: f64, speed: f64) -> (DVec3, DVec3) {
        let angle = PI * 0.375 - ahead;
        let r = system.body(HOME).unwrap().radius + 1_500.0;
        let out = DVec3::new(angle.cos(), 0.0, -angle.sin());
        let way = DVec3::new(-angle.sin(), 0.0, -angle.cos());
        (out * r, way * speed)
    }

    #[test]
    fn low_orbits_cross_nothing() {
        let system = Reference::new().system;
        let (r, v) = shot(&system, 1.0, 300.0);
        let found = next_crossing(&system, Clock::START, HOME, r, v, 1.0e5);
        assert_eq!(found, (None, 1.0e5));
    }

    #[test]
    fn a_shot_at_the_moon_gets_there_when_it_says_and_leaves_again() {
        let system = Reference::new().system;
        let mu = system.body(HOME).unwrap().mu;
        let sphere = system.sphere_of_influence(MOON).unwrap();
        let mut hits = 0;
        for i in 0..64 {
            let (r, v) = shot(&system, f64::from(i) / 64.0 * TAU, 392.0);
            let (found, _) = next_crossing(&system, Clock::START, HOME, r, v, 700.0);
            // The same by brute force.
            let distance = |t: f64| {
                let (ship, _) = propagate(mu, r, v, t);
                (ship - system.position_at(MOON, t).unwrap()).length()
            };
            let by_hand = (0..7_000)
                .map(|k| f64::from(k) / 10.0)
                .find(|&t| distance(t) < sphere);
            assert_eq!(
                found.is_some(),
                by_hand.is_some(),
                "{i}: {found:?} {by_hand:?}"
            );
            let (Some(found), Some(by_hand)) = (found, by_hand) else {
                continue;
            };
            hits += 1;
            assert_eq!(found.into, MOON);
            assert!((found.after - by_hand).abs() < 0.11, "{found:?} {by_hand}");
            assert!((distance(found.after) - sphere).abs() < 1.0);
            // Inside the moon's sphere, about the moon.
            let clock = Clock::START.after(found.after);
            let (at, moves) = system.state_about_parent(MOON, clock.planets).unwrap();
            let (ship, speed) = propagate(mu, r, v, found.after);
            let (out, _) = next_crossing(&system, clock, MOON, ship - at, speed - moves, 1.0e5);
            let out = out.expect("it comes out again");
            assert_eq!(out.into, HOME);
            assert!(out.after > 1.0);
            let (place, _) = propagate(
                system.body(MOON).unwrap().mu,
                ship - at,
                speed - moves,
                out.after,
            );
            assert!((place.length() - sphere).abs() < 0.01);
        }
        assert!((3..20).contains(&hits), "{hits}");
    }

    #[test]
    fn with_the_day_standing_still_the_moon_does_too() {
        let system = Reference::new().system;
        let clock = Clock {
            pace: 0.0,
            ..Clock::START
        };
        // Straight at where the moon is.
        let moon = system.position_at(MOON, 0.0).unwrap();
        let r = moon.normalize() * 12_000.0;
        let v = moon.normalize() * 430.0;
        let (found, _) = next_crossing(&system, clock, HOME, r, v, 1.0e4);
        let found = found.unwrap();
        let (ship, _) = propagate(system.body(HOME).unwrap().mu, r, v, found.after);
        let sphere = system.sphere_of_influence(MOON).unwrap();
        assert!(((ship - moon).length() - sphere).abs() < 1.0);
    }
}
