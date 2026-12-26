//! The walls that keep water out of a ship, and how much of it they hold back (M5e).
//!
//! A wall bends inwards between whatever stands behind it: decks, bulkheads, ribs, the walls it meets at corners. So it
//! holds the more the thicker it is and the closer those stand.

use crate::hull::{Hull, OUTSIDE};
use crate::strength::Lump;
use rapier3d_f64::math::Vector;

/// Blocks behind each other that still are a wall, and not all ship.
const THICKEST: usize = 3;
/// What bends a wall, as a share of what tears a joint of its blocks.
const BENDS: f64 = 0.2;
/// However wide it is, a wall holds this much, as a share of that.
const ANYWAY: f64 = 0.06;
/// Wider than about twice this many blocks a wall is as good as endless.
const WIDEST: i32 = 12;
/// A wall that is this much stronger than another holds that up like a rib.
const RIB: f64 = 1.01;

/// A block of a wall with water on one side and a space on the other.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Wall {
    pub cell: [i32; 3],
    /// Where it is wet, and the way out from there, in the ship's frame.
    pub at: Vector,
    pub out: Vector,
    /// The space behind it.
    pub inside: u32,
    /// The pressure it holds, in pascals.
    pub holds: f64,
}

pub(crate) struct Walls {
    pub list: Vec<Wall>,
    /// What the weakest holds.
    pub least: f64,
    /// By space: those with the same number share their air.
    pub air: Vec<u32>,
}

