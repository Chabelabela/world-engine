//! The reference system's bodies, orbits about them, and the way between a planet's surface frame and space (M3).
//!
//! Everything here takes no handle and keeps no state. Layouts shared with `NativeCore.java`:
//! - **state**, 6 doubles: place (x, y, z), then velocity, about a body's centre along axes that don't turn, in metres
//!   and m/s.
//! - **clock**, 3 doubles, as in `physics.rs`.
//!
//! None of the pointers need to be aligned.

use crate::physics::{read, write};
use crate::{WE_ERR_BAD_INDEX, WE_ERR_INVALID, WE_ERR_NULL, WE_OK, guard};
use glam::DVec3;
use std::sync::LazyLock;
use we_frames::{Face, SurfacePoint};
use we_orbit::{BodyId, Conic, propagate};
use we_sim::{Clock, Planet, Reference, next_crossing};

/// Doubles in a body's description.
pub const WE_BODY_LEN: usize = 7;
/// Doubles in a conic's description.
pub const WE_CONIC_LEN: usize = 13;
/// Doubles that tell how the level at a point is in space.
pub const WE_SPACE_LEN: usize = 10;
/// Doubles that tell which point of a surface something is over.
pub const WE_GROUND_LEN: usize = 7;

static REFERENCE: LazyLock<Reference> = LazyLock::new(Reference::new);

fn vec(v: &[f64]) -> DVec3 {
    DVec3::from_slice(v)
}

/// A state that can be on an orbit.
fn state(v: &[f64]) -> Option<(DVec3, DVec3)> {
    let (place, velocity) = (vec(&v[..3]), vec(&v[3..6]));
    (place.is_finite() && velocity.is_finite() && place.length() >= 1.0)
        .then_some((place, velocity))
}

fn clock(v: &[f64]) -> Option<Clock> {
    v.iter().all(|x| x.is_finite()).then_some(Clock {
        ships: v[0],
        planets: v[1],
        pace: v[2],
    })
}

fn planet(index: u32) -> Option<&'static Planet> {
    REFERENCE.planet_of(BodyId(index))
}

/// Number of celestial bodies. Their indices are from 0 on, parents before their children.
#[unsafe(no_mangle)]
pub extern "C" fn we_body_count() -> i32 {
    guard(|| i32::try_from(REFERENCE.system.len()).unwrap_or(i32::MAX))
}

/// Copy body `index`'s UTF-8 name (no terminator) into `buf`, truncated to
/// `buf_len` bytes. Returns the full name length in bytes, or a `WE_ERR_*`.
/// Truncation is byte-wise and may split a multi-byte UTF-8 sequence. To get the
/// whole name, call again with a buffer of the returned length. Passing
/// `buf = null, buf_len = 0` is a valid way to ask for the length.
///
/// # Safety
/// `buf` must be valid for writing `buf_len` bytes (may be null if `buf_len` is 0).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_body_name(index: u32, buf: *mut u8, buf_len: u32) -> i32 {
    if buf.is_null() && buf_len > 0 {
        return WE_ERR_NULL;
    }
    guard(|| {
        let Some(body) = REFERENCE.system.body(BodyId(index)) else {
            return WE_ERR_BAD_INDEX;
        };
        let name = body.name.as_bytes();
        let n = name.len().min(buf_len as usize);
        if n > 0 {
            unsafe { std::ptr::copy_nonoverlapping(name.as_ptr(), buf, n) };
        }
        i32::try_from(name.len()).unwrap_or(i32::MAX)
    })
}

/// Writes what body `index` is, 7 doubles: its parent's index or −1, its gravitational parameter (m³/s²), radius (m) and
/// the radius of its sphere of influence (m, infinite for the root); then the blocks across a face of its surface, the
/// seconds it takes to turn once, and the angle it has turned by when the planets' clock is 0.
///
/// # Safety
/// `out` must be null or valid for writing 7 doubles.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_body(index: u32, out: *mut f64) -> i32 {
    if out.is_null() {
        return WE_ERR_NULL;
    }
    guard(|| {
        let id = BodyId(index);
        let system = &REFERENCE.system;
        let (Some(body), Some(planet)) = (system.body(id), planet(index)) else {
            return WE_ERR_BAD_INDEX;
        };
        let record: [f64; WE_BODY_LEN] = [
            body.link.map_or(-1.0, |link| f64::from(link.parent.0)),
            body.mu,
            body.radius,
            system.sphere_of_influence(id).expect("it is a body"),
            f64::from(planet.sphere.cells()),
            planet.spin.sidereal_period,
            planet.spin.phase_at_epoch,
        ];
        unsafe { write(out, &record) };
        WE_OK
    })
}

