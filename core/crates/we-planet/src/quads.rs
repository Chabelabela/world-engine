//! The faces of a tile of the far terrain ([`crate::tiles`]), ready for the GPU (M4).
//!
//! Every quad has two shapes: its own, and the one the next coarser level has in its place. In between it slides from
//! one to the other, so levels meet without a gap and change without a jump.

use crate::tiles::{TILE, TILE_DATA};

/// Cells across what a tile needs of its parent: half its own, and one more on every side.
pub const PARENT_DATA: usize = TILE / 2 + 2;
/// Quads don't cross the lines between blocks of this many cells. Within one the ground is drawn as a flat piece of the
/// sphere, so that edges that meet stay on one line, however they are cut up.
pub const BLOCK: usize = 16;
/// Heights are stored with this much added, in 11 bits.
pub const HEIGHT_OFFSET: i32 = 512;
const HEIGHT_MAX: i32 = (1 << 11) - 1;

/// What is seen of the columns of a tile, row by row: `heights` of their tops in metres above the datum, and the colours
/// (0xRRGGBB) of their tops and sides.
#[derive(Clone, Copy, Debug)]
pub struct Surface<'a> {
    pub heights: &'a [i16],
    pub tops: &'a [u32],
    pub sides: &'a [u32],
}

/// Which way a quad faces.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u32)]
pub enum Facing {
    Up = 0,
    East = 1,
    West = 2,
    South = 3,
    North = 4,
}

impl Facing {
    /// The order in which a tile's quads come. Whoever looks at a tile sees its tops, one of the first two and one of the
    /// last two: mostly neighbours, which can be drawn at once.
    pub const ORDER: [Facing; 5] = [
        Facing::North,
        Facing::East,
        Facing::Up,
        Facing::West,
        Facing::South,
    ];
}

/// A quad, unpacked. `x` and `z` are the cell at its north-west end, `along_x` and `along_z` how many cells it covers.
/// `top` and `bottom` are its own heights and its parent's; those of a quad that faces up are equal.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Quad {
    pub x: u32,
    pub z: u32,
    pub along_x: u32,
    pub along_z: u32,
    pub facing: Facing,
    pub top: [i32; 2],
    pub bottom: [i32; 2],
    pub color: [u32; 2],
}

impl Quad {
    /// The 16 bytes the shader `core/far_terrain.vsh` unpacks.
    pub fn pack(self) -> [u32; 4] {
        let height = |h: i32| (h + HEIGHT_OFFSET).clamp(0, HEIGHT_MAX) as u32;
        let [top, parent_top] = self.top.map(height);
        let [bottom, parent_bottom] = self.bottom.map(height);
        [
            self.x
                | self.z << 6
                | (self.along_x - 1) << 12
                | (self.along_z - 1) << 16
                | (self.facing as u32) << 20
                | (parent_top >> 10) << 23,
            top | bottom << 11 | (parent_top & 0x3FF) << 22,
            (self.color[0] & 0xFF_FFFF) | (parent_bottom & 0xFF) << 24,
            (self.color[1] & 0xFF_FFFF) | (parent_bottom >> 8) << 24,
        ]
    }

    /// The inverse of [`Self::pack`], or `None` if no quad packs to it.
    pub fn unpack(words: [u32; 4]) -> Option<Quad> {
        let height = |h: u32| h as i32 - HEIGHT_OFFSET;
        Some(Quad {
            x: words[0] & 63,
            z: words[0] >> 6 & 63,
            along_x: (words[0] >> 12 & 15) + 1,
            along_z: (words[0] >> 16 & 15) + 1,
            facing: match words[0] >> 20 & 7 {
                0 => Facing::Up,
                1 => Facing::East,
                2 => Facing::West,
                3 => Facing::South,
                4 => Facing::North,
                _ => return None,
            },
            top: [
                height(words[1] & 0x7FF),
                height(words[1] >> 22 | (words[0] >> 23 & 1) << 10),
            ],
            bottom: [
                height(words[1] >> 11 & 0x7FF),
                height(words[2] >> 24 | (words[3] >> 24 & 7) << 8),
            ],
            color: [words[2] & 0xFF_FFFF, words[3] & 0xFF_FFFF],
        })
    }
}

/// A cell's height and one of its colours, and its parent's.
type Look = ([i32; 2], [u32; 2]);

