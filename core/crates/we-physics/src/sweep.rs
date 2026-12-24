//! Keeps fast ships from passing through terrain between two steps.
//!
//! At 300 m/s a ship gets 5 blocks further in a step. Rapier only sees where it is after each, so it may never see it
//! touch the ground; and it doesn't sweep voxel shapes. So after a step, a ship that went far is taken along its way
//! again, and put back to where it first got into something. The next step's contact then stops it.

use rapier3d_f64::prelude::*;
use std::collections::{BTreeMap, HashSet};

/// Ships that get less far than this in a step can't miss a block, and longer ways are looked at in such strides.
const STRIDE: f64 = 0.4;
/// Feelers lie this far inside the ship, so that it can rest on the ground, or slide along it, without feeling it.
const INSET: f64 = 0.1;
/// How often the last stride is halved to find where the ship got in: to within 1 cm or so.
const HALVINGS: u32 = 5;

/// A side that moves less than this in a step is not looked at: another gets into things before it does.
const STILL: f64 = 0.05;

/// The sides of a block, as bits: towards −x, +x, −y, +y, −z and +z.
const SIDES: [IVector; 6] = [
    IVector::NEG_X,
    IVector::X,
    IVector::NEG_Y,
    IVector::Y,
    IVector::NEG_Z,
    IVector::Z,
];
const ALL_SIDES: u8 = 0b11_1111;

/// The corners of a block, from its lowest one.
const CORNERS: [IVector; 8] = [
    IVector::new(0, 0, 0),
    IVector::new(1, 0, 0),
    IVector::new(0, 1, 0),
    IVector::new(1, 1, 0),
    IVector::new(0, 0, 1),
    IVector::new(1, 0, 1),
    IVector::new(0, 1, 1),
    IVector::new(1, 1, 1),
];

/// A point of a ship by which to tell that it is inside something.
struct Feeler {
    at: Vector,
    /// The sides of the ship it is at: only if it moves towards one of them can it be the first to get into something.
    sides: u8,
}

/// Feelers just inside a ship's corners and edges, and in the middle of the blocks at its surface.
pub(crate) struct Feelers {
    feelers: Vec<Feeler>,
    center: Vector,
    reach: f64,
}

impl Feelers {
    /// The feelers of a ship of `full` blocks and `boxes`, with its centre of mass at `center`.
    pub(crate) fn new(full: &[IVector], boxes: &[(Pose, SharedShape)], center: Vector) -> Self {
        let filled: HashSet<IVector> = full.iter().copied().collect();
        let mut feelers = Vec::new();
        // Ordered, so that a ship's feelers are the same every time.
        let mut corners: BTreeMap<[i64; 3], u8> = BTreeMap::new();
        let at = |v: IVector| Vector::new(v.x as f64, v.y as f64, v.z as f64);
        for &block in full {
            let mut sides = 0;
            for (i, &side) in SIDES.iter().enumerate() {
                if filled.contains(&(block + side)) {
                    continue;
                }
                sides |= 1 << i;
                // The corners of this side.
                for corner in CORNERS {
                    if (corner * 2 - IVector::ONE).dot(side) > 0 {
                        *corners.entry((block + corner).to_array()).or_default() |= 1 << i;
                    }
                }
            }
            if sides != 0 {
                feelers.push(Feeler {
                    at: at(block) + Vector::splat(0.5),
                    sides,
                });
            }
        }
        for (corner, sides) in corners {
            let corner = IVector::from_array(corner);
            // Towards the blocks it is a corner of.
            let inwards: Vector = CORNERS
                .into_iter()
                .filter(|&d| filled.contains(&(corner - d)))
                .map(|d| Vector::splat(0.5) - at(d))
                .sum();
            let most = inwards.abs().max_element();
            if most > 0.0 {
                feelers.push(Feeler {
                    at: at(corner) + inwards * (INSET / most),
                    sides,
                });
            }
        }
        for (pose, shape) in boxes {
            let Some(half) = shape.as_cuboid().map(|c| c.half_extents) else {
                continue;
            };
            let inner = half - half.min(Vector::splat(INSET));
            let points = CORNERS.map(|d| inner * (at(d) * 2.0 - Vector::ONE));
            feelers.extend(points.into_iter().chain([Vector::ZERO]).map(|p| Feeler {
                at: pose.translation + p,
                sides: ALL_SIDES,
            }));
        }
        let reach = feelers
            .iter()
            .map(|f| f.at.distance(center))
            .fold(0.0, f64::max);
        Self {
            feelers,
            center,
            reach,
        }
    }

    /// Where a ship that went from `from` to `to` in one step first got into something, if it did: just inside it.
    /// `near(a, b)` tells whether there may be something solid in the box from `a` to `b`, and `solid(p)` whether
    /// there is at `p`. What a feeler was in at the start doesn't count.
    pub(crate) fn stop(
        &self,
        from: &Pose,
        to: &Pose,
        near: impl Fn(Vector, Vector) -> bool,
        solid: impl Fn(Vector) -> bool,
    ) -> Option<Pose> {
        let (start, end) = (
            from.transform_point(self.center),
            to.transform_point(self.center),
        );
        let turn = from.rotation.angle_between(to.rotation);
        let far = start.distance(end) + turn * self.reach;
        if far.is_nan() || far <= STRIDE {
            return None;
        }
        let reach = Vector::splat(self.reach);
        if !near(start.min(end) - reach, start.max(end) + reach) {
            return None;
        }
        let pose = |part: f64| {
            let rotation = from.rotation.slerp(to.rotation, part);
            let center = start.lerp(end, part);
            Pose::from_parts(center - rotation * self.center, rotation)
        };
        let home = from.rotation.inverse();
        let leading: Vec<Vector> = self
            .feelers
            .iter()
            .filter(|f| {
                let way = home * (to.transform_point(f.at) - from.transform_point(f.at));
                let by = [-way.x, way.x, -way.y, way.y, -way.z, way.z];
                (0..6).any(|i| f.sides >> i & 1 == 1 && by[i] > STILL)
            })
            .map(|f| f.at)
            .collect();
        let is_in = |part: f64| {
            let center = start.lerp(end, part);
            if !near(center - reach, center + reach) {
                return false;
            }
            let Pose {
                rotation,
                translation,
            } = pose(part);
            let [x, y, z] = [Vector::X, Vector::Y, Vector::Z].map(|axis| rotation * axis);
            leading.iter().any(|&p| {
                solid(translation + x * p.x + y * p.y + z * p.z) && !solid(from.transform_point(p))
            })
        };
        let strides = (far / STRIDE).ceil();
        let first = (1..=strides as u64).find(|&i| is_in(i as f64 / strides))? as f64;
        let (mut out, mut inside) = ((first - 1.0) / strides, first / strides);
        for _ in 0..HALVINGS {
            let middle = (out + inside) / 2.0;
            if is_in(middle) {
                inside = middle
            } else {
                out = middle
            }
        }
        Some(pose(inside))
    }
}
