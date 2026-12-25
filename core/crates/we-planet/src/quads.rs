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
    /// The order in which a tile's quads come, before those under the ground. Whoever looks at a tile sees its tops, one of
    /// the two before and one of the two after them: mostly neighbours, which can be drawn at once.
    pub const ORDER: [Facing; 5] = [
        Facing::North,
        Facing::East,
        Facing::Up,
        Facing::West,
        Facing::South,
    ];
}

/// A quad, unpacked. `x` and `z` are the cell at its north-west end, `along_x` and `along_z` how many cells it covers.
/// `top` and `bottom` are its own heights and its parent's; those of a quad that faces up are equal. `under` quads can only
/// be seen where Minecraft's chunks cut the ground open, and from both sides.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Quad {
    pub x: u32,
    pub z: u32,
    pub along_x: u32,
    pub along_z: u32,
    pub facing: Facing,
    pub under: bool,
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
                | (parent_top >> 10) << 23
                | u32::from(self.under) << 24,
            top | bottom << 11 | (parent_top & 0x3FF) << 22,
            (self.color[0] & 0xFF_FFFF) | (parent_bottom & 0xFF) << 24,
            (self.color[1] & 0xFF_FFFF) | (parent_bottom >> 8) << 24,
        ]
    }

    /// The inverse of [`Self::pack`].
    pub fn unpack(words: [u32; 4]) -> Quad {
        let height = |h: u32| h as i32 - HEIGHT_OFFSET;
        Quad {
            x: words[0] & 63,
            z: words[0] >> 6 & 63,
            along_x: (words[0] >> 12 & 15) + 1,
            along_z: (words[0] >> 16 & 15) + 1,
            facing: match words[0] >> 20 & 7 {
                0 => Facing::Up,
                1 => Facing::East,
                2 => Facing::West,
                3 => Facing::South,
                _ => Facing::North,
            },
            under: words[0] >> 24 & 1 != 0,
            top: [
                height(words[1] & 0x7FF),
                height(words[1] >> 22 | (words[0] >> 23 & 1) << 10),
            ],
            bottom: [
                height(words[1] >> 11 & 0x7FF),
                height(words[2] >> 24 | (words[3] >> 24 & 7) << 8),
            ],
            color: [words[2] & 0xFF_FFFF, words[3] & 0xFF_FFFF],
        }
    }
}

/// A cell's height and one of its colours, and its parent's.
type Look = ([i32; 2], [u32; 2]);

/// How many blocks the ground goes down where chunks end.
const CURTAIN: i32 = 32;