/// The quads of a tile, by where they face ([`Facing::ORDER`]). `own` has [`TILE_DATA`]² columns: the tile's cells and one more on every side. `parent` has
/// [`PARENT_DATA`]² of the next coarser level: those over the same ground, and one more on every side.
///
/// # Panics
/// If a slice is shorter than that.
pub fn tile_quads(own: Surface, parent: Surface) -> Vec<Quad> {
    let height = |x: usize, z: usize| {
        [
            i32::from(own.heights[z * TILE_DATA + x]),
            // Cell 1 is the tile's first: cells 1 and 2 have the same parent, cell 0 the one before.
            i32::from(parent.heights[z.div_ceil(2) * PARENT_DATA + x.div_ceil(2)]),
        ]
    };
    let color = |own: &[u32], parent: &[u32], x: usize, z: usize| {
        [
            own[z * TILE_DATA + x],
            parent[z.div_ceil(2) * PARENT_DATA + x.div_ceil(2)],
        ]
    };
    let mut quads = Vec::with_capacity(2_048);
    for block_z in (0..TILE).step_by(BLOCK) {
        for block_x in (0..TILE).step_by(BLOCK) {
            tops(&mut quads, block_x, block_z, |x, z| {
                (
                    height(x + 1, z + 1),
                    color(own.tops, parent.tops, x + 1, z + 1),
                )
            });
            for facing in [Facing::East, Facing::West, Facing::South, Facing::North] {
                walls(&mut quads, block_x, block_z, facing, |x, z| {
                    let (x, z) = (x + 1, z + 1);
                    let (beside_x, beside_z) = match facing {
                        Facing::East => (x + 1, z),
                        Facing::West => (x - 1, z),
                        Facing::South => (x, z + 1),
                        _ => (x, z - 1),
                    };
                    (
                        height(x, z),
                        height(beside_x, beside_z),
                        color(own.sides, parent.sides, x, z),
                    )
                });
            }
        }
    }
    quads.sort_by_key(|quad| Facing::ORDER.iter().position(|f| *f == quad.facing));
    quads
}

/// The tops of a block of cells, as few and as large as is easily done.
fn tops(quads: &mut Vec<Quad>, x0: usize, z0: usize, look: impl Fn(usize, usize) -> Look) {
    let mut looks: [Look; BLOCK * BLOCK] = [([0; 2], [0; 2]); BLOCK * BLOCK];
    for (i, look_at) in looks.iter_mut().enumerate() {
        *look_at = look(x0 + i % BLOCK, z0 + i / BLOCK);
    }
    let mut done = [false; BLOCK * BLOCK];
    for z in 0..BLOCK {
        for x in 0..BLOCK {
            if done[z * BLOCK + x] {
                continue;
            }
            let look_here = looks[z * BLOCK + x];
            let like = |i: usize, j: usize, done: &[bool]| {
                !done[j * BLOCK + i] && looks[j * BLOCK + i] == look_here
            };
            let along_x = (x..BLOCK).take_while(|i| like(*i, z, &done)).count();
            let along_z = (z..BLOCK)
                .take_while(|j| (x..x + along_x).all(|i| like(i, *j, &done)))
                .count();
            for j in z..z + along_z {
                done[j * BLOCK + x..j * BLOCK + x + along_x].fill(true);
            }
            quads.push(Quad {
                x: (x0 + x) as u32,
                z: (z0 + z) as u32,
                along_x: along_x as u32,
                along_z: along_z as u32,
                facing: Facing::Up,
                top: look_here.0,
                bottom: look_here.0,
                color: look_here.1,
            });
        }
    }
}

