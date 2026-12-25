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

/// One column of a tile: ground up to `ground`, and the leaves of a tree from `leaves` up to `top`, in metres above the
/// datum. Between them it is open. Where there is no tree, all three are the same.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
#[repr(C)]
pub struct Shape {
    pub top: i16,
    pub leaves: i16,
    pub ground: i16,
}

/// The colours (0xRRGGBB) of a column: of its top and its sides, of the ground under a tree or its trunk (where there is
/// no tree, those are the same), and of what is below its top, where only a chunk that ends lets one look. If that has
/// [`CLEAR`] in it the column is water, which one may look through: only what is a block down has that colour.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
#[repr(C)]
pub struct Paint {
    pub top: u32,
    pub side: u32,
    pub ground: u32,
    pub ground_side: u32,
    pub below: u32,
}

/// See [`Paint`].
pub const CLEAR: u32 = 1 << 24;

/// The columns of a tile, row by row.
#[derive(Clone, Copy, Debug)]
pub struct Surface<'a> {
    pub shapes: &'a [Shape],
    pub paints: &'a [Paint],
}

/// A column and its parent's.
#[derive(Clone, Copy)]
struct Pair {
    shapes: [Shape; 2],
    paints: [Paint; 2],
}

impl Pair {
    fn heights(&self, of: impl Fn(&Shape) -> i16) -> [i32; 2] {
        self.shapes.each_ref().map(|shape| i32::from(of(shape)))
    }

    fn colors(&self, of: impl Fn(&Paint) -> u32) -> [u32; 2] {
        self.paints.each_ref().map(of)
    }

    fn has(&self, what: impl Fn(&Shape) -> bool) -> bool {
        self.shapes.iter().any(what)
    }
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
    Down = 5,
}

impl Facing {
    /// The order in which a tile's outer quads come. Whoever looks at a tile sees its tops, one of the two before and one
    /// of the two after them: mostly neighbours, which can be drawn at once.
    pub const ORDER: [Facing; 5] = [
        Facing::North,
        Facing::East,
        Facing::Up,
        Facing::West,
        Facing::South,
    ];
}

/// From where a quad can be seen: from anywhere, only from below the tops of the trees, or only where Minecraft's chunks
/// cut the ground open, and there water apart: Minecraft's is a ninth of a block lower than its block, and seen through
/// it something has another colour. A tile's quads come in this order.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
#[repr(u32)]
pub enum Seen {
    Outside = 0,
    Below = 1,
    Cut = 2,
    CutWater = 3,
}

/// A quad, unpacked. `x` and `z` are the cell at its north-west end, `along_x` and `along_z` how many cells it covers.
/// `top` and `bottom` are its own heights and its parent's; those of a quad that faces up or down are equal.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Quad {
    pub x: u32,
    pub z: u32,
    pub along_x: u32,
    pub along_z: u32,
    pub facing: Facing,
    pub seen: Seen,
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
                | (self.seen as u32) << 24,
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
                4 => Facing::North,
                _ => Facing::Down,
            },
            seen: match words[0] >> 24 & 3 {
                0 => Seen::Outside,
                1 => Seen::Below,
                2 => Seen::Cut,
                _ => Seen::CutWater,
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
        }
    }
}

/// A cell's height and one of its colours, and its parent's.
type Look = ([i32; 2], [u32; 2]);

/// How many blocks the ground goes down where chunks end.
const CURTAIN: i32 = 32;