/// The quads of a tile of `level`, by where they face ([`Facing::ORDER`]), and after them those under the ground. `own` has
/// [`TILE_DATA`]² columns: the tile's cells and one more on every side. `hollow` has as many: how far below the top the
/// ground is under trees, and 0 elsewhere. `parent` has [`PARENT_DATA`]² of the next coarser level: those over the same
/// ground, and one more on every side.
///
/// Under the ground there is what one sees where Minecraft's chunks end:
/// - Trees are hollow, and may be cut open. So there is ground under them, with steps where it, or that beside the tree, is
///   higher on one side of a cell's edge.
/// - A chunk's ground may be lower than ours, by a hole or by the ninth of a block that lava lacks. So wherever a chunk may
///   end, a curtain hangs from the ground.
///
/// # Panics
/// If a slice is shorter than that.
pub fn tile_quads(level: u32, own: Surface, hollow: &[u8], parent: Surface) -> Vec<Quad> {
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
    // How high the ground is, and whatever is on it.
    let ground = |x: usize, z: usize| {
        let at = z * TILE_DATA + x;
        let top = i32::from(own.heights[at]);
        (top - i32::from(hollow[at]), top)
    };
    // Cells across a chunk. Coarser tiles are too far away for chunks.
    let chunk = [16, 8].get(level as usize).copied();
    let mut quads = Vec::with_capacity(2_048);
    for block_z in (0..TILE).step_by(BLOCK) {
        for block_x in (0..TILE).step_by(BLOCK) {
            let block = (block_x, block_z);
            tops(&mut quads, block, false, |x, z| {
                Some((height(x, z), color(own.tops, parent.tops, x, z)))
            });
            tops(&mut quads, block, true, |x, z| {
                let (floor, top) = ground(x, z);
                let side = own.sides[z * TILE_DATA + x];
                (floor < top).then_some(([floor; 2], [side; 2]))
            });
            for facing in [Facing::East, Facing::West, Facing::South, Facing::North] {
                walls(&mut quads, block, facing, false, |here, beside| {
                    (
                        height(here.0, here.1),
                        height(beside.0, beside.1),
                        color(own.sides, parent.sides, here.0, here.1),
                    )
                });
                if matches!(facing, Facing::West | Facing::North) {
                    walls(&mut quads, block, facing, true, |here, beside| {
                        let side = own.sides[here.1 * TILE_DATA + here.0];
                        let (here, beside) = (ground(here.0, here.1), ground(beside.0, beside.1));
                        // Ground on the higher side, the inside of a tree on the lower one, as far up as the tree goes.
                        let (low, high) = (here.min(beside), here.max(beside));
                        ([high.0.min(low.1); 2], [low.0; 2], [side; 2])
                    });
                }
                if let Some(chunk) = chunk {
                    walls(&mut quads, block, facing, true, |here, beside| {
                        let side = own.sides[here.1 * TILE_DATA + here.0];
                        // Column 1 is the tile's first, and that of its first chunk.
                        let chunk_of =
                            |(x, z): (usize, usize)| (x.div_ceil(chunk), z.div_ceil(chunk));
                        let ends = chunk_of(here) != chunk_of(beside);
                        let own = ground(here.0, here.1).0.min(ground(beside.0, beside.1).0);
                        let top = [here, beside].map(|at| height(at.0, at.1)[1]);
                        let top = [own, own.min(top[0]).min(top[1])];
                        let down = if ends { CURTAIN } else { 0 };
                        (top, top.map(|top| top - down), [side; 2])
                    });
                }
            }
        }
    }
    let order = |quad: &Quad| Facing::ORDER.iter().position(|f| *f == quad.facing);
    quads.sort_by_key(|quad| (quad.under, order(quad)));
    quads
}

/// The tops or floors of a block of cells that have one, as few and as large as is easily done.
fn tops(
    quads: &mut Vec<Quad>,
    (x0, z0): (usize, usize),
    under: bool,
    look: impl Fn(usize, usize) -> Option<Look>,
) {
    let mut looks: [Option<Look>; BLOCK * BLOCK] = [None; BLOCK * BLOCK];
    for (i, look_at) in looks.iter_mut().enumerate() {
        *look_at = look(x0 + i % BLOCK + 1, z0 + i / BLOCK + 1);
    }
    let mut done = [false; BLOCK * BLOCK];
    for z in 0..BLOCK {
        for x in 0..BLOCK {
            let look_here = looks[z * BLOCK + x];
            let Some((height, color)) = look_here else {
                continue;
            };
            if done[z * BLOCK + x] {
                continue;
            }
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
                under,
                top: height,
                bottom: height,
                color,
            });
        }
    }
}

