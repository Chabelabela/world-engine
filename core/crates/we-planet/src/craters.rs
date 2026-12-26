//! Craters: what an airless world's ground is made of.
//!
//! Every size of crater has a lattice of cells in space, and each cell a few places in it, found by hashing. Those near
//! the sphere are craters, moved onto it. So any point of the ground finds the craters around it by itself, without
//! seams, in whatever order it is asked for.

use crate::hash::{hash3, layer_seed, mix};
use glam::DVec3;

/// Craters of about one size. All lengths are in times of the crater's radius, but for `radius`.
struct Size {
    /// The largest of them, in metres; the smallest have half of that.
    radius: f64,
    /// Places in each cell.
    places: u32,
    /// How far the floor of a fresh one is below the ground around it.
    deep: f64,
    /// How wide the wall is, from the rim to the floor; 1 is a bowl.
    wall: f64,
    /// How high the mountain in its middle is, in times of its depth.
    peak: f64,
}

const fn size(radius: f64, places: u32, deep: f64, wall: f64, peak: f64) -> Size {
    Size {
        radius,
        places,
        deep,
        wall,
        peak,
    }
}

/// Small craters are bowls, large ones have flat floors, and those in between a mountain in their middle.
const SIZES: [Size; 7] = [
    size(640.0, 2, 0.09, 0.25, 0.0),
    size(320.0, 3, 0.14, 0.3, 0.45),
    size(160.0, 3, 0.2, 0.42, 0.4),
    size(80.0, 3, 0.28, 0.7, 0.0),
    size(40.0, 3, 0.34, 1.0, 0.0),
    size(20.0, 3, 0.36, 1.0, 0.0),
    size(10.0, 2, 0.34, 1.0, 0.0),
];
/// Craters of this size and smaller are on the dark plains as often as anywhere: those are younger than the large ones.
const YOUNG: f64 = 40.0;
/// The rim's height, in times of the depth.
const RIM: f64 = 0.22;
/// What was thrown out lies up to this many radii from the middle.
const THROWN: f64 = 2.0;
/// How far out of round they are: their edge is where it would be, by up to this share further in or out.
const ROUGH: f64 = 0.14;
/// How wide the mountain in the middle is, in radii.
const PEAK: f64 = 0.2;
/// So far from its middle a crater changes the ground, in times of its size's radius.
const REACH: f64 = THROWN / (1.0 - ROUGH);
/// How far from the sphere a place may be to be a crater, in times of that.
const BAND: f64 = 0.75;

/// 0 to 1, from 21 bits.
fn unit(bits: u64) -> f64 {
    (bits & 0x1f_ffff) as f64 / 2_097_152.0
}

/// How high the ground is in a crater `deep` metres deep, `x` radii from its middle.
fn profile(size: &Size, deep: f64, x: f64) -> f64 {
    let rim = RIM * deep;
    if x >= THROWN {
        return 0.0;
    }
    if x >= 1.0 {
        let left = (THROWN - x) / (THROWN - 1.0);
        return rim * left * left * left;
    }
    let down = ((1.0 - x) / size.wall).min(1.0);
    let mut height = rim - (rim + deep) * down * (2.0 - down);
    if size.peak > 0.0 && x < PEAK {
        let up = 1.0 - x / PEAK;
        height += size.peak * deep * up * up * (3.0 - 2.0 * up);
    }
    height
}

/// How much higher than without craters the ground is at `p`, on a sphere of `radius` metres. `rough`, between -1 and 1
/// and smooth, makes them less round; where `plain` is 1 the large ones are filled up.
pub fn relief(seed: u64, radius: f64, p: DVec3, rough: f64, plain: f64) -> f64 {
    // Written out, so that it costs what it must: this is asked for every column.
    sum::<2>(seed, radius, p, rough, plain)
}

