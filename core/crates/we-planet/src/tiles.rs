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
/// [`TileData::cover`]: under the leaves is the trunk.
pub const TRUNK: u8 = 0x40;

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
    /// The [`Biome`]'s index, and [`LEAVES`] and [`TRUNK`] where a tree is.
    pub cover: Vec<u8>,
    /// How far below the top of a tree the ground is, or its trunk's top. 0 elsewhere, and for whole woods.
    pub hollow: Vec<u8>,
    /// How far down from its top a tree has leaves. No more than it is hollow: that is where they reach the ground, or
    /// sit on the trunk.
    pub crown: Vec<u8>,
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

/// The columns of a tile, or `None` if there is no such tile.
pub fn fill_tile(sphere: CubeSphere, terrain: Terrain, id: TileId) -> Option<TileData> {
    let top = top_level(sphere.cells())?;
    if id.level > top || id.x >> (top - id.level) != 0 || id.z >> (top - id.level) != 0 {
        return None;
    }
    let mut data = TileData {
        heights: vec![0; TILE_DATA * TILE_DATA],
        cover: vec![0; TILE_DATA * TILE_DATA],
        hollow: vec![0; TILE_DATA * TILE_DATA],
        crown: vec![0; TILE_DATA * TILE_DATA],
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
            let at = row * TILE_DATA + column;
            data.heights[at] = ground as i16;
            data.cover[at] = here.biome.index();
            if id.level >= CANOPY {
                if let Some(canopy) = canopy_height(terrain, here.biome) {
                    data.heights[at] += canopy as i16;
                    data.cover[at] |= LEAVES;
                }
                continue;
            }
            let flat = id.level > 0;
            let tree = tree_over(terrain, sphere.cells(), face, (x, z), here.biome, flat);
            if let Some(tree) = tree {
                data.heights[at] += tree.top as i16;
                data.cover[at] |= LEAVES | if tree.trunk > 0 { TRUNK } else { 0 };
                data.hollow[at] = (tree.top - tree.trunk) as u8;
                data.crown[at] = (tree.top - tree.leaves.max(tree.trunk)) as u8;
            }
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
    /// How many blocks of leaves they have from the top down, or 0 if they have them down to [`LOWEST_LEAVES`].
    crown: i32,
    /// How high they are over the ground from far away, where that between them counts too.
    canopy: i32,
}

/// How far above the ground the lowest leaves of any tree are.
const LOWEST_LEAVES: i32 = 2;

/// About as many trees as Minecraft plants there: 10 in a chunk of forest or taiga, 50 in one of jungle (many of them
/// bushes), 1 in one of savanna.
fn trees(biome: Biome) -> Option<Trees> {
    let (spacing, radius, height, more, edge, crown, canopy) = match biome {
        Biome::Forest => (6, 2, 5, 3, 2, 4, 3),
        Biome::Taiga => (6, 2, 7, 4, 4, 0, 3),
        Biome::Jungle => (4, 2, 4, 8, 2, 4, 6),
        Biome::Savanna => (14, 3, 6, 2, 0, 2, 2),
        _ => return None,
    };
    Some(Trees {
        spacing,
        radius,
        height,
        more,
        edge,
        crown,
        canopy,
    })
}

/// How far above the ground a wood is from far away, or `None` where there is none.
fn canopy_height(terrain: Terrain, biome: Biome) -> Option<i32> {
    if terrain.kind() != PlanetKind::Terrestrial {
        return None;
    }
    trees(biome).map(|kind| kind.canopy)
}

/// No trunk stands this close to a face's edge, so that no crown reaches over it.
pub const EDGE: i64 = 3;

/// Where the trees of a biome may be on a face: one in every square of `spacing` blocks.
struct Planted<'a> {
    kind: &'a Trees,
    biome: Biome,
    seed: u64,
    cells: i64,
}

impl Planted<'_> {
    /// Calls `each` with the trunk's x and z and how tall the tree is, for all whose crowns reach into the columns from
    /// `x0` up to `x1` and from `z0` up to `z1`.
    fn reaching(
        &self,
        [x0, x1]: [i64; 2],
        [z0, z1]: [i64; 2],
        mut each: impl FnMut(i64, i64, i32),
    ) {
        let Trees {
            spacing, radius, ..
        } = *self.kind;
        let squares = |from: i64, to: i64| {
            (from - radius).div_euclid(spacing)..=(to - 1 + radius).div_euclid(spacing)
        };
        let planted = EDGE..self.cells - EDGE;
        for square_z in squares(z0, z1) {
            for square_x in squares(x0, x1) {
                let hash = hash3(self.seed, square_x, square_z, i64::from(self.biome.index()));
                let x = square_x * spacing + (hash % spacing as u64) as i64;
                let z = square_z * spacing + ((hash >> 16) % spacing as u64) as i64;
                if planted.contains(&x)
                    && planted.contains(&z)
                    && (x0 - radius..x1 + radius).contains(&x)
                    && (z0 - radius..z1 + radius).contains(&z)
                {
                    let tall = self.kind.height + (hash >> 32) % (self.kind.more + 1);
                    each(x, z, tall as i32);
                }
            }
        }
    }
}