/// The sides of a block of cells that face one way, where they stand out over the cell beside them: in their own shape,
/// their parent's, or both. Where they don't for a while on the way from one to the other, the quad is seen from behind,
/// and so not at all.
fn walls(
    quads: &mut Vec<Quad>,
    (x0, z0): (usize, usize),
    facing: Facing,
    under: bool,
    look: impl Fn((usize, usize), (usize, usize)) -> ([i32; 2], [i32; 2], [u32; 2]),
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
            // As columns of the tile's data.
            let here = (x + 1, z + 1);
            let beside = match facing {
                Facing::East => (x + 2, z + 1),
                Facing::West => (x, z + 1),
                Facing::South => (x + 1, z + 2),
                _ => (x + 1, z),
            };
            let (top, bottom, color) = look(here, beside);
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
                        under,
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

    /// One without curtains.
    const LEVEL: u32 = 2;

    struct Ground {
        heights: Vec<i16>,
        tops: Vec<u32>,
        sides: Vec<u32>,
        hollow: Vec<u8>,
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
                hollow: vec![0; heights.len()],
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
        let quads = tile_quads(LEVEL, own.surface(), &own.hollow, parent.surface());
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
        let quads = tile_quads(LEVEL, own.surface(), &own.hollow, parent.surface());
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
            let (mut own, parent) = (rough(seed, TILE_DATA), rough(seed + 100, PARENT_DATA));
            for (i, (hollow, height)) in own.hollow.iter_mut().zip(&own.heights).enumerate() {
                *hollow = if *height > 0 { 2 + i as u8 % 3 } else { 0 };
            }
            let quads = tile_quads(LEVEL, own.surface(), &own.hollow, parent.surface());
            let height = |x: usize, z: usize| {
                [
                    i32::from(own.heights[(z + 1) * TILE_DATA + x + 1]),
                    i32::from(parent.heights[(z / 2 + 1) * PARENT_DATA + x / 2 + 1]),
                ]
            };
            let floor = |x: usize, z: usize| {
                let hollow = i32::from(own.hollow[(z + 1) * TILE_DATA + x + 1]);
                (hollow > 0).then(|| height(x, z)[0] - hollow)
            };
            let order: Vec<_> = quads
                .chunk_by(|a, b| (a.facing, a.under) == (b.facing, b.under))
                .map(|c| (c[0].facing, c[0].under))
                .collect();
            let (outside, under) = order.split_at(5);
            assert_eq!(outside, Facing::ORDER.map(|facing| (facing, false)));
            assert!(under.iter().all(|(_, under)| *under));
            let mut covered = vec![0; TILE * TILE];
            let (mut steps, mut floors) = (0, 0);
            for quad in &quads {
                assert_eq!(Quad::unpack(quad.pack()), *quad);
                let (x, z) = (quad.x as usize, quad.z as usize);
                assert_eq!(x / BLOCK, (x + quad.along_x as usize - 1) / BLOCK);
                assert_eq!(z / BLOCK, (z + quad.along_z as usize - 1) / BLOCK);
                for j in z..z + quad.along_z as usize {
                    for i in x..x + quad.along_x as usize {
                        if quad.under {
                            if quad.facing == Facing::Up {
                                assert_eq!(quad.top, [floor(i, j).unwrap(); 2]);
                                floors += 1;
                            }
                            continue;
                        }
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
                            assert_eq!(quad.bottom[1], beside[1]);
                        }
                    }
                }
            }
            assert!(covered.iter().all(|c| *c == 1));
            let hollow = (0..TILE * TILE).filter(|i| floor(i % TILE, i / TILE).is_some());
            assert_eq!(floors, hollow.count());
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
            under: true,
            top: [832, 1_535],
            bottom: [-447, -512],
            color: [0xFF_FFFF, 0x01_02FE],
        };
        assert_eq!(Quad::unpack(quad.pack()), quad);
    }

    /// Wherever there is ground on one side of a cell's edge and air on the other, or the inside of a tree on one side
    /// only, there is a side between them; and nowhere else.
    #[test]
    fn nothing_is_open() {
        for seed in 0..8 {
            let mut own = rough(seed, TILE_DATA);
            for (i, hollow) in own.hollow.iter_mut().enumerate() {
                let hash = hash3(seed, i as i64 % 66 / 2, i as i64 / 66 / 3, 1);
                *hollow = if hash % 2 == 0 {
                    1 + (hash >> 8) as u8 % 6
                } else {
                    0
                };
            }
            let parent = rough(seed + 100, PARENT_DATA);
            // What is at height `y` over a cell: ground, a tree's inside, or air.
            let what = |x: i32, z: i32, y: i32| {
                let at = ((z + 1) * TILE_DATA as i32 + x + 1) as usize;
                let top = i32::from(own.heights[at]);
                (y < top - i32::from(own.hollow[at]), y < top)
            };
            // For the west and the north edge of each cell, bit by bit from 16 below the datum up.
            let across = TILE + 1;
            let mut sides = vec![[0u32; 2]; across * across];
            for quad in tile_quads(LEVEL, own.surface(), &own.hollow, parent.surface()) {
                let (edge, beyond) = match quad.facing {
                    Facing::Up => continue,
                    Facing::West => (0, (0, 0)),
                    Facing::East => (0, (1, 0)),
                    Facing::North => (1, (0, 0)),
                    Facing::South => (1, (0, 1)),
                };
                for z in quad.z..quad.z + quad.along_z {
                    for x in quad.x..quad.x + quad.along_x {
                        let at = (z as usize + beyond.1) * across + x as usize + beyond.0;
                        for y in quad.bottom[0]..quad.top[0] {
                            sides[at][edge] |= 1 << (y + 16);
                        }
                    }
                }
            }
            for z in 0..TILE as i32 {
                for x in 0..TILE as i32 {
                    let is = sides[z as usize * across + x as usize];
                    for (edge, beside) in [(x - 1, z), (x, z - 1)].into_iter().enumerate() {
                        for y in -16..16 {
                            let differs = what(x, z, y) != what(beside.0, beside.1, y);
                            // The side of a cell beyond the tile's west or north edge is the next tile's.
                            let whose = [x, z][edge] > 0 || !differs;
                            if whose {
                                let there = is[edge] >> (y + 16) & 1 != 0;
                                assert_eq!(there, differs, "{seed}: {x} {z} {y} {edge}");
                            }
                        }
                    }
                }
            }
        }
    }

    #[test]
    fn curtains_hang_where_chunks_may_end() {
        let mut own = rough(5, TILE_DATA);
        own.hollow.iter_mut().step_by(3).for_each(|h| *h = 4);
        let parent = rough(105, PARENT_DATA);
        let ground = |x: i32, z: i32| {
            let at = ((z + 1) * TILE_DATA as i32 + x + 1) as usize;
            i32::from(own.heights[at]) - i32::from(own.hollow[at])
        };
        for (level, chunk) in [(0, 16), (1, 8), (2, 0)] {
            let mut curtains = 0;
            for quad in tile_quads(level, own.surface(), &own.hollow, parent.surface()) {
                if !quad.under || quad.top[0] - quad.bottom[0] != CURTAIN {
                    continue;
                }
                assert_eq!(quad.top[1] - quad.bottom[1], CURTAIN);
                assert!(quad.top[1] <= quad.top[0]);
                for z in quad.z as i32..(quad.z + quad.along_z) as i32 {
                    for x in quad.x as i32..(quad.x + quad.along_x) as i32 {
                        let (beside, first) = match quad.facing {
                            Facing::West => ((x - 1, z), x % chunk == 0),
                            Facing::East => ((x + 1, z), (x + 1) % chunk == 0),
                            Facing::North => ((x, z - 1), z % chunk == 0),
                            _ => ((x, z + 1), (z + 1) % chunk == 0),
                        };
                        assert!(first, "{x} {z} {:?}", quad.facing);
                        assert_eq!(quad.top[0], ground(x, z).min(ground(beside.0, beside.1)));
                        curtains += 1;
                    }
                }
            }
            // Four sides of every chunk.
            let chunks = TILE as i32 / chunk.max(1);
            let expected = if chunk > 0 {
                chunks * chunks * 4 * chunk
            } else {
                0
            };
            assert_eq!(curtains, expected);
        }
    }
}