/// Writes the state (6 doubles) of body `index` about its parent when the planets' clock says `planets`; zeros for the
/// root. The velocity is per second of that clock.
///
/// # Safety
/// `out` must be null or valid for writing 6 doubles.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_body_state(index: u32, planets: f64, out: *mut f64) -> i32 {
    if out.is_null() {
        return WE_ERR_NULL;
    }
    if !planets.is_finite() {
        return WE_ERR_INVALID;
    }
    guard(|| {
        let Some((place, velocity)) = REFERENCE.system.state_about_parent(BodyId(index), planets)
        else {
            return WE_ERR_BAD_INDEX;
        };
        unsafe {
            write(out, &place.to_array());
            write(out.add(3), &velocity.to_array());
        }
        WE_OK
    })
}

/// Writes the state (6 doubles) after `seconds`, forwards or back, of something that coasts from `from` (6 doubles)
/// about a body with gravitational parameter `mu`.
///
/// # Safety
/// `from` must be null or valid for reading, and `out` null or valid for writing, 6 doubles. They may be the same.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_orbit_propagate(
    mu: f64,
    from: *const f64,
    seconds: f64,
    out: *mut f64,
) -> i32 {
    if from.is_null() || out.is_null() {
        return WE_ERR_NULL;
    }
    guard(|| {
        let from = unsafe { read(from, 6) };
        let Some((place, velocity)) = state(&from) else {
            return WE_ERR_INVALID;
        };
        if !(mu.is_finite() && mu > 0.0 && seconds.is_finite()) {
            return WE_ERR_INVALID;
        }
        let (place, velocity) = propagate(mu, place, velocity, seconds);
        unsafe {
            write(out, &place.to_array());
            write(out.add(3), &velocity.to_array());
        }
        WE_OK
    })
}

/// Writes the conic something at `from` (6 doubles) coasts on, 13 doubles: 1/a (1/m, negative on an escape), the
/// eccentricity, the lowest and highest distance from the centre (m, the second infinite on an escape), the seconds a
/// turn takes, then until it is lowest and highest (infinite if that never happens); the unit normal of its plane, and
/// the unit vector towards where it is lowest.
///
/// # Safety
/// `from` must be null or valid for reading 6 doubles, and `out` null or valid for writing 13.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_orbit_conic(mu: f64, from: *const f64, out: *mut f64) -> i32 {
    if from.is_null() || out.is_null() {
        return WE_ERR_NULL;
    }
    guard(|| {
        let from = unsafe { read(from, 6) };
        let Some((place, velocity)) = state(&from) else {
            return WE_ERR_INVALID;
        };
        if !(mu.is_finite() && mu > 0.0) {
            return WE_ERR_INVALID;
        }
        let conic = Conic::of(mu, place, velocity);
        let mut record = [0.0; WE_CONIC_LEN];
        record[..7].copy_from_slice(&[
            conic.inverse_axis,
            conic.eccentricity,
            conic.periapsis,
            conic.apoapsis,
            conic.period(),
            conic.until_periapsis().unwrap_or(f64::INFINITY),
            conic.until_apoapsis().unwrap_or(f64::INFINITY),
        ]);
        record[7..10].copy_from_slice(&conic.normal.to_array());
        record[10..13].copy_from_slice(&conic.toward_periapsis.to_array());
        unsafe { write(out, &record) };
        WE_OK
    })
}

