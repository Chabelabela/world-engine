//! Tiles of the far terrain (M4): the ground beyond the chunks, and planets seen from space.
//!
//! Each face is a quadtree. A tile is [`TILE`] × [`TILE`] cells, and a cell of level `l` is `2^l` blocks across. A cell
//! stands for one real column, the block just south-east of its middle, so whatever is known about that column (what
//! was built there, for one) can take its place, and every level shows real heights.

use crate::hash::{hash3, layer_seed};
use crate::terrain::{Biome, PlanetKind, Terrain};
use we_frames::{CubeSphere, Face};

/// Cells across a tile.
pub const TILE: usize = 64;
/// Cells across a tile's data: the tile and one more cell on every side.
pub const TILE_DATA: usize = TILE + 2;
/// [`TileData::cover`]: the column's highest block is a leaf of the trees of its biome.
pub const LEAVES: u8 = 0x20;

/// One tile: `x` and `z` count tiles of its level from the face's north-west corner.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct TileId {
    pub face: Face,
    pub level: u32,
    pub x: u32,
    pub z: u32,
}

/// From this level on, cells are too large for single trees: woods are drawn as one, [`LEAVES`] on all of it.
pub const CANOPY: u32 = 2;

/// The level of the tiles that cover a whole face, or `None` if faces of `cells` blocks have no quadtree.
pub fn top_level(cells: u32) -> Option<u32> {
    let across = cells / TILE as u32;
    (cells.is_power_of_two() && across > 0).then(|| across.trailing_zeros())
}

/// What a tile's columns are, row by row, with one more cell on every side.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TileData {
    /// The highest block's top, in metres above the datum. Under water it is the sea floor's.
    pub heights: Vec<i16>,
    /// The [`Biome`]'s index, and [`LEAVES`] where a tree is.
    pub cover: Vec<u8>,
}

/// The column cell (`i`, `j`) of a level stands for. Cells may be up to a face's width off it: they are the
/// neighbour's then. `None` beyond a corner of the cube.
pub fn column_of(
    sphere: CubeSphere,
    face: Face,
    level: u32,
    i: i64,
    j: i64,
) -> Option<(Face, i64, i64)> {
    let across = 1i64 << level;
    let cells = i64::from(sphere.cells());
    let on_face = |v: i64| (0..cells / across).contains(&v);
    let (face, i, j) = if on_face(i) && on_face(j) {
        (face, i, j)
    } else {
        // Whole cells fold onto whole cells: their north-west block and the one across tell which.
        let (a, ax, az, _) = sphere.fold_cell(face, i * across, j * across)?;
        let (b, bx, bz, _) = sphere.fold_cell(face, (i + 1) * across - 1, (j + 1) * across - 1)?;
        (a == b).then_some((a, ax.min(bx) / across, az.min(bz) / across))?
    };
    Some((face, i * across + across / 2, j * across + across / 2))
}

/// The columns of a tile, or `None` if there is no such tile. No trees stand within `bare` blocks of a face's edge.
pub fn fill_tile(sphere: CubeSphere, terrain: Terrain, id: TileId, bare: u32) -> Option<TileData> {
    let top = top_level(sphere.cells())?;
    if id.level > top || id.x >> (top - id.level) != 0 || id.z >> (top - id.level) != 0 {
        return None;
    }
    let mut data = TileData {
        heights: vec![0; TILE_DATA * TILE_DATA],
        cover: vec![0; TILE_DATA * TILE_DATA],
    };
    let first = |v: u32| i64::from(v) * TILE as i64 - 1;
    for row in 0..TILE_DATA {
        for column in 0..TILE_DATA {
            let (i, j) = (first(id.x) + column as i64, first(id.z) + row as i64);
            // Beyond a corner there is no cell. Nothing is drawn there, but the data has to say something.
            let (face, x, z) =
                column_of(sphere, id.face, id.level, i, j).unwrap_or((id.face, 0, 0));
            let here = terrain.sample(sphere.direction(face, x as f64 + 0.5, z as f64 + 0.5));
            let ground = here.height_block();
            let tree = if id.level < CANOPY {
                let flat = id.level > 0;
                tree_height(
                    terrain,
                    sphere.cells(),
                    face,
                    (x, z),
                    here.biome,
                    bare,
                    flat,
                )
            } else {
                canopy_height(terrain, sphere.cells(), x, z, here.biome, bare)
            };
            let at = row * TILE_DATA + column;
            data.heights[at] = (ground + tree.unwrap_or(0)) as i16;
            data.cover[at] = here.biome.index() | if tree.is_some() { LEAVES } else { 0 };
        }
    }
    Some(data)
}

