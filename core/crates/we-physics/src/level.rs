//! How much of a box is under a level surface, however the box is turned: exact volumes and centres.

/// The part of a box below a level surface.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Below {
    /// Its share of the box's volume, 0 to 1.
    pub share: f64,
    /// Its centre along each edge of the box, from the box's centre, as a share of the edge (−½ to ½).
    pub center: [f64; 3],
}

impl Below {
    pub const NONE: Self = Self {
        share: 0.0,
        center: [0.0; 3],
    };
    pub const ALL: Self = Self {
        share: 1.0,
        center: [0.0; 3],
    };
}

/// An edge that rises less than this share of the steepest one counts as level: the exact terms cancel there.
const LEVEL: f64 = 1e-4;

/// `x` to the power `K` over `K` factorial, for positive `x`.
fn ramp<const K: i32>(x: f64) -> f64 {
    if x <= 0.0 {
        return 0.0;
    }
    let factorial = [1.0, 1.0, 2.0, 6.0, 24.0][K as usize];
    x.powi(K) / factorial
}

/// The edges that rise, steepest first, and how many they are.
fn rising(rise: [f64; 3]) -> ([(usize, f64); 3], usize) {
    let mut edges = [(0, rise[0].abs()), (1, rise[1].abs()), (2, rise[2].abs())];
    edges.sort_by(|a, b| b.1.total_cmp(&a.1));
    let least = edges[0].1 * LEVEL;
    let count = edges
        .iter()
        .take_while(|e| e.1 > least && e.1 > 0.0)
        .count();
    (edges, count)
}

/// The share of a box below a level that is `depth` above its lowest corner. A point `u` (0 to 1 along each edge) of
/// it is Σ uᵢ aᵢ above that corner, so the share is how likely a sum of evenly spread numbers is to stay below
/// `depth`, which is known exactly.
fn share(a: &[(usize, f64)], depth: f64) -> f64 {
    let product: f64 = a.iter().map(|e| e.1).product();
    let sum = match *a {
        [x] => ramp::<1>(depth) - ramp::<1>(depth - x.1),
        [x, y] => {
            ramp::<2>(depth) - ramp::<2>(depth - x.1) - ramp::<2>(depth - y.1)
                + ramp::<2>(depth - x.1 - y.1)
        }
        [x, y, z] => {
            ramp::<3>(depth)
                - ramp::<3>(depth - x.1)
                - ramp::<3>(depth - y.1)
                - ramp::<3>(depth - z.1)
                + ramp::<3>(depth - x.1 - y.1)
                + ramp::<3>(depth - x.1 - z.1)
                + ramp::<3>(depth - y.1 - z.1)
                - ramp::<3>(depth - x.1 - y.1 - z.1)
        }
        _ => product,
    };
    sum / product
}

/// The mean of `u` along edge `e` over the part below `depth`, times that part's share. `rest` are the other edges.
fn moment(e: f64, rest: &[(usize, f64)], depth: f64) -> f64 {
    // ∫ u R(depth − u e) du by parts, R being the share of the other edges.
    fn along<const K: i32, const L: i32>(e: f64, x: f64) -> f64 {
        (ramp::<L>(x) - ramp::<L>(x - e)) / (e * e) - ramp::<K>(x - e) / e
    }
    match *rest {
        [] => along::<1, 2>(e, depth),
        [y] => (along::<2, 3>(e, depth) - along::<2, 3>(e, depth - y.1)) / y.1,
        [y, z] => {
            (along::<3, 4>(e, depth)
                - along::<3, 4>(e, depth - y.1)
                - along::<3, 4>(e, depth - z.1)
                + along::<3, 4>(e, depth - y.1 - z.1))
                / (y.1 * z.1)
        }
        _ => 0.0,
    }
}

/// The part of a box below a level `height` above its centre. `rise` says how much higher the box gets along each of
/// its edges.
pub(crate) fn below(rise: [f64; 3], height: f64) -> Below {
    let (edges, count) = rising(rise);
    let a = &edges[..count];
    let whole: f64 = a.iter().map(|e| e.1).sum();
    let depth = height + whole / 2.0;
    if depth <= 0.0 {
        return Below::NONE;
    }
    if depth >= whole {
        return Below::ALL;
    }
    // The emptier side is the exact one; the other mirrors it.
    let mirrored = depth > whole / 2.0;
    let d = if mirrored { whole - depth } else { depth };
    let part = share(a, d);
    if part <= 0.0 {
        return if mirrored { Below::ALL } else { Below::NONE };
    }
    let mut center = [0.0; 3];
    let mut rest = [(0, 0.0); 2];
    for (i, &(axis, e)) in a.iter().enumerate() {
        let mut n = 0;
        for (j, other) in a.iter().enumerate() {
            if j != i {
                rest[n] = *other;
                n += 1;
            }
        }
        // From the lowest corner, 0 to ½; from the centre, negative.
        let from_center = (moment(e, &rest[..n], d) / part - 0.5).clamp(-0.5, 0.0);
        let up = if rise[axis] < 0.0 { -1.0 } else { 1.0 };
        center[axis] = if mirrored {
            // What is above has its centre at −from_center; both together are centred.
            up * from_center * part / (1.0 - part)
        } else {
            up * from_center
        };
    }
    Below {
        share: if mirrored { 1.0 - part } else { part },
        center,
    }
}