/// The quads of a tile of `level`: first those that can be seen from anywhere, by where they face ([`Facing::ORDER`]), then
/// the others ([`Seen`]). `own` has
/// [`TILE_DATA`]² columns: the tile's cells and one more on every side. `parent` has [`PARENT_DATA`]² of the next coarser
/// level: those over the same ground, and one more on every side.
///
/// The ground is closed, under trees too: nobody can look through it. On it stand the trunks, as ground that is higher
/// there, and over it the leaves, with a side of their own all round and one from below.
///
/// A chunk's ground may be lower than ours, by a hole or by the ninth of a block that lava lacks. So wherever a chunk may
/// end, a curtain hangs from the ground.
///
/// # Panics
/// If a slice is shorter than that.
pub fn tile_quads(level: u32, own: Surface, parent: Surface) -> Vec<Quad> {
    let at = |x: usize, z: usize| {
        let own_at = z * TILE_DATA + x;
        // Cell 1 is the tile's first: cells 1 and 2 have the same parent, cell 0 the one before.
        let parent_at = z.div_ceil(2) * PARENT_DATA + x.div_ceil(2);
        Pair {
            shapes: [own.shapes[own_at], parent.shapes[parent_at]],
            paints: [own.paints[own_at], parent.paints[parent_at]],
        }
    };
    // Cells across a chunk. Coarser tiles are too far away for chunks.
    let chunk = [16, 8].get(level as usize).copied();
    let mut quads = Vec::with_capacity(2_048);
    for block_z in (0..TILE).step_by(BLOCK) {
        for block_x in (0..TILE).step_by(BLOCK) {
            let block = (block_x, block_z);
            tops(&mut quads, block, Facing::Up, |x, z| {
                let here = at(x, z);
                Some((here.heights(|s| s.ground), here.colors(|p| p.ground)))
            });
            tops(&mut quads, block, Facing::Up, |x, z| {
                let here = at(x, z);
                here.has(|s| s.top > s.ground)
                    .then(|| (here.heights(|s| s.top), here.colors(|p| p.top)))
            });
            tops(&mut quads, block, Facing::Down, |x, z| {
                let here = at(x, z);
                // Where it isn't open under the leaves, that side is out of sight in the ground.
                let below = |s: &Shape| s.leaves - i16::from(s.leaves == s.ground);
                here.has(|s| s.leaves > s.ground)
                    .then(|| (here.heights(below), here.colors(|p| p.side)))
            });
            for facing in [Facing::East, Facing::West, Facing::South, Facing::North] {
                walls(&mut quads, block, facing, Seen::Outside, |here, beside| {
                    let (here, beside) = (at(here.0, here.1), at(beside.0, beside.1));
                    (
                        here.heights(|s| s.ground),
                        beside.heights(|s| s.ground),
                        here.colors(|p| p.ground_side),
                    )
                });
                // Leaves beside leaves show their sides above those, and below them: there it is under the others.
                for seen in [Seen::Outside, Seen::Below] {
                    walls(&mut quads, block, facing, seen, |here, beside| {
                        let (here, beside) = (at(here.0, here.1), at(beside.0, beside.1));
                        let ends = [0, 1].map(|i| {
                            let (here, beside) = (here.shapes[i], beside.shapes[i]);
                            let (top, bottom) = if seen == Seen::Outside {
                                (here.top, here.leaves.max(beside.top))
                            } else {
                                (here.top.min(beside.leaves), here.leaves.max(beside.ground))
                            };
                            // One that isn't there is nowhere but where it could be.
                            let bottom = bottom.min(here.top);
                            (i32::from(top.max(bottom)), i32::from(bottom))
                        });
                        (
                            ends.map(|(top, _)| top),
                            ends.map(|(_, bottom)| bottom),
                            here.colors(|p| p.side),
                        )
                    });
                }
                if let Some(chunk) = chunk {
                    // Column 1 is the tile's first, and that of its first chunk.
                    let chunk_of = |(x, z): (usize, usize)| (x.div_ceil(chunk), z.div_ceil(chunk));
                    // The first block of water, of which one sees what is above Minecraft's, is as blue as from above.
                    for (seen, from, to) in [
                        (Seen::Cut, 0, CURTAIN),
                        (Seen::CutWater, 0, 1),
                        (Seen::CutWater, 1, CURTAIN),
                    ] {
                        walls(&mut quads, block, facing, seen, |here, beside| {
                            let ends = chunk_of(here) != chunk_of(beside);
                            let (here, beside) = (at(here.0, here.1), at(beside.0, beside.1));
                            let (a, b) = (here.heights(|s| s.ground), beside.heights(|s| s.ground));
                            let own = a[0].min(b[0]);
                            let top = [own, own.min(a[1]).min(b[1])];
                            let paint = here.paints[0];
                            let clear = paint.below & CLEAR != 0;
                            let (from, to, color) = if !ends || clear != (seen == Seen::CutWater) {
                                (0, 0, 0)
                            } else if to == 1 {
                                (from, to, paint.side)
                            } else {
                                (from, to, paint.below & !CLEAR)
                            };
                            (
                                top.map(|top| top - from),
                                top.map(|top| top - to),
                                [color; 2],
                            )
                        });
                    }
                }
            }
        }
    }
    let order = |quad: &Quad| Facing::ORDER.iter().position(|f| *f == quad.facing);
    quads.sort_by_key(|quad| (quad.seen, order(quad)));
    quads
}

