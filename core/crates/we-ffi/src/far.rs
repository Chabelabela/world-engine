//! The far terrain (M4): tiles of it, and the quads they are drawn with. Stateless: no handle, no globals.

use crate::{WE_ERR_INVALID, WE_ERR_NULL, WE_OK, guard};
use we_frames::{CubeSphere, Face};
use we_planet::{
    CLOUD_BYTES, PARENT_DATA, Paint, PlanetKind, Shape, Surface, TILE_DATA, Terrain, TileId,
    fill_tile, tile_quads, trees_over,
};

/// More quads than [`we_far_quads`] ever writes. For every cell: the ground, the top of its leaves and their other side;
/// and on all four sides the ground, leaves above others and below them, and a curtain.
pub const WE_FAR_MAX_QUADS: usize = we_planet::TILE * we_planet::TILE * 19;

const COLUMNS: usize = TILE_DATA * TILE_DATA;
const PARENT_COLUMNS: usize = PARENT_DATA * PARENT_DATA;

/// The columns of a tile of the far terrain (`we_planet::fill_tile`) of the planet with `cells` blocks per face edge
/// generated from `seed` as `kind`: tile (`x`, `z`) of `level` on `face`.
///
/// Writes 66 × 66 heights, covers, how hollow the columns are and how much of that is leaves (`we_planet::TileData`), row
/// by row: the tile's 64 × 64 and one more on every side.
///
/// Returns `WE_OK`, `WE_ERR_NULL` for a null output, or `WE_ERR_INVALID` if there is no such planet or tile.
///
/// # Safety
/// `out_heights` must be valid for writing 4,356 `i16`s, `out_cover`, `out_hollow` and `out_crown` for as many bytes. None
/// needs to be aligned.
#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "C" fn we_far_tile(
    seed: u64,
    cells: u32,
    kind: u32,
    face: u32,
    level: u32,
    x: u32,
    z: u32,
    out_heights: *mut i16,
    out_cover: *mut u8,
    out_hollow: *mut u8,
    out_crown: *mut u8,
) -> i32 {
    if out_heights.is_null() || out_cover.is_null() || out_hollow.is_null() || out_crown.is_null() {
        return WE_ERR_NULL;
    }
    let (Some(sphere), Some(kind), Some(face)) = (
        CubeSphere::try_new(cells),
        PlanetKind::from_index(kind),
        u8::try_from(face).ok().and_then(Face::from_index),
    ) else {
        return WE_ERR_INVALID;
    };
    guard(|| {
        let id = TileId { face, level, x, z };
        let Some(tile) = fill_tile(sphere, Terrain::new(seed, kind, sphere), id) else {
            return WE_ERR_INVALID;
        };
        // Byte-wise copies: the caller's buffers need not be aligned.
        unsafe {
            std::ptr::copy_nonoverlapping(
                tile.heights.as_ptr().cast::<u8>(),
                out_heights.cast::<u8>(),
                COLUMNS * size_of::<i16>(),
            );
            std::ptr::copy_nonoverlapping(tile.cover.as_ptr(), out_cover, COLUMNS);
            std::ptr::copy_nonoverlapping(tile.hollow.as_ptr(), out_hollow, COLUMNS);
            std::ptr::copy_nonoverlapping(tile.crown.as_ptr(), out_crown, COLUMNS);
        }
        WE_OK
    })
}

/// `i32`s a tree takes in [`we_trees_over`]: `we_planet::Tree`'s x, z, ground, tall and biome's index.
pub const WE_TREE_INTS: usize = 5;

/// All trees with leaves over the `across` × `across` columns of `face` from (`x`, `z`) on (`we_planet::trees_over`).
///
/// Returns how many it wrote; `WE_ERR_NULL` for a null output; or `WE_ERR_INVALID` if there is no such planet or ground,
/// or if there are more than `capacity`.
///
/// # Safety
/// `out` must be valid for writing `5 * capacity` `i32`s. It need not be aligned.
#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub unsafe extern "C" fn we_trees_over(
    seed: u64,
    cells: u32,
    kind: u32,
    face: u32,
    x: u32,
    z: u32,
    across: u32,
    out: *mut i32,
    capacity: u32,
) -> i32 {
    if out.is_null() {
        return WE_ERR_NULL;
    }
    let (Some(sphere), Some(kind), Some(face)) = (
        CubeSphere::try_new(cells),
        PlanetKind::from_index(kind),
        u8::try_from(face).ok().and_then(Face::from_index),
    ) else {
        return WE_ERR_INVALID;
    };
    if across > cells || x > cells - across || z > cells - across {
        return WE_ERR_INVALID;
    }
    guard(|| {
        let terrain = Terrain::new(seed, kind, sphere);
        let trees = trees_over(sphere, terrain, face, x, z, across);
        if trees.len() > capacity as usize {
            return WE_ERR_INVALID;
        }
        for (i, tree) in trees.iter().enumerate() {
            let biome = i32::from(tree.biome.index());
            let ints: [i32; WE_TREE_INTS] = [tree.x, tree.z, tree.ground, tree.tall, biome];
            // SAFETY: the caller guarantees room for `capacity` trees.
            unsafe {
                out.cast::<[i32; WE_TREE_INTS]>()
                    .add(i)
                    .write_unaligned(ints)
            };
        }
        trees.len() as i32
    })
}