/// Writes the next crossing into another sphere of influence of something that coasts from `from` (6 doubles) about
/// `body`, 3 doubles: the seconds until then (infinite if there is none that far), the body whose sphere that is (or
/// −1), and how many seconds have been looked ahead, at most `horizon`.
///
/// # Safety
/// `from` must be null or valid for reading 6 doubles, `clock` null or valid for reading 3, and `out` null or valid for
/// writing 3.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_orbit_next_crossing(
    body: u32,
    from: *const f64,
    clock: *const f64,
    horizon: f64,
    out: *mut f64,
) -> i32 {
    if from.is_null() || clock.is_null() || out.is_null() {
        return WE_ERR_NULL;
    }
    guard(|| {
        let from = unsafe { read(from, 6) };
        let now = unsafe { read(clock, 3) };
        let (Some((place, velocity)), Some(now)) = (state(&from), self::clock(&now)) else {
            return WE_ERR_INVALID;
        };
        if !(horizon.is_finite() && horizon >= 0.0) {
            return WE_ERR_INVALID;
        }
        let system = &REFERENCE.system;
        if system.body(BodyId(body)).is_none() {
            return WE_ERR_BAD_INDEX;
        }
        let (found, looked) = next_crossing(system, now, BodyId(body), place, velocity, horizon);
        let (after, into) = found.map_or((f64::INFINITY, -1.0), |c| (c.after, f64::from(c.into.0)));
        unsafe { write(out, &[after, into, looked]) };
        WE_OK
    })
}

/// Writes how something is in space that is at (`x`, `z`) on `face` of body `index`'s surface, `y` metres above its
/// datum, and moves at `velocity` (3 doubles) in the level; 10 doubles: its state, then the unit quaternion
/// (x, y, z, w) that turns the level's axes there into axes that don't turn.
///
/// # Safety
/// `velocity` and `clock` must be null or valid for reading 3 doubles, and `out` null or valid for writing 10.
#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "C" fn we_surface_to_space(
    index: u32,
    face: u32,
    x: f64,
    y: f64,
    z: f64,
    velocity: *const f64,
    clock: *const f64,
    out: *mut f64,
) -> i32 {
    if velocity.is_null() || clock.is_null() || out.is_null() {
        return WE_ERR_NULL;
    }
    guard(|| {
        let velocity = vec(&unsafe { read(velocity, 3) });
        let now = unsafe { read(clock, 3) };
        let Some(planet) = planet(index) else {
            return WE_ERR_BAD_INDEX;
        };
        let face = u8::try_from(face).ok().and_then(Face::from_index);
        let (Some(face), Some(now)) = (face, self::clock(&now)) else {
            return WE_ERR_INVALID;
        };
        let above = y > -planet.sphere.radius() / 2.0;
        if !(DVec3::new(x, y, z).is_finite() && velocity.is_finite() && above) {
            return WE_ERR_INVALID;
        }
        let p = SurfacePoint { face, x, y, z };
        let (place, velocity) = planet.to_space(p, velocity, now);
        let mut record = [0.0; WE_SPACE_LEN];
        record[..3].copy_from_slice(&place.to_array());
        record[3..6].copy_from_slice(&velocity.to_array());
        record[6..].copy_from_slice(&planet.attitude(p, now).to_array());
        unsafe { write(out, &record) };
        WE_OK
    })
}

