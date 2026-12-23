//! The world's water: how high it stands, column by column.

use crate::SECTION_BLOCKS;
use crate::world::SectionPos;
use std::collections::HashMap;

/// How full a block of still water is, in ninths, as Minecraft draws it. (Under more water, it is full.)
pub const STILL_WATER: u8 = 8;

/// The water in a terrain section.
enum Section {
    /// Water throughout.
    Full,
    /// How full of water each block is, in ninths, in the order of [`crate::World::set_section`].
    Some(Box<[u8; SECTION_BLOCKS]>),
}

/// All the water the world has been given.
#[derive(Default)]
pub(crate) struct Water {
    sections: HashMap<SectionPos, Section>,
    /// Counts up with every change.
    pub version: u64,
}

impl Water {
    /// Sets the water of a section: ninths (0 to 8) for each of its blocks. False if it was so before.
    pub fn set(&mut self, pos: SectionPos, ninths: Option<&[u8; SECTION_BLOCKS]>) -> bool {
        let same = match (self.sections.get(&pos), ninths) {
            (None, None) => true,
            (None, Some(n)) => n.iter().all(|&v| v == 0),
            (Some(Section::Full), Some(n)) => n.iter().all(|&v| v == STILL_WATER),
            (Some(Section::Some(old)), Some(n)) => **old == *n,
            (Some(_), None) => false,
        };
        if same {
            return false;
        }
        self.version += 1;
        match ninths {
            Some(n) if n.iter().all(|&v| v == STILL_WATER) => {
                self.sections.insert(pos, Section::Full);
            }
            Some(n) if n.iter().any(|&v| v > 0) => {
                self.sections.insert(pos, Section::Some(Box::new(*n)));
            }
            _ => {
                self.sections.remove(&pos);
            }
        }
        true
    }

    pub fn is_empty(&self) -> bool {
        self.sections.is_empty()
    }

    /// How full of water the block is, in ninths.
    pub fn at(&self, x: i64, y: i64, z: i64) -> u8 {
        match self.section(x, y, z) {
            None => 0,
            Some(Section::Full) => STILL_WATER,
            Some(Section::Some(n)) => n[((y & 15) << 8 | (z & 15) << 4 | (x & 15)) as usize],
        }
    }

    /// The height of the water in column (x, z) that is lowest between the blocks `low` and `high`, or −∞ if there is
    /// none. It may stand higher than `high`.
    fn surface(&self, x: i64, z: i64, low: i64, high: i64) -> f64 {
        let mut y = low;
        while self.at(x, y, z) == 0 {
            y += 1;
            if y > high {
                return f64::NEG_INFINITY;
            }
        }
        loop {
            // Whole sections of water, in the deep, are passed at once.
            let next = if y & 15 == 0 && matches!(self.section(x, y, z), Some(Section::Full)) {
                y + 16
            } else {
                y + 1
            };
            if self.at(x, next, z) == 0 {
                return (next - 1) as f64 + f64::from(self.at(x, next - 1, z)) / 9.0;
            }
            y = next;
        }
    }

    fn section(&self, x: i64, y: i64, z: i64) -> Option<&Section> {
        self.sections.get(&SectionPos {
            x: (x >> 4) as i32,
            y: (y >> 4) as i32,
            z: (z >> 4) as i32,
        })
    }

    /// The water's height over the blocks `min` to `max`.
    pub fn over(&self, min: [i64; 3], max: [i64; 3]) -> Surface {
        if self.sections.is_empty() {
            return Surface::None;
        }
        let (nx, nz) = (
            (max[0] - min[0] + 1) as usize,
            (max[2] - min[2] + 1) as usize,
        );
        let mut heights = Vec::with_capacity(nx * nz);
        for z in min[2]..=max[2] {
            for x in min[0]..=max[0] {
                heights.push(self.surface(x, z, min[1], max[1]));
            }
        }
        let first = heights[0];
        if heights.iter().all(|&h| h == first) {
            return if first == f64::NEG_INFINITY {
                Surface::None
            } else {
                Surface::Level(first)
            };
        }
        Surface::Columns {
            x: min[0],
            z: min[2],
            nx,
            nz,
            heights,
        }
    }
}

/// The height of the water around a ship.
pub(crate) enum Surface {
    /// There is no water.
    None,
    /// The same everywhere.
    Level(f64),
    /// Column by column; −∞ where there is none.
    Columns {
        x: i64,
        z: i64,
        nx: usize,
        nz: usize,
        heights: Vec<f64>,
    },
}

impl Surface {
    /// The water's height at (x, z), or −∞.
    pub fn at(&self, x: f64, z: f64) -> f64 {
        match self {
            Self::None => f64::NEG_INFINITY,
            Self::Level(h) => *h,
            Self::Columns {
                x: x0,
                z: z0,
                nx,
                nz,
                heights,
            } => {
                let i = (x.floor() as i64 - x0).clamp(0, *nx as i64 - 1) as usize;
                let j = (z.floor() as i64 - z0).clamp(0, *nz as i64 - 1) as usize;
                heights[j * nx + i]
            }
        }
    }
}