/// The clouds over `face` in the `epoch`th moment (`we_planet::clouds`): 1,024 × 1,024 bytes, row by row, and then the
/// coarser levels down to 8 × 8.
///
/// Returns `WE_OK`, `WE_ERR_NULL` for a null output, or `WE_ERR_INVALID` if there is no such face or `capacity` is less
/// than the 1,398,080 bytes needed.
///
/// # Safety
/// `out` must be valid for writing `capacity` bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_clouds(
    seed: u64,
    face: u32,
    epoch: i64,
    out: *mut u8,
    capacity: u32,
) -> i32 {
    if out.is_null() {
        return WE_ERR_NULL;
    }
    let Some(face) = u8::try_from(face).ok().and_then(Face::from_index) else {
        return WE_ERR_INVALID;
    };
    if (capacity as usize) < CLOUD_BYTES {
        return WE_ERR_INVALID;
    }
    guard(|| {
        let clouds = we_planet::clouds(seed, face, epoch);
        // SAFETY: the caller guarantees room for `capacity` bytes, and there are no more than that.
        unsafe { std::ptr::copy_nonoverlapping(clouds.as_ptr(), out, clouds.len()) };
        WE_OK
    })
}

/// The quads a tile is drawn with (`we_planet::tile_quads`), 4 `u32`s each (`we_planet::Quad::pack`).
///
/// `shapes` are 66 × 66 columns of a tile of `level`, row by row, 3 numbers each (`we_planet::Shape`): how high the top of
/// the column is, where its leaves begin and how high the ground is under them. `paints` are 5 colours (0xRRGGBB) of each
/// (`we_planet::Paint`): of its top and its sides, the ground's, and below. `parent_shapes` and `parent_paints` are 34 × 34 of
/// the next coarser level: those over the same ground, and one more on every side.
///
/// Returns how many quads it wrote, at most [`WE_FAR_MAX_QUADS`]; `WE_ERR_NULL` for a null pointer; or
/// `WE_ERR_INVALID` if there are more than `capacity`.
///
/// # Safety
/// The inputs must be valid for reading that many values and `out` for writing `4 * capacity` `u32`s, all of them
/// aligned as their types are.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_far_quads(
    level: u32,
    shapes: *const i16,
    paints: *const u32,
    parent_shapes: *const i16,
    parent_paints: *const u32,
    out: *mut u32,
    capacity: u32,
) -> i32 {
    if shapes.is_null()
        || paints.is_null()
        || parent_shapes.is_null()
        || parent_paints.is_null()
        || out.is_null()
    {
        return WE_ERR_NULL;
    }
    // SAFETY: the caller guarantees that many values, aligned; shapes and paints are nothing but those (`repr(C)`).
    let surface = |shapes: *const i16, paints: *const u32, columns| unsafe {
        Surface {
            shapes: std::slice::from_raw_parts(shapes.cast::<Shape>(), columns),
            paints: std::slice::from_raw_parts(paints.cast::<Paint>(), columns),
        }
    };
    guard(|| {
        let own = surface(shapes, paints, COLUMNS);
        let parent = surface(parent_shapes, parent_paints, PARENT_COLUMNS);
        let quads = tile_quads(level, own, parent);
        if quads.len() > capacity as usize {
            return WE_ERR_INVALID;
        }
        // SAFETY: the caller guarantees room for `capacity` quads.
        let out = unsafe { std::slice::from_raw_parts_mut(out.cast::<[u32; 4]>(), quads.len()) };
        for (place, quad) in out.iter_mut().zip(&quads) {
            *place = quad.pack();
        }
        quads.len() as i32
    })
}