/// The share of a box below a level `height` above its centre.
pub(crate) fn share_below(rise: [f64; 3], height: f64) -> f64 {
    let (edges, count) = rising(rise);
    let a = &edges[..count];
    let whole: f64 = a.iter().map(|e| e.1).sum();
    let depth = height + whole / 2.0;
    if depth <= 0.0 {
        0.0
    } else if depth >= whole {
        1.0
    } else if depth > whole / 2.0 {
        1.0 - share(a, whole - depth)
    } else {
        share(a, depth)
    }
}

/// How high above the centre of a box the level is that `part` (0 to 1) of it is below.
pub(crate) fn level_of(rise: [f64; 3], part: f64) -> f64 {
    let (edges, count) = rising(rise);
    let a = &edges[..count];
    let whole: f64 = a.iter().map(|e| e.1).sum();
    if part <= 0.0 {
        return -whole / 2.0;
    }
    if part >= 1.0 {
        return whole / 2.0;
    }
    let mirrored = part > 0.5;
    let target = if mirrored { 1.0 - part } else { part };
    let (mut low, mut high) = (0.0, whole / 2.0);
    // The share grows evenly along the steepest edge alone: a good first guess, refined by false position.
    let mut depth = target * whole;
    for _ in 0..60 {
        let error = share(a, depth) - target;
        if error.abs() < 1e-12 {
            break;
        }
        if error > 0.0 {
            high = depth;
        } else {
            low = depth;
        }
        if high - low < 1e-12 * whole {
            break;
        }
        let slope = density(a, depth);
        let next = depth - error / slope;
        depth = if slope > 0.0 && next > low && next < high {
            next
        } else {
            (low + high) / 2.0
        };
    }
    if mirrored {
        whole / 2.0 - depth
    } else {
        depth - whole / 2.0
    }
}

/// How fast the share below grows with the depth.
fn density(a: &[(usize, f64)], depth: f64) -> f64 {
    let product: f64 = a.iter().map(|e| e.1).product();
    let sum = match *a {
        [x] => {
            if depth < x.1 {
                1.0
            } else {
                0.0
            }
        }
        [x, y] => {
            ramp::<1>(depth) - ramp::<1>(depth - x.1) - ramp::<1>(depth - y.1)
                + ramp::<1>(depth - x.1 - y.1)
        }
        [x, y, z] => {
            ramp::<2>(depth)
                - ramp::<2>(depth - x.1)
                - ramp::<2>(depth - y.1)
                - ramp::<2>(depth - z.1)
                + ramp::<2>(depth - x.1 - y.1)
                + ramp::<2>(depth - x.1 - z.1)
                + ramp::<2>(depth - y.1 - z.1)
                - ramp::<2>(depth - x.1 - y.1 - z.1)
        }
        _ => 0.0,
    };
    sum / product
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Counted, point by point.
    fn counted(rise: [f64; 3], height: f64) -> Below {
        const N: usize = 60;
        let mut n = 0.0;
        let mut sum = [0.0; 3];
        let at = |i: usize| (i as f64 + 0.5) / N as f64 - 0.5;
        for i in 0..N {
            for j in 0..N {
                for k in 0..N {
                    let u = [at(i), at(j), at(k)];
                    let y = u[0] * rise[0] + u[1] * rise[1] + u[2] * rise[2];
                    if y < height {
                        n += 1.0;
                        for (s, v) in sum.iter_mut().zip(u) {
                            *s += v;
                        }
                    }
                }
            }
        }
        Below {
            share: n / (N * N * N) as f64,
            center: sum.map(|s| if n > 0.0 { s / n } else { 0.0 }),
        }
    }

    #[test]
    fn parts_below_a_level_match_counting() {
        let boxes = [
            [0.0, 1.0, 0.0],
            [0.3, 1.0, 0.0],
            [0.3, -1.0, 0.7],
            [-2.0, 0.5, 0.5],
            [1.0, 1.0, 1.0],
            [0.05, 1.0, -0.04],
        ];
        for rise in boxes {
            let whole: f64 = rise.iter().map(|r: &f64| r.abs()).sum();
            for i in 1..20 {
                let height = whole * (f64::from(i) / 20.0 - 0.5) + 1e-3;
                let (a, b) = (below(rise, height), counted(rise, height));
                assert!(
                    (a.share - b.share).abs() < 0.01,
                    "{rise:?} {height}: {a:?} {b:?}"
                );
                assert!((share_below(rise, height) - a.share).abs() < 1e-12);
                if b.share > 0.02 {
                    for (p, q) in a.center.iter().zip(b.center) {
                        assert!((p - q).abs() < 0.01, "{rise:?} {height}: {a:?} {b:?}");
                    }
                }
                let back = level_of(rise, a.share);
                assert!((back - height).abs() < 1e-6, "{rise:?} {height} {back}");
            }
        }
    }

    #[test]
    fn a_nearly_level_box_is_as_exact_as_a_level_one() {
        for tilt in [1e-9, 1e-6, 0.9e-4, 1.1e-4, 1e-3] {
            for height in [-0.4, -0.1, 0.0, 0.3] {
                let a = below([tilt, 1.0, -tilt], height);
                assert!(
                    (a.share - (height + 0.5)).abs() < 1e-6,
                    "{tilt} {height}: {a:?}"
                );
                assert!(
                    (a.center[1] - (height - 0.5) / 2.0).abs() < 1e-3,
                    "{tilt} {height}: {a:?}"
                );
                assert!(
                    a.center[0].abs() < 1e-1 && a.center[0] <= 0.0,
                    "{tilt} {height}: {a:?}"
                );
            }
        }
    }
}