/// The kind of tree that stands for a biome's own: one in every square of `spacing` blocks, `radius` blocks of leaves
/// around its trunk, and `height` blocks and up to `more` tall.
struct Trees {
    spacing: i64,
    radius: i64,
    height: u64,
    more: u64,
    /// How many blocks lower the leaves at the edge are than those beside the trunk.
    edge: i32,
    /// How high they are over the ground from far away, where that between them counts too.
    canopy: i32,
}

/// About as many trees as Minecraft plants there: 10 in a chunk of forest or taiga, 50 in one of jungle (many of them
/// bushes), 1 in one of savanna.
fn trees(biome: Biome) -> Option<Trees> {
    let (spacing, radius, height, more, edge, canopy) = match biome {
        Biome::Forest => (6, 2, 5, 3, 2, 3),
        Biome::Taiga => (6, 2, 7, 4, 4, 3),
        Biome::Jungle => (4, 2, 4, 8, 2, 6),
        Biome::Savanna => (14, 3, 6, 2, 0, 2),
        _ => return None,
    };
    Some(Trees {
        spacing,
        radius,
        height,
        more,
        edge,
        canopy,
    })
}

/// How far above the ground a wood is from far away, or `None` where there is none.
fn canopy_height(
    terrain: Terrain,
    cells: u32,
    x: i64,
    z: i64,
    biome: Biome,
    bare: u32,
) -> Option<i32> {
    let planted = i64::from(bare)..i64::from(cells) - i64::from(bare);
    if terrain.kind() != PlanetKind::Terrestrial || !planted.contains(&x) || !planted.contains(&z) {
        return None;
    }
    trees(biome).map(|kind| kind.canopy)
}