fn tree_seed(terrain: Terrain, face: Face) -> u64 {
    layer_seed(terrain.seed(), 100 + u64::from(face.index()))
}

/// What there is of trees over a column, in blocks above the ground: the top of the highest leaves, where they begin, and
/// how high the trunk goes, if there is one.
#[derive(Clone, Copy, Debug, Default)]
struct Over {
    top: i32,
    leaves: i32,
    trunk: i32,
}

/// The tree over a column, or `None` where there is none. The tops of `flat` trees are.
fn tree_over(
    terrain: Terrain,
    cells: u32,
    face: Face,
    (x, z): (i64, i64),
    biome: Biome,
    flat: bool,
) -> Option<Over> {
    if terrain.kind() != PlanetKind::Terrestrial {
        return None;
    }
    let kind = trees(biome)?;
    let planted = Planted {
        kind: &kind,
        biome,
        seed: tree_seed(terrain, face),
        cells: i64::from(cells),
    };
    let mut over: Option<Over> = None;
    planted.reaching([x, x + 1], [z, z + 1], |trunk_x, trunk_z, tall| {
        let (dx, dz) = ((x - trunk_x).abs(), (z - trunk_z).abs());
        // Without the corners, crowns look round.
        if dx + dz == 2 * kind.radius {
            return;
        }
        let lower = if flat {
            kind.edge / 2
        } else if dx.max(dz) == kind.radius {
            kind.edge
        } else {
            0
        };
        let top = (tall - lower).max(2);
        let leaves = if kind.crown > 0 {
            tall - kind.crown
        } else {
            LOWEST_LEAVES
        };
        let over = over.get_or_insert_default();
        if top > over.top {
            over.top = top;
            over.leaves = leaves.min(top - 1);
        }
        if dx + dz == 0 {
            over.trunk = tall.min(top) - 1;
        }
    });
    over
}

/// A tree: where its trunk is on its face, how high the ground is there ([`crate::Column::height_block`]), how many
/// blocks the tree is tall, and the biome it belongs to.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Tree {
    pub x: i32,
    pub z: i32,
    pub ground: i32,
    pub tall: i32,
    pub biome: Biome,
}