impl Walls {
    pub fn of(hull: &Hull, lumps: &[Lump]) -> Self {
        // What each block of the hull's box holds; 0 where there is none.
        let index = |cell: [i32; 3]| {
            let c = [0, 1, 2].map(|i| (cell[i] - hull.min[i]) as usize);
            (0..3)
                .all(|i| c[i] < hull.size[i])
                .then(|| (c[1] * hull.size[2] + c[2]) * hull.size[0] + c[0])
        };
        let mut holds = vec![
            0.0;
            if hull.faces.is_empty() {
                0
            } else {
                hull.size.iter().product()
            }
        ];
        for lump in lumps {
            if let Some(held) = index(lump.pos).and_then(|i| holds.get_mut(i)) {
                *held = lump.holds;
            }
        }
        let strong = |cell: [i32; 3]| {
            let held = index(cell).and_then(|i| holds.get(i).copied());
            held.filter(|&h| h > 0.0)
        };
        let step = |cell: [i32; 3], axis: usize, by: i32| {
            let mut c = cell;
            c[axis] += by;
            c
        };
        let middle = |cell: [i32; 3]| cell.map(|v| f64::from(v) + 0.5);
        // How many blocks there are from `cell` on, going in from `side`; more than THICKEST is as good as any number.
        let thick = |cell: [i32; 3], side: u8| {
            let (axis, by) = (side as usize / 2, if side % 2 == 1 { -1 } else { 1 });
            (0..THICKEST as i32 + 1)
                .take_while(|&k| strong(step(cell, axis, k * by)).is_some())
                .count()
        };
        let mut list = Vec::new();
        for face in &hull.faces {
            let side = hull.skins[face.skin as usize].side;
            let (axis, by) = (side as usize / 2, if side % 2 == 1 { -1 } else { 1 });
            let Some(own) = strong(face.cell) else {
                continue;
            };
            let deep = thick(face.cell, side);
            if deep == 0 || deep > THICKEST {
                continue;
            }
            let behind = middle(step(face.cell, axis, deep as i32 * by));
            let Some(inside) = hull.space_at(behind).filter(|&s| s != OUTSIDE) else {
                continue;
            };
            let mut close = 0.0;
            for across in [(axis + 1) % 3, (axis + 2) % 3] {
                let mut span = 1.0;
                for way in [-1, 1] {
                    span += (1..=WIDEST)
                        .map(|k| step(face.cell, across, k * way))
                        .take_while(|&c| {
                            strong(c).is_some_and(|s| s <= own * RIB) && thick(c, side) <= deep
                        })
                        .count() as f64;
                }
                close += 1.0 / (span * span);
            }
            let mut out = Vector::ZERO;
            out[axis] = -f64::from(by);
            let deep = deep as f64;
            list.push(Wall {
                cell: face.cell,
                at: Vector::from_array(middle(face.cell)) + out * 0.5,
                out,
                inside,
                holds: own * BENDS * deep * deep * (ANYWAY + 2.0 * close),
            });
        }
        let mut air: Vec<u32> = (0..hull.spaces.len() as u32).collect();
        let mut open = Vec::new();
        let mut seen = vec![false; air.len()];
        for first in 0..air.len() {
            if seen[first] {
                continue;
            }
            open.push(first);
            seen[first] = true;
            while let Some(space) = open.pop() {
                air[space] = first as u32;
                for &o in &hull.beside[space] {
                    let other = hull.openings[o as usize].other(space as u32);
                    if other != OUTSIDE && !std::mem::replace(&mut seen[other as usize], true) {
                        open.push(other as usize);
                    }
                }
            }
        }
        Self {
            least: list.iter().map(|w| w.holds).fold(f64::INFINITY, f64::min),
            list,
            air,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::blocks::ShipBlock;
    use crate::strength::lumps;

    /// A closed box of these outer sizes, of blocks that stand 10 MPa.
    fn shell(size: [i32; 3], more: impl Fn([i32; 3]) -> Option<f64>) -> Vec<ShipBlock> {
        let mut blocks = Vec::new();
        for x in 0..size[0] {
            for y in 0..size[1] {
                for z in 0..size[2] {
                    let pos = [x, y, z];
                    let edge = (0..3).any(|i| pos[i] == 0 || pos[i] == size[i] - 1);
                    if let Some(strength) = more(pos).or(edge.then_some(1e7)) {
                        blocks.push(ShipBlock {
                            strength,
                            ..ShipBlock::full(pos, 500.0)
                        });
                    }
                }
            }
        }
        blocks
    }

    fn weakest(blocks: &[ShipBlock]) -> Wall {
        let walls = Walls::of(&Hull::new(blocks), &lumps(blocks));
        let first = |a: &&Wall, b: &&Wall| a.holds.total_cmp(&b.holds);
        let wall = *walls.list.iter().min_by(first).unwrap();
        assert_eq!(wall.holds, walls.least);
        wall
    }

    fn close(a: f64, b: f64) {
        assert!((a - b).abs() < 1e-6 * b, "{a} instead of {b}");
    }

    #[test]
    fn a_wall_holds_by_how_wide_it_is() {
        // Six by four by ten metres inside.
        let wall = weakest(&shell([8, 6, 12], |_| None));
        close(wall.holds, 2e6 * (0.06 + 2.0 * (1.0 / 36.0 + 1.0 / 100.0)));
        assert_eq!(wall.out.y.abs(), 1.0, "a floor or a roof: {wall:?}");
    }

    #[test]
    fn a_bulkhead_holds_it_up() {
        let halved = shell([8, 6, 13], |p| (p[2] == 6).then_some(1e7));
        close(
            weakest(&halved).holds,
            2e6 * (0.06 + 2.0 * (1.0 / 36.0 + 1.0 / 25.0)),
        );
    }

    #[test]
    fn a_window_only_spans_itself() {
        let window =
            |p: [i32; 3]| (p[0] == 0 && p[1] == 2 && (4..6).contains(&p[2])).then_some(5e6);
        let blocks = shell([8, 6, 12], window);
        let walls = Walls::of(&Hull::new(&blocks), &lumps(&blocks));
        let pane = walls.list.iter().find(|w| w.cell == [0, 2, 4]).unwrap();
        close(pane.holds, 1e6 * (0.06 + 2.0 * (1.0 + 0.25)));
    }

    #[test]
    fn twice_as_thick_is_four_times_as_strong() {
        let double = shell([10, 8, 14], |p| {
            let size = [10, 8, 14];
            (0..3)
                .any(|i| p[i] == 1 || p[i] == size[i] - 2)
                .then_some(1e7)
        });
        close(
            weakest(&double).holds,
            4.0 * 2e6 * (0.06 + 2.0 * (1.0 / 36.0 + 1.0 / 100.0)),
        );
    }

    #[test]
    fn solid_blocks_and_open_boats_bottoms() {
        let lump = shell([5, 5, 5], |_| Some(1e7));
        assert!(Walls::of(&Hull::new(&lump), &lumps(&lump)).list.is_empty());
        let boat: Vec<_> = shell([5, 4, 9], |_| None)
            .into_iter()
            .filter(|b| b.pos[1] < 3 || b.pos[0] == 0)
            .collect();
        let walls = Walls::of(&Hull::new(&boat), &lumps(&boat));
        assert!(walls.list.iter().any(|w| w.out.y == -1.0), "its bottom");
    }
}