/// How far above the ground the leaves over a column are, or `None` where there are none. The tops of `flat` trees are.
fn tree_height(
    terrain: Terrain,
    cells: u32,
    face: Face,
    (x, z): (i64, i64),
    biome: Biome,
    bare: u32,
    flat: bool,
) -> Option<i32> {
    if terrain.kind() != PlanetKind::Terrestrial {
        return None;
    }
    let kind = trees(biome)?;
    let planted = i64::from(bare)..i64::from(cells) - i64::from(bare);
    let seed = layer_seed(terrain.seed(), 100 + u64::from(face.index()));
    let mut highest = None;
    for square_z in
        (z - kind.radius).div_euclid(kind.spacing)..=(z + kind.radius).div_euclid(kind.spacing)
    {
        for square_x in
            (x - kind.radius).div_euclid(kind.spacing)..=(x + kind.radius).div_euclid(kind.spacing)
        {
            let hash = hash3(seed, square_x, square_z, i64::from(biome.index()));
            let trunk_x = square_x * kind.spacing + (hash % kind.spacing as u64) as i64;
            let trunk_z = square_z * kind.spacing + ((hash >> 16) % kind.spacing as u64) as i64;
            let (dx, dz) = ((x - trunk_x).abs(), (z - trunk_z).abs());
            let away = dx.max(dz);
            // Without the corners, crowns look round.
            if away > kind.radius
                || dx + dz == 2 * kind.radius
                || !planted.contains(&trunk_x)
                || !planted.contains(&trunk_z)
            {
                continue;
            }
            let tall = (kind.height + (hash >> 32) % (kind.more + 1)) as i32;
            let lower = if flat {
                kind.edge / 2
            } else if away == kind.radius {
                kind.edge
            } else {
                0
            };
            let leaves = (tall - lower).max(2);
            highest = highest.max(Some(leaves));
        }
    }
    highest
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashSet;

    const BARE: u32 = 144;

    fn home() -> (CubeSphere, Terrain) {
        let sphere = CubeSphere::new(16_384);
        (sphere, Terrain::new(42, PlanetKind::Terrestrial, sphere))
    }

    fn id(face: Face, level: u32, x: u32, z: u32) -> TileId {
        TileId { face, level, x, z }
    }

    #[test]
    fn tiles_of_a_face_end_in_one() {
        assert_eq!(top_level(16_384), Some(8));
        assert_eq!(top_level(4_096), Some(6));
        assert_eq!(top_level(64), Some(0));
        assert_eq!(top_level(32), None);
        assert_eq!(top_level(16_000), None);
        let (sphere, terrain) = home();
        assert!(fill_tile(sphere, terrain, id(Face::E1, 8, 0, 0), BARE).is_some());
        assert!(fill_tile(sphere, terrain, id(Face::E1, 8, 1, 0), BARE).is_none());
        assert!(fill_tile(sphere, terrain, id(Face::E1, 0, 255, 255), BARE).is_some());
        assert!(fill_tile(sphere, terrain, id(Face::E1, 0, 0, 256), BARE).is_none());
        assert!(fill_tile(sphere, terrain, id(Face::E1, 9, 0, 0), BARE).is_none());
    }

    #[test]
    fn the_finest_tiles_are_the_ground_as_generated() {
        let (sphere, terrain) = home();
        let tile = fill_tile(sphere, terrain, id(Face::E2, 0, 100, 7), 1 << 20).unwrap();
        for (row, column) in [(0, 0), (1, 1), (30, 40), (65, 65)] {
            let (x, z) = (6_400 + column as i64 - 1, 448 + row as i64 - 1);
            let real = terrain.sample(sphere.direction(Face::E2, x as f64 + 0.5, z as f64 + 0.5));
            let at = row * TILE_DATA + column;
            assert_eq!(i32::from(tile.heights[at]), real.height_block());
            assert_eq!(tile.cover[at], real.biome.index());
        }
    }

    #[test]
    fn every_level_shows_columns_of_the_finest() {
        let (sphere, terrain) = home();
        for level in 1..=8 {
            let across = 1u32 << level;
            let (x, z) = ((255 >> level) / 2, (255 >> level) / 3);
            // From far away trees are drawn differently.
            let bare = if level < CANOPY { BARE } else { 1 << 20 };
            let coarse = fill_tile(sphere, terrain, id(Face::E1, level, x, z), bare).unwrap();
            for (i, j) in [(0u32, 0u32), (17, 50), (63, 63)] {
                let block = |tile: u32, cell: u32| (tile * 64 + cell) * across + across / 2;
                let (bx, bz) = (block(x, i), block(z, j));
                let fine =
                    fill_tile(sphere, terrain, id(Face::E1, 0, bx / 64, bz / 64), bare).unwrap();
                let from = (j as usize + 1) * TILE_DATA + i as usize + 1;
                let to = (bz % 64 + 1) as usize * TILE_DATA + (bx % 64 + 1) as usize;
                // Trees have flat tops from the first level on.
                let off = (coarse.heights[from] - fine.heights[to]).abs();
                let tree = fine.cover[to] & LEAVES != 0;
                assert!(
                    off <= if tree { 2 } else { 0 },
                    "level {level} {i} {j}: {off}"
                );
                assert_eq!(coarse.cover[from], fine.cover[to]);
            }
        }
    }

    #[test]
    fn woods_are_one_from_far_away() {
        let (sphere, terrain) = home();
        let mut woods = 0;
        for face in Face::ALL {
            let with = fill_tile(sphere, terrain, id(face, 7, 0, 1), BARE).unwrap();
            let without = fill_tile(sphere, terrain, id(face, 7, 0, 1), 1 << 20).unwrap();
            for at in 0..with.heights.len() {
                let biome = Biome::from_index(without.cover[at]).unwrap();
                let (x, z) = (at % TILE_DATA, at / TILE_DATA);
                // The first cell and the last are 64 blocks from the edges, those beside them 192.
                let inside = x >= 2 && (1..TILE).contains(&z);
                let above = with.heights[at] - without.heights[at];
                match trees(biome) {
                    Some(kind) if inside => {
                        assert_eq!(i32::from(above), kind.canopy);
                        assert_eq!(with.cover[at], biome.index() | LEAVES);
                        woods += 1;
                    }
                    Some(_) if x == 1 => assert_eq!(above, 0),
                    None => assert_eq!(with.cover[at], biome.index()),
                    _ => {}
                }
            }
        }
        assert!(woods > 1_000, "{woods}");
    }

    #[test]
    fn the_cells_around_a_tile_are_its_neighbours_own() {
        let (sphere, terrain) = home();
        for level in [0, 3, 7] {
            let last = (256 >> level) - 1;
            for face in Face::ALL {
                // A tile at the eastern edge of the face, and whatever tile lies beyond it.
                let here =
                    fill_tile(sphere, terrain, id(face, level, last, last / 2), BARE).unwrap();
                for j in [0usize, 20, 63] {
                    let row = i64::from(last / 2) * 64 + j as i64;
                    let (there, x, z) =
                        column_of(sphere, face, level, i64::from(last + 1) * 64, row).unwrap();
                    assert_ne!(there, face);
                    let (i, k) = ((x >> level) as u32, (z >> level) as u32);
                    let tile =
                        fill_tile(sphere, terrain, id(there, level, i / 64, k / 64), BARE).unwrap();
                    let own = (k % 64 + 1) as usize * TILE_DATA + (i % 64 + 1) as usize;
                    let beyond = (j + 1) * TILE_DATA + TILE_DATA - 1;
                    assert_eq!(
                        here.heights[beyond], tile.heights[own],
                        "{face:?} {level} {j}"
                    );
                    assert_eq!(here.cover[beyond], tile.cover[own]);
                }
            }
        }
    }

    #[test]
    fn whole_cells_fold_onto_whole_cells() {
        let (sphere, _) = home();
        for level in 0..=8 {
            let n = 16_384i64 >> level;
            for face in Face::ALL {
                for (i, j) in [(-1, 3), (n, 3), (3, -1), (3, n), (-1, n - 1), (n, 0)] {
                    let mut seen = HashSet::new();
                    seen.insert(column_of(sphere, face, level, i, j).unwrap());
                    assert_eq!(
                        column_of(sphere, face, level, i, j),
                        seen.into_iter().next()
                    );
                    let (there, x, z) = column_of(sphere, face, level, i, j).unwrap();
                    assert_ne!(there, face);
                    let across = 1i64 << level;
                    assert_eq!(x % across, across / 2);
                    assert_eq!(z % across, across / 2);
                }
                assert_eq!(column_of(sphere, face, level, -1, -1), None);
            }
        }
    }

    #[test]
    fn forests_have_trees_and_edges_none() {
        let (sphere, terrain) = home();
        let (mut leaves, mut wood, mut high) = (0u32, 0u32, 0);
        for x in (0..256).step_by(5) {
            for z in (0..256).step_by(5) {
                let tile = fill_tile(sphere, terrain, id(Face::E1, 0, x, z), BARE).unwrap();
                let at_edge = [x, z].iter().any(|v| *v < 2 || *v > 253);
                for (cover, height) in tile.cover.iter().zip(&tile.heights) {
                    if cover & !LEAVES == Biome::Forest.index() {
                        wood += 1;
                        leaves += u32::from(cover & LEAVES != 0);
                    }
                    if cover & LEAVES != 0 {
                        assert!(!at_edge);
                        high = high.max(*height);
                    }
                }
            }
        }
        let share = f64::from(leaves) / f64::from(wood);
        assert!(
            wood > 10_000 && (0.3..0.7).contains(&share),
            "{leaves} of {wood}"
        );
        assert!(high > 6);
    }
}
