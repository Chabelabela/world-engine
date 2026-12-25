//! Clouds: how thick they are over every place of a planet, at every time.
//!
//! A pure function of a seed and the time, so that every client works out the same clouds and nothing has to be sent.
//! There are weather systems some kilometres across, with bands of latitude in which there are more or fewer of them,
//! and small clouds in them that keep changing.

use crate::hash::layer_seed;
use crate::noise::{fbm, gradient};
use glam::DVec3;
use we_frames::{CubeSphere, Face};

/// Cells of clouds along a face's edge. On the home planet one is 16 m wide.
pub const CLOUD_CELLS: usize = 1_024;

/// Levels of detail: the cells, then the means of 2 × 2 of them, and so on down to 8 × 8 for a face.
pub const CLOUD_LEVELS: usize = 8;

/// Bytes of all levels of a face, one after the other.
pub const CLOUD_BYTES: usize = {
    let (mut sum, mut level) = (0, 0);
    while level < CLOUD_LEVELS {
        sum += (CLOUD_CELLS >> level) * (CLOUD_CELLS >> level);
        level += 1;
    }
    sum
};

/// Weather systems change slowly over a place and are only worked out every this many cells.
const COARSE: usize = 16;
const COARSE_POINTS: usize = CLOUD_CELLS / COARSE + 1;

/// How many small clouds, one next to the other, there are along a planet's radius; three more layers have twice as
/// many each.
const SMALL: f64 = 26.0;

/// The clouds of `face` in the `epoch`th moment, one byte a cell, x first, then the coarser levels
/// ([`CLOUD_LEVELS`]). The higher it is, the thicker the cloud, and the drier it can be for it to be there: on a day
/// without rain there are clouds where it is at least 128.
///
/// Between two moments, clouds go evenly from one to the next.
pub fn clouds(seed: u64, face: Face, epoch: i64) -> Vec<u8> {
    let sphere = CubeSphere::new(CLOUD_CELLS as u32);
    let time = epoch as f64;
    let mut systems = vec![0.0; COARSE_POINTS * COARSE_POINTS];
    for j in 0..COARSE_POINTS {
        for i in 0..COARSE_POINTS {
            let place = sphere.direction(face, (i * COARSE) as f64, (j * COARSE) as f64);
            systems[j * COARSE_POINTS + i] = system(seed, place, time);
        }
    }
    let tangents: Vec<f64> = (0..CLOUD_CELLS)
        .map(|i| {
            let middle = sphere.direction(face, i as f64 + 0.5, CLOUD_CELLS as f64 / 2.0);
            middle.dot(face.east()) / middle.dot(face.normal())
        })
        .collect();
    let layers: [(u64, DVec3); 4] = std::array::from_fn(|k| {
        let seed = layer_seed(seed, 0x20 + k as u64);
        // Smaller ones change faster, each layer in a way of its own.
        let way = [
            DVec3::new(0.6, 0.5, -0.6),
            DVec3::new(-0.7, 0.3, 0.6),
            DVec3::new(0.2, -0.8, 0.5),
            DVec3::new(-0.4, 0.6, 0.7),
        ][k];
        (seed, way * time * 0.09)
    });
    let mut out = Vec::with_capacity(CLOUD_BYTES);
    for z in 0..CLOUD_CELLS {
        let (j, v) = coarse(z);
        for x in 0..CLOUD_CELLS {
            let (i, u) = coarse(x);
            let at = |i: usize, j: usize| systems[j * COARSE_POINTS + i];
            let system = (at(i, j) * (1.0 - u) + at(i + 1, j) * u) * (1.0 - v)
                + (at(i, j + 1) * (1.0 - u) + at(i + 1, j + 1) * u) * v;
            let place = (face.normal() + tangents[x] * face.east() + tangents[z] * face.south())
                .normalize();
            let mut small = 0.0;
            let (mut size, mut many) = (1.0, SMALL);
            for (seed, moved) in layers {
                small += size * gradient(seed, place * many + moved);
                size *= 0.55;
                many *= 2.0;
            }
            // In the midst of a system it is overcast, and far from one the sky is clear, whatever the small ones do.
            let density = 0.44 + 0.62 * system + 0.32 * small;
            out.push((density.clamp(0.0, 1.0) * 255.0 + 0.5) as u8);
        }
    }
    let mut start = 0;
    for level in 1..CLOUD_LEVELS {
        let (finer, cells) = (CLOUD_CELLS >> (level - 1), CLOUD_CELLS >> level);
        for z in 0..cells {
            for x in 0..cells {
                let at =
                    |i: usize, j: usize| u32::from(out[start + (2 * z + j) * finer + 2 * x + i]);
                let sum = at(0, 0) + at(1, 0) + at(0, 1) + at(1, 1);
                out.push(((sum + 2) / 4) as u8);
            }
        }
        start += finer * finer;
    }
    out
}