/// [`relief`], from the `WIDE`³ cells nearest to `p`.
fn sum<const WIDE: u32>(seed: u64, radius: f64, p: DVec3, rough: f64, plain: f64) -> f64 {
    let mut height = 0.0;
    let out_of_round = 1.0 + ROUGH * rough.clamp(-1.0, 1.0);
    for (n, size) in SIZES.iter().enumerate() {
        let left = if size.radius > YOUNG {
            1.0 - 0.85 * plain
        } else {
            1.0
        };
        let seed = layer_seed(seed, n as u64);
        let reach = REACH * size.radius;
        // A place in the band that changes the ground at `p` is never further from it than half a cell. So it is in one
        // of the eight cells nearest to it.
        let band = BAND * reach;
        let cell = 2.0 * (band * band + (1.0 + band / radius) * reach * reach).sqrt();
        let base = (p / cell - 0.5 * f64::from(WIDE - 1)).floor();
        for corner in 0..WIDE * WIDE * WIDE {
            let at = base
                + DVec3::new(
                    f64::from(corner % WIDE),
                    f64::from(corner / WIDE % WIDE),
                    f64::from(corner / WIDE / WIDE),
                );
            let mut hash = hash3(seed, at.x as i64, at.y as i64, at.z as i64);
            for _ in 0..size.places {
                let place =
                    (at + DVec3::new(unit(hash), unit(hash >> 21), unit(hash >> 42))) * cell;
                hash = mix(hash.wrapping_add(0x9e37_79b9_7f4a_7c15));
                let far = place.length();
                if (far - radius).abs() > band {
                    continue;
                }
                let off = (p - place * (radius / far)).length();
                if off >= reach {
                    continue;
                }
                // More small ones than large ones, and more old ones, worn down, than fresh ones.
                let (large, fresh) = (unit(hash), unit(hash >> 21));
                let own = size.radius * (0.5 + 0.5 * large * large);
                let deep = own * size.deep * (0.3 + 0.7 * fresh * fresh);
                height += left * profile(size, deep, off / own * out_of_round);
            }
        }
    }
    height
}

#[cfg(test)]
mod tests {
    use super::*;

    const RADIUS: f64 = 2_607.6;

    fn around(n: u32) -> impl Iterator<Item = DVec3> {
        (0..n).map(move |i| {
            let y = 1.0 - 2.0 * (f64::from(i) + 0.5) / f64::from(n);
            let turn = f64::from(i) * 2.399_963_229_728_653;
            let r = (1.0 - y * y).sqrt();
            DVec3::new(r * turn.cos(), y, r * turn.sin()) * RADIUS
        })
    }

    #[test]
    fn a_crater_has_a_floor_a_rim_and_a_mountain() {
        for size in &SIZES {
            assert!(
                (profile(size, 100.0, 0.999_999) - 22.0).abs() < 0.01,
                "the rim"
            );
            assert!((profile(size, 100.0, 1.0) - 22.0).abs() < 1e-9);
            assert_eq!(profile(size, 100.0, THROWN), 0.0);
            let floor = profile(size, 100.0, if size.peak > 0.0 { PEAK } else { 0.0 });
            assert!((floor + 100.0).abs() < 1e-9, "{floor}");
            if size.peak > 0.0 {
                let top = profile(size, 100.0, 0.0);
                assert!((top - (size.peak - 1.0) * 100.0).abs() < 1e-9, "{top}");
            }
        }
    }

    #[test]
    fn all_that_reach_a_point_are_found_from_there() {
        for radius in [RADIUS, 1_200.0] {
            for p in around(6_000) {
                let p = p * (radius / RADIUS);
                let (near, wide) = (
                    sum::<2>(5, radius, p, -1.0, 0.0),
                    sum::<4>(5, radius, p, -1.0, 0.0),
                );
                assert!((near - wide).abs() < 1e-9, "{near} but {wide} at {p}");
            }
        }
    }

    #[test]
    fn the_ground_is_whole() {
        for p in around(6_000) {
            let step = p.normalize().any_orthonormal_vector() * 0.01;
            let q = (p + step).normalize() * RADIUS;
            let change = (relief(5, RADIUS, p, 0.0, 0.0) - relief(5, RADIUS, q, 0.0, 0.0)).abs();
            assert!(change < 0.05, "a step of {change} m at {p}");
        }
    }

    #[test]
    fn they_are_everywhere_and_not_too_deep() {
        let mut heights: Vec<f64> = around(20_000)
            .map(|p| relief(5, RADIUS, p, 0.0, 0.0))
            .collect();
        heights.sort_by(f64::total_cmp);
        let at = |share: f64| heights[(share * heights.len() as f64) as usize];
        println!("{:?}", [0.0, 0.01, 0.1, 0.5, 0.9, 0.99, 0.9999].map(at));
        assert!(at(0.0) > -170.0 && at(0.1) < -5.0 && at(0.99) > 2.5 && at(0.9999) < 40.0);
        let bare = heights.iter().filter(|h| **h == 0.0).count();
        assert!(bare < 4_000, "{bare} of 20000 have none");
    }

    #[test]
    fn plains_have_only_small_ones() {
        let lowest = |plain| {
            around(20_000)
                .map(|p| relief(5, RADIUS, p, 0.0, plain))
                .fold(0.0, f64::min)
        };
        assert!(
            lowest(1.0) > -35.0 && lowest(0.0) < -50.0,
            "{} {}",
            lowest(1.0),
            lowest(0.0)
        );
    }
}
