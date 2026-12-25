//! The simulated universe (M3): planets and moons that turn and move, and ships on them and in orbit.
//!
//! Two frames (ADR 0001):
//! - **Surface:** a planet's faces laid out flat in the level. The ship is a body in [`we_physics::World`], which also
//!   has the ground. The frame turns with the planet and its grid is bent, so ships fall as [`Planet::fall`] says.
//! - **Orbit:** around the body in whose sphere of influence the ship is, along axes that don't turn. Its place is
//!   worked out on the exact conic; the physics world only turns the ship and tells what its engines do.
//!
//! [`Sim`] has both, and hands ships from one to the other. In both, ships are where they are: their centres of mass
//! go on with the same place, speed, attitude and spin.

mod atmosphere;
mod clock;
mod flight;
mod planet;
mod sim;

pub use atmosphere::Atmosphere;
pub use clock::Clock;
pub use flight::{Crossing, next_crossing};
pub use planet::{Planet, Reference, SEA_LEVEL};
pub use sim::{BERTH_HEIGHT, Heading, LOW, MAX_WARP, Orbit, OrbitError, Orbiting, Sim};