/// The coarse point before a cell's middle, and how far the cell is on the way to the next.
fn coarse(cell: usize) -> (usize, f64) {
    let at = (cell as f64 + 0.5) / COARSE as f64;
    let before = at as usize;
    (before, at - before as f64)
}

/// How much of a weather system there is at a place: roughly -1 to 1.
fn system(seed: u64, place: DVec3, time: f64) -> f64 {
    let layer = |k: u64| layer_seed(seed, k);
    // Winds draw them out and roll them up.
    let slow = place * 1.6 + DVec3::splat(0.004 * time);
    let wind = DVec3::new(
        fbm(layer(1), slow, 3),
        fbm(layer(2), slow, 3),
        fbm(layer(3), slow, 3),
    );
    let swirl = place * 3.2 + 1.9 * wind + DVec3::new(0.013, -0.007, 0.011) * time;
    let clouds = 1.9 * fbm(layer(4), swirl, 5);
    // Much rain near the equator, deserts next to it, storms halfway to the poles.
    let y = place.y * place.y;
    let band = 0.16 - 1.75 * y + 4.4 * y * y - 2.7 * y * y * y;
    clouds + band
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::hash::mix;

    const CELLS: usize = CLOUD_CELLS * CLOUD_CELLS;

    fn share(clouds: &[u8], over: u8) -> f64 {
        clouds.iter().filter(|&&c| c >= over).count() as f64 / clouds.len() as f64
    }

    #[test]
    fn they_are_the_same_everywhere() {
        // Pinned: players with different computers must see the same clouds.
        let hash = |face, epoch| {
            clouds(42, face, epoch)
                .iter()
                .fold(0, |h, &c| mix(h ^ u64::from(c)))
        };
        assert_eq!(hash(Face::E1, 0), 8_607_832_000_607_286_617);
        assert_eq!(hash(Face::North, 1_000), 11_344_711_524_135_635_701);
    }

    #[test]
    fn there_is_sky_between_them() {
        for epoch in [0, 777] {
            let all: Vec<u8> = Face::ALL
                .into_iter()
                .flat_map(|face| clouds(7, face, epoch)[..CELLS].to_vec())
                .collect();
            let clear = share(&all, 128);
            assert!((0.35..0.55).contains(&clear), "{clear} of the sky by day");
            let rain = share(&all, 51);
            assert!(rain > 0.8, "{rain} of the sky in the rain");
        }
    }

    #[test]
    fn they_go_on_across_the_edges_of_faces() {
        // E1's right edge is E2's left one, row for row.
        let (left, right) = (clouds(3, Face::E1, 5), clouds(3, Face::E2, 5));
        let mut off = 0;
        for z in 0..CLOUD_CELLS {
            let a = left[z * CLOUD_CELLS + CLOUD_CELLS - 1];
            let b = right[z * CLOUD_CELLS];
            off = off.max(a.abs_diff(b));
        }
        assert!(off < 40, "{off} apart");
    }

    #[test]
    fn coarser_levels_are_the_mean_of_finer_ones() {
        let all = clouds(7, Face::South, 3);
        assert_eq!(all.len(), CLOUD_BYTES);
        let mean =
            |cells: &[u8]| cells.iter().map(|&c| f64::from(c)).sum::<f64>() / cells.len() as f64;
        let coarsest = &all[CLOUD_BYTES - 64..];
        assert!((mean(coarsest) - mean(&all[..CELLS])).abs() < 1.0);
        // The first of the coarsest cells is over the first 128 x 128.
        let corner: Vec<u8> = (0..128)
            .flat_map(|z| all[z * CLOUD_CELLS..z * CLOUD_CELLS + 128].to_vec())
            .collect();
        assert!((f64::from(coarsest[0]) - mean(&corner)).abs() < 2.0);
    }

    #[test]
    fn they_change_little_by_little() {
        let (now, next, later) = (
            clouds(3, Face::E0, 10),
            clouds(3, Face::E0, 11),
            clouds(3, Face::E0, 300),
        );
        let apart = |a: &[u8], b: &[u8]| {
            a.iter()
                .zip(b)
                .map(|(a, b)| f64::from(a.abs_diff(*b)))
                .sum::<f64>()
                / a.len() as f64
        };
        let (soon, much) = (apart(&now, &next), apart(&now, &later));
        assert!(soon > 0.5 && soon < 12.0, "{soon} in a moment");
        assert!(much > 25.0, "{much} in a day");
    }
}