/// Where grid points of a face point to from the middle of the planet (`we_frames::CubeSphere::direction`): `points`
/// has `count` pairs of x and z, `out` gets as many unit vectors along the planet's own axes.
///
/// Returns `WE_OK`, `WE_ERR_NULL` for a null pointer with points to work out, or `WE_ERR_INVALID` for a bad `cells` or
/// face.
///
/// # Safety
/// `points` must be valid for reading `2 * count` `f64`s and `out` for writing `3 * count`. Neither needs to be aligned.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn we_sphere_directions(
    cells: u32,
    face: u32,
    count: u32,
    points: *const f64,
    out: *mut f64,
) -> i32 {
    if count > 0 && (points.is_null() || out.is_null()) {
        return WE_ERR_NULL;
    }
    let (Some(sphere), Some(face)) = (
        CubeSphere::try_new(cells),
        u8::try_from(face).ok().and_then(Face::from_index),
    ) else {
        return WE_ERR_INVALID;
    };
    guard(|| {
        for i in 0..count as usize {
            // SAFETY: the caller guarantees `count` points and as many results.
            unsafe {
                let x = points.add(2 * i).read_unaligned();
                let z = points.add(2 * i + 1).read_unaligned();
                let direction = sphere.direction(face, x, z).to_array();
                for (axis, value) in direction.into_iter().enumerate() {
                    out.add(3 * i + axis).write_unaligned(value);
                }
            }
        }
        WE_OK
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::ptr::{null, null_mut};
    use we_planet::{Quad, TileData};

    fn tile(level: u32, x: u32, z: u32) -> (i32, TileData) {
        let mut data = TileData {
            heights: vec![0; COLUMNS],
            cover: vec![0; COLUMNS],
            hollow: vec![0; COLUMNS],
            crown: vec![0; COLUMNS],
        };
        let (h, c) = (data.heights.as_mut_ptr(), data.cover.as_mut_ptr());
        let (o, l) = (data.hollow.as_mut_ptr(), data.crown.as_mut_ptr());
        let status = unsafe { we_far_tile(42, 16_384, 0, 1, level, x, z, h, c, o, l) };
        (status, data)
    }

    #[test]
    fn tiles_match_we_planet() {
        let sphere = CubeSphere::new(16_384);
        let terrain = Terrain::new(42, PlanetKind::Terrestrial, sphere);
        for (level, x, z) in [(3, 4, 5), (0, 100, 78)] {
            let face = Face::E1;
            let id = TileId { face, level, x, z };
            let real = fill_tile(sphere, terrain, id).unwrap();
            assert_eq!(tile(level, x, z), (WE_OK, real));
        }
        assert_eq!(tile(9, 0, 0).0, WE_ERR_INVALID);
        assert_eq!(tile(3, 32, 0).0, WE_ERR_INVALID);
        let status = unsafe {
            we_far_tile(
                42,
                16_384,
                0,
                1,
                0,
                0,
                0,
                null_mut(),
                null_mut(),
                null_mut(),
                null_mut(),
            )
        };
        assert_eq!(status, WE_ERR_NULL);
        let (mut h, mut c, mut o) = (vec![0; COLUMNS], vec![0; COLUMNS], vec![0; COLUMNS]);
        let mut l = vec![0; COLUMNS];
        for (cells, kind, face) in [(16_000, 0, 0), (16_384, 2, 0), (16_384, 0, 6), (7, 0, 0)] {
            let status = unsafe {
                we_far_tile(
                    1,
                    cells,
                    kind,
                    face,
                    0,
                    0,
                    0,
                    h.as_mut_ptr(),
                    c.as_mut_ptr(),
                    o.as_mut_ptr(),
                    l.as_mut_ptr(),
                )
            };
            assert_eq!(status, WE_ERR_INVALID, "{cells} {kind} {face}");
        }
    }

    #[test]
    fn trees_match_we_planet() {
        let sphere = CubeSphere::new(16_384);
        let terrain = Terrain::new(42, PlanetKind::Terrestrial, sphere);
        // Somewhere there is a wood.
        let (x, trees) = (0..256)
            .map(|i| {
                (
                    i * 64,
                    trees_over(sphere, terrain, Face::E1, i * 64, 5_000, 32),
                )
            })
            .find(|(_, trees)| trees.len() > 5)
            .unwrap();
        let mut out = [0; 200 * WE_TREE_INTS];
        let mut call = |face, x, z, across, capacity| unsafe {
            we_trees_over(
                42,
                16_384,
                0,
                face,
                x,
                z,
                across,
                out.as_mut_ptr(),
                capacity,
            )
        };
        assert_eq!(call(1, x, 5_000, 32, 3), WE_ERR_INVALID);
        assert_eq!(call(6, x, 5_000, 32, 200), WE_ERR_INVALID);
        assert_eq!(call(1, 16_380, 5_000, 32, 200), WE_ERR_INVALID);
        assert_eq!(call(1, x, 5_000, 20_000, 200), WE_ERR_INVALID);
        assert_eq!(call(1, x, 5_000, 32, 200), trees.len() as i32);
        for (tree, ints) in trees.iter().zip(out.chunks_exact(WE_TREE_INTS)) {
            let biome = i32::from(tree.biome.index());
            assert_eq!(ints, [tree.x, tree.z, tree.ground, tree.tall, biome]);
        }
        let status = unsafe { we_trees_over(42, 16_384, 0, 1, x, 0, 32, null_mut(), 9) };
        assert_eq!(status, WE_ERR_NULL);
    }

    #[test]
    fn quads_come_back_packed() {
        // Top, leaves and ground of steps, one after the other.
        let shapes: Vec<i16> = (0..COLUMNS)
            .flat_map(|i| [(i % TILE_DATA / 9) as i16; 3])
            .collect();
        let paints = vec![0x123456; 5 * COLUMNS];
        let parent = vec![3; 3 * PARENT_COLUMNS];
        let call = |out: &mut Vec<u32>, shapes: *const i16| unsafe {
            we_far_quads(
                2,
                shapes,
                paints.as_ptr(),
                parent.as_ptr(),
                paints.as_ptr(),
                out.as_mut_ptr(),
                out.len() as u32 / 4,
            )
        };
        let mut out = vec![u32::MAX; WE_FAR_MAX_QUADS * 4];
        let count = call(&mut out, shapes.as_ptr());
        assert!(count > 16);
        let quads: Vec<Quad> = out[..count as usize * 4]
            .chunks_exact(4)
            .map(|w| Quad::unpack([w[0], w[1], w[2], w[3]]))
            .collect();
        assert!(quads.iter().all(|q| q.color == [0x123456; 2]));
        assert!(out[count as usize * 4..].iter().all(|w| *w == u32::MAX));
        assert_eq!(call(&mut vec![0; 40], shapes.as_ptr()), WE_ERR_INVALID);
        assert_eq!(call(&mut out, null()), WE_ERR_NULL);
    }

    #[test]
    fn directions_match_we_frames() {
        let points = [0.0, 0.0, 8_192.0, 8_192.0, 1_000.5, 16_384.0];
        let mut out = [f64::NAN; 9];
        let status =
            unsafe { we_sphere_directions(16_384, 4, 3, points.as_ptr(), out.as_mut_ptr()) };
        assert_eq!(status, WE_OK);
        let sphere = CubeSphere::new(16_384);
        for (point, there) in points.chunks_exact(2).zip(out.chunks_exact(3)) {
            let real = sphere.direction(Face::from_index(4).unwrap(), point[0], point[1]);
            assert_eq!(real.to_array(), there);
        }
        let bad = |cells, face, count, points: *const f64| unsafe {
            we_sphere_directions(cells, face, count, points, null_mut())
        };
        assert_eq!(bad(16_384, 0, 0, null()), WE_OK);
        assert_eq!(bad(16_384, 0, 1, null()), WE_ERR_NULL);
        assert_eq!(bad(16_384, 6, 0, null()), WE_ERR_INVALID);
        assert_eq!(bad(3, 0, 0, null()), WE_ERR_INVALID);
    }

    #[test]
    fn clouds_come_across() {
        let mut out = vec![0; CLOUD_BYTES];
        assert_eq!(CLOUD_BYTES, 1_398_080);
        let mut call =
            |face, capacity| unsafe { we_clouds(42, face, -7, out.as_mut_ptr(), capacity) };
        assert_eq!(call(6, CLOUD_BYTES as u32), WE_ERR_INVALID);
        assert_eq!(call(2, CLOUD_BYTES as u32 - 1), WE_ERR_INVALID);
        assert_eq!(call(2, CLOUD_BYTES as u32), WE_OK);
        assert!(out == we_planet::clouds(42, Face::E2, -7));
        assert_eq!(unsafe { we_clouds(42, 2, 0, null_mut(), 0) }, WE_ERR_NULL);
    }
}