/// All trees with leaves over the `across` × `across` columns of `face` from (`x`, `z`) on: the ones that tiles of level 0
/// show. They only depend on the place, so whoever plants them gets the same ones.
pub fn trees_over(
    sphere: CubeSphere,
    terrain: Terrain,
    face: Face,
    x: u32,
    z: u32,
    across: u32,
) -> Vec<Tree> {
    let mut found = Vec::new();
    if terrain.kind() != PlanetKind::Terrestrial {
        return found;
    }
    let (x, z, across) = (i64::from(x), i64::from(z), i64::from(across));
    for biome in Biome::ALL {
        let Some(kind) = trees(biome) else {
            continue;
        };
        let planted = Planted {
            kind: &kind,
            biome,
            seed: tree_seed(terrain, face),
            cells: i64::from(sphere.cells()),
        };
        planted.reaching([x, x + across], [z, z + across], |x, z, tall| {
            let here = terrain.sample(sphere.direction(face, x as f64 + 0.5, z as f64 + 0.5));
            if here.biome == biome {
                found.push(Tree {
                    x: x as i32,
                    z: z as i32,
                    ground: here.height_block(),
                    tall,
                    biome,
                });
            }
        });
    }
    found
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashSet;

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
        assert!(fill_tile(sphere, terrain, id(Face::E1, 8, 0, 0)).is_some());
        assert!(fill_tile(sphere, terrain, id(Face::E1, 8, 1, 0)).is_none());
        assert!(fill_tile(sphere, terrain, id(Face::E1, 0, 255, 255)).is_some());
        assert!(fill_tile(sphere, terrain, id(Face::E1, 0, 0, 256)).is_none());
        assert!(fill_tile(sphere, terrain, id(Face::E1, 9, 0, 0)).is_none());
    }

    /// Every cell is the real ground of the column it stands for, with a tree of its biome on it or without.
    #[test]
    fn every_level_shows_real_columns() {
        let (sphere, terrain) = home();
        for level in 0..=8 {
            let (x, z) = ((255 >> level) / 2, (255 >> level) / 3);
            let tile = fill_tile(sphere, terrain, id(Face::E1, level, x, z)).unwrap();
            for at in (0..tile.heights.len()).step_by(7) {
                let cell = |tile: u32, i: usize| i64::from(tile * 64) + i as i64 - 1;
                let (i, j) = (cell(x, at % TILE_DATA), cell(z, at / TILE_DATA));
                let Some((face, bx, bz)) = column_of(sphere, Face::E1, level, i, j) else {
                    continue;
                };
                let real = terrain.sample(sphere.direction(face, bx as f64 + 0.5, bz as f64 + 0.5));
                let above = i32::from(tile.heights[at]) - real.height_block();
                assert_eq!(tile.cover[at] & !(LEAVES | TRUNK), real.biome.index());
                let leaves = tile.cover[at] & LEAVES != 0;
                match trees(real.biome) {
                    Some(kind) if level >= CANOPY => {
                        assert!(leaves);
                        assert_eq!(above, kind.canopy);
                    }
                    Some(kind) if leaves => {
                        assert!((2..=(kind.height + kind.more) as i32).contains(&above));
                        // From the top down: leaves, and then nothing, the trunk, or the ground.
                        let (hollow, crown) = (tile.hollow[at] as i32, tile.crown[at] as i32);
                        assert!(crown > 0 && crown <= hollow && hollow <= above);
                        let trunk = tile.cover[at] & TRUNK != 0;
                        assert_eq!(trunk, hollow < above, "{above} {hollow}");
                        assert!(!trunk || crown == hollow);
                    }
                    _ => assert!(above == 0 && !leaves),
                }
            }
        }
    }

    /// The trees over a piece of ground are those that its tile shows, and pieces of it agree on them.
    #[test]
    fn trees_are_where_tiles_show_leaves() {
        let (sphere, terrain) = home();
        let (mut found, mut at_edge) = (0, 0);
        for (face, x, z) in [
            (Face::E0, 0, 90),
            (Face::E1, 255, 60),
            (Face::E2, 100, 0),
            (Face::E3, 80, 255),
            (Face::E1, 40, 90),
            (Face::North, 0, 128),
            (Face::North, 128, 255),
            (Face::South, 0, 70),
        ] {
            let tile = fill_tile(sphere, terrain, id(face, 0, x, z)).unwrap();
            let all = trees_over(sphere, terrain, face, x * 64, z * 64, 64);
            for tree in &all {
                assert!((EDGE..16_384 - EDGE).contains(&i64::from(tree.x)));
                assert!((EDGE..16_384 - EDGE).contains(&i64::from(tree.z)));
                let (i, j) = (tree.x - (x * 64) as i32, tree.z - (z * 64) as i32);
                if (0..64).contains(&i) && (0..64).contains(&j) {
                    let at = (j + 1) as usize * TILE_DATA + (i + 1) as usize;
                    assert_eq!(tile.cover[at], tree.biome.index() | LEAVES | TRUNK);
                    assert!(i32::from(tile.heights[at]) >= tree.ground + tree.tall);
                    found += 1;
                    at_edge += i32::from(!(16..16_368).contains(&tree.x));
                    at_edge += i32::from(!(16..16_368).contains(&tree.z));
                }
            }
            for (dx, dz) in [(0, 0), (16, 48), (48, 16)] {
                let part = trees_over(sphere, terrain, face, x * 64 + dx, z * 64 + dz, 16);
                assert!(part.iter().all(|tree| all.contains(tree)));
                // Those whose trunk is on it are all there.
                let on = |v: i32, from: u32| (from as i32..from as i32 + 16).contains(&v);
                for tree in &all {
                    if on(tree.x, x * 64 + dx) && on(tree.z, z * 64 + dz) {
                        assert!(part.contains(tree));
                    }
                }
            }
        }
        assert!(
            found > 100 && at_edge > 10,
            "{found} trees, {at_edge} at edges"
        );
        let moon = Terrain::new(42, PlanetKind::Barren, sphere);
        assert!(trees_over(sphere, moon, Face::E1, 0, 0, 64).is_empty());
    }

    #[test]
    fn the_cells_around_a_tile_are_its_neighbours_own() {
        let (sphere, terrain) = home();
        for level in [0, 3, 7] {
            let last = (256 >> level) - 1;
            for face in Face::ALL {
                // A tile at the eastern edge of the face, and whatever tile lies beyond it.
                let here = fill_tile(sphere, terrain, id(face, level, last, last / 2)).unwrap();
                for j in [0usize, 20, 63] {
                    let row = i64::from(last / 2) * 64 + j as i64;
                    let (there, x, z) =
                        column_of(sphere, face, level, i64::from(last + 1) * 64, row).unwrap();
                    assert_ne!(there, face);
                    let (i, k) = ((x >> level) as u32, (z >> level) as u32);
                    let tile =
                        fill_tile(sphere, terrain, id(there, level, i / 64, k / 64)).unwrap();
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
    fn forests_have_trees() {
        let (sphere, terrain) = home();
        let (mut leaves, mut wood, mut high) = (0u32, 0u32, 0);
        for x in (0..256).step_by(13) {
            for z in (0..256).step_by(13) {
                let tile = fill_tile(sphere, terrain, id(Face::E1, 0, x, z)).unwrap();
                for (cover, height) in tile.cover.iter().zip(&tile.heights) {
                    if cover & !(LEAVES | TRUNK) == Biome::Forest.index() {
                        wood += 1;
                        leaves += u32::from(cover & LEAVES != 0);
                    }
                    if cover & LEAVES != 0 {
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