/// The other way round: writes over which point of body `index`'s surface something at `from` (6 doubles) is, 7
/// doubles: the face's index, x, the metres above the datum, z, and its velocity in the level.
///
/// # Safety
/// `from` must be null or valid for reading 6 doubles, `clock` null or valid for reading 3, and `out` null or valid for
/// writing 7.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_space_to_surface(
    index: u32,
    from: *const f64,
    clock: *const f64,
    out: *mut f64,
) -> i32 {
    if from.is_null() || clock.is_null() || out.is_null() {
        return WE_ERR_NULL;
    }
    guard(|| {
        let from = unsafe { read(from, 6) };
        let now = unsafe { read(clock, 3) };
        let Some(planet) = planet(index) else {
            return WE_ERR_BAD_INDEX;
        };
        let (Some((place, velocity)), Some(now)) = (state(&from), self::clock(&now)) else {
            return WE_ERR_INVALID;
        };
        let Some((p, velocity)) = planet.to_ground(place, velocity, now) else {
            return WE_ERR_INVALID;
        };
        let record: [f64; WE_GROUND_LEN] = [
            f64::from(p.face.index()),
            p.x,
            p.y,
            p.z,
            velocity.x,
            velocity.y,
            velocity.z,
        ];
        unsafe { write(out, &record) };
        WE_OK
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const NULL: *const f64 = std::ptr::null();
    const START: [f64; 3] = [0.0, 0.0, 1.0];

    fn name(index: u32, room: u32) -> (i32, Vec<u8>) {
        let mut buf = vec![0u8; room as usize];
        let len = unsafe { we_body_name(index, buf.as_mut_ptr(), room) };
        (len, buf)
    }

    fn body(index: u32) -> [f64; 7] {
        let mut out = [0.0; 7];
        assert_eq!(unsafe { we_body(index, out.as_mut_ptr()) }, WE_OK);
        out
    }

    #[test]
    fn there_are_home_and_its_moon() {
        assert_eq!(we_body_count(), 2);
        assert_eq!(name(0, 4), (4, b"home".to_vec()));
        assert_eq!(name(1, 2), (4, b"mo".to_vec()));
        assert_eq!(name(2, 4).0, WE_ERR_BAD_INDEX);
        assert_eq!(unsafe { we_body_name(1, std::ptr::null_mut(), 0) }, 4);
        assert_eq!(
            unsafe { we_body_name(1, std::ptr::null_mut(), 1) },
            WE_ERR_NULL
        );
        let (home, moon) = (body(0), body(1));
        assert_eq!(
            (home[0], home[3], home[4], home[5]),
            (-1.0, f64::INFINITY, 16_384.0, 1_200.0)
        );
        assert_eq!((moon[0], moon[4], moon[5]), (0.0, 4_096.0, 2_880.0));
        assert!((home[1] / (home[2] * home[2]) - 9.81).abs() < 1e-12);
        assert!((moon[1] / (moon[2] * moon[2]) - 1.62).abs() < 1e-12);
        let mut out = [0.0; 7];
        unsafe {
            assert_eq!(we_body(2, out.as_mut_ptr()), WE_ERR_BAD_INDEX);
            assert_eq!(we_body(0, std::ptr::null_mut()), WE_ERR_NULL);
        }
    }

    #[test]
    fn the_moon_moves_as_something_that_coasts() {
        let home = body(0);
        let (mut now, mut later) = ([0.0; 6], [0.0; 6]);
        unsafe {
            assert_eq!(we_body_state(1, 100.0, now.as_mut_ptr()), WE_OK);
            assert_eq!(we_body_state(1, 1_100.0, later.as_mut_ptr()), WE_OK);
            assert_eq!(
                we_orbit_propagate(home[1], now.as_ptr(), 1_000.0, now.as_mut_ptr()),
                WE_OK
            );
            assert_eq!(we_body_state(1, f64::NAN, now.as_mut_ptr()), WE_ERR_INVALID);
            assert_eq!(we_body_state(2, 0.0, later.as_mut_ptr()), WE_ERR_BAD_INDEX);
        }
        for i in 0..6 {
            assert!((now[i] - later[i]).abs() < 1e-5, "{now:?} {later:?}");
        }
        let mut conic = [0.0; 13];
        unsafe {
            assert_eq!(
                we_orbit_conic(home[1], now.as_ptr(), conic.as_mut_ptr()),
                WE_OK
            );
        }
        assert!(
            conic[1] < 1e-9 && (conic[4] - 2_880.0).abs() < 1e-3,
            "{conic:?}"
        );
        assert!((conic[8] - 1.0).abs() < 1e-12, "it goes round eastwards");
    }

    #[test]
    fn unaligned_pointers_are_fine() {
        let mut raw = [0u8; 56];
        let out = raw.as_mut_ptr().wrapping_add(1).cast::<f64>();
        assert_eq!(unsafe { we_body_state(1, 0.0, out) }, WE_OK);
        assert_eq!(unsafe { we_orbit_propagate(1.0e9, out, 0.0, out) }, WE_OK);
    }

    #[test]
    fn a_shot_at_the_moon_crosses_into_its_sphere() {
        let mut moon = [0.0; 6];
        let mut found = [0.0; 3];
        let still = [0.0, 0.0, 0.0];
        unsafe {
            assert_eq!(we_body_state(1, 0.0, moon.as_mut_ptr()), WE_OK);
            let r = (moon[0] * moon[0] + moon[2] * moon[2]).sqrt();
            let at = |far: f64, speed: f64| {
                [
                    moon[0] / r * far,
                    0.0,
                    moon[2] / r * far,
                    moon[0] / r * speed,
                    0.0,
                    moon[2] / r * speed,
                ]
            };
            let shot = at(45_000.0, 200.0);
            let go = |body, from: *const f64, horizon, out| {
                we_orbit_next_crossing(body, from, still.as_ptr(), horizon, out)
            };
            assert_eq!(go(0, shot.as_ptr(), 1.0e4, found.as_mut_ptr()), WE_OK);
            assert!(
                found[1] == 1.0 && found[0] > 20.0 && found[0] < 40.0,
                "{found:?}"
            );
            assert_eq!(go(0, shot.as_ptr(), 10.0, found.as_mut_ptr()), WE_OK);
            assert_eq!(found, [f64::INFINITY, -1.0, 10.0]);
            assert_eq!(
                go(5, shot.as_ptr(), 10.0, found.as_mut_ptr()),
                WE_ERR_BAD_INDEX
            );
            assert_eq!(
                go(0, shot.as_ptr(), f64::NAN, found.as_mut_ptr()),
                WE_ERR_INVALID
            );
            assert_eq!(go(0, NULL, 10.0, found.as_mut_ptr()), WE_ERR_NULL);
        }
    }

    #[test]
    fn to_space_and_back() {
        let velocity = [10.0, 5.0, -3.0];
        let (mut space, mut ground) = ([0.0; 10], [0.0; 7]);
        unsafe {
            let up = |index, face, y, out| {
                let (v, c) = (velocity.as_ptr(), START.as_ptr());
                we_surface_to_space(index, face, 100.0, y, 3_000.0, v, c, out)
            };
            assert_eq!(up(1, 4, 50.0, space.as_mut_ptr()), WE_OK);
            assert_eq!(
                we_space_to_surface(1, space.as_ptr(), START.as_ptr(), ground.as_mut_ptr()),
                WE_OK
            );
            assert_eq!(up(1, 6, 50.0, space.as_mut_ptr()), WE_ERR_INVALID);
            assert_eq!(up(2, 4, 50.0, space.as_mut_ptr()), WE_ERR_BAD_INDEX);
            assert_eq!(up(1, 4, -2_000.0, space.as_mut_ptr()), WE_ERR_INVALID);
            assert_eq!(up(1, 4, 50.0, std::ptr::null_mut()), WE_ERR_NULL);
        }
        let expected = [4.0, 100.0, 50.0, 3_000.0, 10.0, 5.0, -3.0];
        for i in 0..7 {
            assert!((ground[i] - expected[i]).abs() < 1e-6, "{ground:?}");
        }
        let unit: f64 = space[6..].iter().map(|v| v * v).sum();
        assert!((unit - 1.0).abs() < 1e-12);
    }

    #[test]
    fn what_cannot_be_an_orbit_is_refused() {
        let mut out = [0.0; 13];
        let good = [12_000.0, 0.0, 0.0, 0.0, 0.0, 300.0];
        unsafe {
            for bad in [[0.0; 6], [f64::NAN; 6]] {
                assert_eq!(
                    we_orbit_conic(1.0e9, bad.as_ptr(), out.as_mut_ptr()),
                    WE_ERR_INVALID
                );
                assert_eq!(
                    we_orbit_propagate(1.0e9, bad.as_ptr(), 1.0, out.as_mut_ptr()),
                    WE_ERR_INVALID
                );
            }
            assert_eq!(
                we_orbit_conic(0.0, good.as_ptr(), out.as_mut_ptr()),
                WE_ERR_INVALID
            );
            assert_eq!(we_orbit_conic(1.0e9, NULL, out.as_mut_ptr()), WE_ERR_NULL);
            // An escape has no highest point and no period.
            let away = [12_000.0, 0.0, 0.0, 0.0, 0.0, 600.0];
            assert_eq!(
                we_orbit_conic(1.0672e9, away.as_ptr(), out.as_mut_ptr()),
                WE_OK
            );
        }
        assert!(
            out[0] < 0.0 && out[3..7] == [f64::INFINITY; 4] || out[5] == 0.0,
            "{out:?}"
        );
    }
}
