//! C ABI of the World Engine core.
//!
//! Every function here is mirrored by `NativeCore.java` in the mod. Rules:
//! - Bump `WE_ABI_VERSION` on any signature or semantic change.
//! - Never let a panic cross the boundary: wrap work in `guard`.
//! - Return `i32` status codes: `WE_OK`, a negative `WE_ERR_*`, or a documented
//!   positive outcome such as `WE_SEAM_NOT_FOLDABLE`.
//!
//! Everything but `we_physics_*` takes no handle and keeps no state: any number of threads may call it at once.
//!
//! Threading and lifetime: a `WePhysics` (see `physics.rs`) is **not** thread-safe: calls on one handle must not
//! overlap, though they may come from different threads in turn, and nothing may call into a handle during or after
//! `we_physics_free`.
//!
//! Panics: functions that can panic run inside `guard` and return
//! `WE_ERR_PANIC`. Functions that cannot panic skip it; should one ever panic,
//! Rust aborts at the `extern "C"` boundary (Rust >= 1.81) instead of unwinding
//! into the JVM.

mod bodies;
mod far;
mod physics;
mod seams;
mod sky;
mod terrain;

pub use bodies::{
    WE_BODY_LEN, WE_CONIC_LEN, WE_GROUND_LEN, WE_SPACE_LEN, we_body, we_body_count, we_body_name,
    we_body_state, we_orbit_conic, we_orbit_next_crossing, we_orbit_propagate, we_space_to_surface,
    we_surface_to_space,
};
pub use far::{WE_FAR_MAX_QUADS, we_clouds, we_far_quads, we_far_tile, we_sphere_directions};
pub use physics::*;
pub use seams::{WE_SEAM_NOT_FOLDABLE, we_seam_cross};
pub use sky::we_local_sky;
pub use terrain::{we_terrain_columns, we_terrain_version};

use std::panic::{AssertUnwindSafe, catch_unwind};

pub const WE_ABI_VERSION: u32 = 15;
pub const WE_OK: i32 = 0;
pub const WE_ERR_NULL: i32 = -1;
pub const WE_ERR_BAD_INDEX: i32 = -2;
pub const WE_ERR_INVALID: i32 = -3;
pub const WE_ERR_PANIC: i32 = -99;

pub(crate) fn guard(f: impl FnOnce() -> i32) -> i32 {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or(WE_ERR_PANIC)
}

#[unsafe(no_mangle)]
pub extern "C" fn we_abi_version() -> u32 {
    WE_ABI_VERSION
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reports_abi_version() {
        assert_eq!(we_abi_version(), 15);
    }

    #[test]
    fn guard_turns_panics_into_status() {
        assert_eq!(guard(|| -> i32 { panic!("boom") }), WE_ERR_PANIC);
    }
}
