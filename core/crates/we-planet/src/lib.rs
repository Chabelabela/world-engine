//! Deterministic planet terrain: height, climate and biome as functions on
//! the sphere, keyed by a seed.
//!
//! - Everything is computed from integer hashing and IEEE arithmetic (plus
//!   `libm` inside `we-frames`), so a seed gives bit-identical terrain on
//!   every platform. Never use `f64::sin`/`tan`/`exp` here: platform maths
//!   libraries differ in the last bit.
//! - Terrain is sampled on the sphere, so it matches across cube seams
//!   without any stitching.
//! - There is no state: [`Terrain`] is `Copy` and every function is pure, so
//!   world generation may call it from any number of threads.

mod clouds;
mod columns;
mod craters;
mod hash;
mod noise;
mod quads;
mod terrain;
mod tiles;

pub use clouds::{CLOUD_BYTES, CLOUD_CELLS, CLOUD_LEVELS, clouds};
pub use columns::{ColumnsError, MAX_COLUMNS, fill_columns};
pub use hash::{hash3, layer_seed, mix};
pub use noise::{fbm, gradient};
pub use quads::{
    BLOCK, CLEAR, Facing, HEIGHT_OFFSET, PARENT_DATA, Paint, Quad, Seen, Shape, Surface, tile_quads,
};
pub use terrain::{Biome, Column, MAX_HEIGHT, MIN_HEIGHT, PlanetKind, TERRAIN_VERSION, Terrain};
pub use tiles::{
    LEAVES, TILE, TILE_DATA, TRUNK, TileData, TileId, Tree, column_of, fill_tile, top_level,
    trees_over,
};