/// The sides of a block of cells that face one way, where they stand out over the cell beside them: in their own shape,
/// their parent's, or both. Where they don't for a while on the way from one to the other, the quad is seen from behind,
/// and so not at all.
fn walls(
    quads: &mut Vec<Quad>,
    x0: usize,
    z0: usize,
    facing: Facing,
    look: impl Fn(usize, usize) -> ([i32; 2], [i32; 2], [u32; 2]),
) {
    let along_x = matches!(facing, Facing::South | Facing::North);
    for row in 0..BLOCK {
        let mut last: Option<Quad> = None;
        for i in 0..BLOCK {
            let (x, z) = if along_x {
                (x0 + i, z0 + row)
            } else {
                (x0 + row, z0 + i)
            };
            let (top, bottom, color) = look(x, z);
            if top[0] <= bottom[0] && top[1] <= bottom[1] {
                quads.extend(last.take());
                continue;
            }
            match &mut last {
                Some(quad) if quad.top == top && quad.bottom == bottom && quad.color == color => {
                    if along_x {
                        quad.along_x += 1;
                    } else {
                        quad.along_z += 1;
                    }
                }
                _ => {
                    quads.extend(last.replace(Quad {
                        x: x as u32,
                        z: z as u32,
                        along_x: 1,
                        along_z: 1,
                        facing,
                        top,
                        bottom,
                        color,
                    }));
                }
            }
        }
        quads.extend(last);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::hash::hash3;

    struct Ground {
        heights: Vec<i16>,
        tops: Vec<u32>,
        sides: Vec<u32>,
    }

    impl Ground {
        fn surface(&self) -> Surface<'_> {
            Surface {
                heights: &self.heights,
                tops: &self.tops,
                sides: &self.sides,
            }
        }

        fn new(across: usize, height: impl Fn(usize, usize) -> i16) -> Ground {
            let heights: Vec<i16> = (0..across * across)
                .map(|i| height(i % across, i / across))
                .collect();
            Ground {
                tops: heights.iter().map(|h| 0x10_0000 + *h as u32 % 3).collect(),
                sides: heights.iter().map(|h| 0x20_0000 + *h as u32 % 2).collect(),
                heights,
            }
        }
    }

    fn rough(seed: u64, across: usize) -> Ground {
        Ground::new(across, |x, z| {
            (hash3(seed, x as i64 / 3, z as i64 / 2, 0) % 5) as i16 - 2
        })
    }

    #[test]
    fn flat_ground_is_one_quad_a_block() {
        let own = Ground::new(TILE_DATA, |_, _| 7);
        let parent = Ground::new(PARENT_DATA, |_, _| 7);
        let quads = tile_quads(own.surface(), parent.surface());
        assert_eq!(quads.len(), (TILE / BLOCK) * (TILE / BLOCK));
        assert!(
            quads
                .iter()
                .all(|q| q.facing == Facing::Up && q.top == [7, 7])
        );
    }

    #[test]
    fn a_step_has_one_side_seen_from_below_it() {
        // High in the west, low in the east. The step is at cell 32: in the parent, at its cell 16.
        let own = Ground::new(TILE_DATA, |x, _| if x <= 32 { 9 } else { 4 });
        let parent = Ground::new(PARENT_DATA, |x, _| if x <= 16 { 9 } else { 4 });
        let quads = tile_quads(own.surface(), parent.surface());
        let sides: Vec<_> = quads.iter().filter(|q| q.facing != Facing::Up).collect();
        assert_eq!(sides.len(), TILE / BLOCK);
        for side in sides {
            assert_eq!((side.facing, side.x, side.along_z), (Facing::East, 31, 16));
            assert_eq!((side.top, side.bottom), ([9, 9], [4, 4]));
        }
    }

    /// Paints the quads back onto cells: each top is there once, and each side is as high as the step it covers.
    #[test]
    fn quads_cover_every_cell_and_every_step() {
        for seed in 0..8 {
            let (own, parent) = (rough(seed, TILE_DATA), rough(seed + 100, PARENT_DATA));
            let quads = tile_quads(own.surface(), parent.surface());
            let height = |x: usize, z: usize| {
                [
                    i32::from(own.heights[(z + 1) * TILE_DATA + x + 1]),
                    i32::from(parent.heights[(z / 2 + 1) * PARENT_DATA + x / 2 + 1]),
                ]
            };
            let order: Vec<_> = quads
                .chunk_by(|a, b| a.facing == b.facing)
                .map(|c| c[0].facing)
                .collect();
            assert_eq!(order, Facing::ORDER);
            let mut covered = vec![0; TILE * TILE];
            let mut steps = 0;
            for quad in &quads {
                assert_eq!(Quad::unpack(quad.pack()), Some(*quad));
                let (x, z) = (quad.x as usize, quad.z as usize);
                assert_eq!(x / BLOCK, (x + quad.along_x as usize - 1) / BLOCK);
                assert_eq!(z / BLOCK, (z + quad.along_z as usize - 1) / BLOCK);
                for j in z..z + quad.along_z as usize {
                    for i in x..x + quad.along_x as usize {
                        assert_eq!(quad.top, height(i, j));
                        if quad.facing == Facing::Up {
                            covered[j * TILE + i] += 1;
                        } else {
                            steps += 1;
                            let beside = match quad.facing {
                                Facing::East if i + 1 < TILE => height(i + 1, j),
                                Facing::West if i > 0 => height(i - 1, j),
                                Facing::South if j + 1 < TILE => height(i, j + 1),
                                Facing::North if j > 0 => height(i, j - 1),
                                _ => continue,
                            };
                            assert_eq!(quad.bottom, beside);
                        }
                    }
                }
            }
            assert!(covered.iter().all(|c| *c == 1));
            let mut expected = 0;
            for z in 1..=TILE {
                for x in 1..=TILE {
                    let at = |x: usize, z: usize| {
                        [
                            own.heights[z * TILE_DATA + x],
                            parent.heights[z.div_ceil(2) * PARENT_DATA + x.div_ceil(2)],
                        ]
                    };
                    let here = at(x, z);
                    for beside in [at(x + 1, z), at(x - 1, z), at(x, z + 1), at(x, z - 1)] {
                        expected += usize::from(here[0] > beside[0] || here[1] > beside[1]);
                    }
                }
            }
            assert_eq!(steps, expected);
        }
    }

    #[test]
    fn packs_the_highest_and_lowest_there_is() {
        let quad = Quad {
            x: 63,
            z: 48,
            along_x: 1,
            along_z: 16,
            facing: Facing::North,
            top: [832, 1_535],
            bottom: [-447, -512],
            color: [0xFF_FFFF, 0x01_02FE],
        };
        assert_eq!(Quad::unpack(quad.pack()), Some(quad));
        assert_eq!(Quad::unpack([7 << 20, 0, 0, 0]), None);
    }
}