/// What faces up or down of a block of cells, of those that `look` has something for, as few and as large as is easily
/// done.
fn tops(
    quads: &mut Vec<Quad>,
    (x0, z0): (usize, usize),
    facing: Facing,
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
                facing,
                seen: match facing {
                    Facing::Down => Seen::Below,
                    _ => Seen::Outside,
                },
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
    seen: Seen,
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
                        seen,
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
        shapes: Vec<Shape>,
        paints: Vec<Paint>,
    }

    impl Ground {
        fn surface(&self) -> Surface<'_> {
            Surface {
                shapes: &self.shapes,
                paints: &self.paints,
            }
        }

        fn new(across: usize, shape: impl Fn(usize, usize) -> Shape) -> Ground {
            let shapes: Vec<Shape> = (0..across * across)
                .map(|i| shape(i % across, i / across))
                .collect();
            let paint = |shape: &Shape| {
                let ground = 0x10_0000 + shape.ground as u32 % 3;
                let ground_side = 0x20_0000 + shape.ground as u32 % 2;
                let bare = shape.top == shape.ground;
                Paint {
                    top: if bare { ground } else { 0x30_0000 },
                    side: if bare { ground_side } else { 0x40_0000 },
                    ground,
                    ground_side,
                    below: ground_side,
                }
            };
            Ground {
                paints: shapes.iter().map(paint).collect(),
                shapes,
            }
        }

        fn bare(across: usize, height: impl Fn(usize, usize) -> i16) -> Ground {
            Ground::new(across, |x, z| bare(height(x, z)))
        }
    }

    fn bare(height: i16) -> Shape {
        Shape {
            top: height,
            leaves: height,
            ground: height,
        }
    }

    /// Ground that goes up and down, with trees on half of it.
    fn rough(seed: u64, across: usize) -> Ground {
        Ground::new(across, |x, z| {
            let hash = |k| hash3(seed, x as i64 / 3, z as i64 / 2, k);
            let ground = (hash(0) % 5) as i16 - 2;
            let leaves = ground + (hash(2) % 4) as i16;
            match hash(1) % 2 {
                0 => bare(ground),
                _ => Shape {
                    top: leaves + 1 + (hash(3) % 5) as i16,
                    leaves,
                    ground,
                },
            }
        })
    }

    /// What is at height `y` of a column: whether ground, and whether leaves.
    fn what(shape: Shape, y: i32) -> (bool, bool) {
        let [top, leaves, ground] = [shape.top, shape.leaves, shape.ground].map(i32::from);
        (y < ground, (leaves..top).contains(&y))
    }

    #[test]
    fn flat_ground_is_one_quad_a_block() {
        let own = Ground::bare(TILE_DATA, |_, _| 7);
        let parent = Ground::bare(PARENT_DATA, |_, _| 7);
        let quads = tile_quads(LEVEL, own.surface(), parent.surface());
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
        let own = Ground::bare(TILE_DATA, |x, _| if x <= 32 { 9 } else { 4 });
        let parent = Ground::bare(PARENT_DATA, |x, _| if x <= 16 { 9 } else { 4 });
        let quads = tile_quads(LEVEL, own.surface(), parent.surface());
        let sides: Vec<_> = quads.iter().filter(|q| q.facing != Facing::Up).collect();
        assert_eq!(sides.len(), TILE / BLOCK);
        for side in sides {
            assert_eq!((side.facing, side.x, side.along_z), (Facing::East, 31, 16));
            assert_eq!((side.top, side.bottom), ([9, 9], [4, 4]));
        }
    }

    #[test]
    fn a_tree_is_leaves_on_a_trunk_over_whole_ground() {
        // Three by three cells of leaves, two high, on a trunk that is four; the coarser tile has none of it.
        let own = Ground::new(TILE_DATA, |x, z| match (x.abs_diff(24), z.abs_diff(24)) {
            (0, 0) => Shape {
                top: 7,
                leaves: 5,
                ground: 5,
            },
            (0..=1, 0..=1) => Shape {
                top: 7,
                leaves: 5,
                ground: 1,
            },
            _ => bare(1),
        });
        let parent = Ground::bare(PARENT_DATA, |_, _| 1);
        let quads = tile_quads(LEVEL, own.surface(), parent.surface());
        let count = |facing, top, bottom| {
            let of = |q: &&Quad| (q.facing, q.top[0], q.bottom[0]) == (facing, top, bottom);
            let cells = |q: &Quad| q.along_x * q.along_z;
            quads.iter().filter(of).map(cells).sum::<u32>()
        };
        assert_eq!(count(Facing::Up, 1, 1), 64 * 64 - 1);
        assert_eq!(count(Facing::Up, 5, 5), 1);
        assert_eq!(count(Facing::Up, 7, 7), 9);
        // The one over the trunk is out of sight.
        assert_eq!(count(Facing::Down, 5, 5), 8);
        assert_eq!(count(Facing::Down, 4, 4), 0);
        for facing in [Facing::East, Facing::West, Facing::South, Facing::North] {
            assert_eq!(count(facing, 5, 1), 1, "the trunk");
            assert_eq!(count(facing, 7, 5), 3, "the leaves");
        }
        assert!(quads.iter().all(|q| q.top[1] <= 1 && q.bottom[1] <= 1));
    }

    #[test]
    fn quads_come_in_order_and_stay_in_their_blocks() {
        for seed in 0..8 {
            let (own, parent) = (rough(seed, TILE_DATA), rough(seed + 100, PARENT_DATA));
            let quads = tile_quads(0, own.surface(), parent.surface());
            let (outside, others) =
                quads.split_at(quads.partition_point(|q| q.seen == Seen::Outside));
            let order: Vec<_> = outside
                .chunk_by(|a, b| a.facing == b.facing)
                .map(|c| c[0].facing)
                .collect();
            assert_eq!(order, Facing::ORDER);
            assert!(others.is_sorted_by_key(|q| q.seen) && others[0].seen == Seen::Below);
            assert!(
                quads
                    .iter()
                    .all(|q| q.facing != Facing::Down || q.seen == Seen::Below)
            );
            for quad in &quads {
                assert_eq!(Quad::unpack(quad.pack()), *quad);
                let (x, z) = (quad.x as usize, quad.z as usize);
                assert_eq!(x / BLOCK, (x + quad.along_x as usize - 1) / BLOCK);
                assert_eq!(z / BLOCK, (z + quad.along_z as usize - 1) / BLOCK);
            }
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
            seen: Seen::Cut,
            top: [832, 1_535],
            bottom: [-447, -512],
            color: [0xFF_FFFF, 0x01_02FE],
        };
        assert_eq!(Quad::unpack(quad.pack()), quad);
    }

    /// In both of a tile's shapes: wherever there is something on one side of a cell's edge and nothing on the other there
    /// is a side between them, seen from there; and so between ground and air above it, and around leaves.
    #[test]
    fn nothing_is_open() {
        for (seed, coarse) in (0..8).flat_map(|seed| [(seed, 0), (seed, 1)]) {
            let (own, parent) = (rough(seed, TILE_DATA), rough(seed + 100, PARENT_DATA));
            // The tile's own cells from 0 on, and one more on every side.
            let shape = |x: i32, z: i32| {
                let at = |v: i32| (v + 1) as usize;
                match coarse {
                    0 => own.shapes[at(z) * TILE_DATA + at(x)],
                    _ => {
                        let at = |v: i32| at(v).div_ceil(2);
                        parent.shapes[at(z) * PARENT_DATA + at(x)]
                    }
                }
            };
            // For every cell and way to face, bit by bit from 16 below the datum up: where the sides are, and tops.
            let mut there = vec![[0u32; 6]; TILE * TILE];
            for quad in tile_quads(LEVEL, own.surface(), parent.surface()) {
                assert!(quad.seen < Seen::Cut);
                for z in quad.z..quad.z + quad.along_z {
                    for x in quad.x..quad.x + quad.along_x {
                        let cell = &mut there[z as usize * TILE + x as usize];
                        let bits = &mut cell[quad.facing as usize];
                        if matches!(quad.facing, Facing::Up | Facing::Down) {
                            *bits |= 1 << (quad.top[coarse] + 16);
                        }
                        for y in quad.bottom[coarse]..quad.top[coarse] {
                            assert_eq!(*bits >> (y + 16) & 1, 0, "one behind another");
                            *bits |= 1 << (y + 16);
                        }
                    }
                }
            }
            for z in 0..TILE as i32 {
                for x in 0..TILE as i32 {
                    let here = shape(x, z);
                    let is = there[z as usize * TILE + x as usize];
                    let bit = |facing: Facing, y: i32| is[facing as usize] >> (y + 16) & 1 != 0;
                    for (facing, beside) in [
                        (Facing::East, shape(x + 1, z)),
                        (Facing::West, shape(x - 1, z)),
                        (Facing::South, shape(x, z + 1)),
                        (Facing::North, shape(x, z - 1)),
                    ] {
                        for y in -16..15 {
                            let ((ground, leaves), (ground2, leaves2)) =
                                (what(here, y), what(beside, y));
                            // The ground's own sides are there behind leaves too.
                            let expected = ground && !ground2 || leaves && !ground2 && !leaves2;
                            assert_eq!(bit(facing, y), expected, "{seed} {x} {z} {y} {facing:?}");
                        }
                    }
                    for y in -15..15 {
                        let (below, above) = (what(here, y - 1), what(here, y));
                        if (below.0 || below.1) && !(above.0 || above.1) {
                            assert!(bit(Facing::Up, y), "{seed} {x} {z} {y}");
                        }
                        let open = !(below.0 || below.1) && above.1;
                        assert!(!open || bit(Facing::Down, y), "{seed} {x} {z} {y}");
                    }
                }
            }
        }
    }

    /// Under water they have its colour for a block, and that of what is seen through it from there on.
    #[test]
    fn curtains_of_water_are_blue_first() {
        let sea = |across: usize| {
            let mut sea = Ground::bare(across, |_, _| 7);
            sea.paints.fill(Paint {
                top: 1,
                side: 2,
                ground: 1,
                ground_side: 2,
                below: 3 | CLEAR,
            });
            sea
        };
        let (own, parent) = (sea(TILE_DATA), sea(PARENT_DATA));
        let mut cells = [0; 2];
        for quad in tile_quads(0, own.surface(), parent.surface()) {
            assert_ne!(quad.seen, Seen::Cut);
            if quad.seen == Seen::CutWater {
                let first = quad.top[0] == 7;
                let (top, bottom, color) = if first {
                    (7, 6, 2)
                } else {
                    (6, 7 - CURTAIN, 3)
                };
                assert_eq!((quad.top, quad.bottom), ([top; 2], [bottom; 2]));
                assert_eq!(quad.color, [color; 2]);
                cells[usize::from(first)] += quad.along_x * quad.along_z;
            }
        }
        // Four sides of sixteen chunks.
        assert_eq!(cells, [16 * 4 * 16; 2]);
    }

    #[test]
    fn curtains_hang_where_chunks_may_end() {
        let own = rough(5, TILE_DATA);
        let parent = rough(105, PARENT_DATA);
        let ground = |x: i32, z: i32| {
            let at = ((z + 1) * TILE_DATA as i32 + x + 1) as usize;
            i32::from(own.shapes[at].ground)
        };
        for (level, chunk) in [(0, 16), (1, 8), (2, 0)] {
            let mut curtains = 0;
            for quad in tile_quads(level, own.surface(), parent.surface()) {
                if quad.seen != Seen::Cut || quad.top[0] - quad.bottom[0] != CURTAIN {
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
