//! Mass and drag of a body that moves and turns.

use rapier3d_f64::prelude::{Rotation, Vector};

/// A symmetric 6 × 6 matrix over (velocity, spin), such as a mass.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Six(pub [[f64; 6]; 6]);

impl Six {
    pub const ZERO: Self = Self([[0.0; 6]; 6]);

    /// Adds `k` along `n` at `arm` from the centre of mass.
    pub fn along(&mut self, n: Vector, arm: Vector, k: f64) {
        let t = arm.cross(n);
        let j = [n.x, n.y, n.z, t.x, t.y, t.z];
        for (row, a) in self.0.iter_mut().zip(j) {
            for (v, b) in row.iter_mut().zip(j) {
                *v += k * a * b;
            }
        }
    }

    /// Adds `k` against turning about `axis`, times the square of its length.
    pub fn about(&mut self, axis: Vector, k: f64) {
        let a = [axis.x, axis.y, axis.z];
        for i in 0..3 {
            for j in 0..3 {
                self.0[3 + i][3 + j] += k * a[i] * a[j];
            }
        }
    }

    /// Adds `k` every way at `arm`, as a point mass does.
    pub fn point(&mut self, arm: Vector, k: f64) {
        for n in [Vector::X, Vector::Y, Vector::Z] {
            self.along(n, arm, k);
        }
    }

    pub fn times(&self, v: [f64; 6]) -> [f64; 6] {
        self.0
            .map(|row| row.iter().zip(v).map(|(a, b)| a * b).sum())
    }

    /// `self + other · k`.
    pub fn plus(mut self, other: &Self, k: f64) -> Self {
        for (row, o) in self.0.iter_mut().zip(&other.0) {
            for (v, b) in row.iter_mut().zip(o) {
                *v += k * b;
            }
        }
        self
    }

    /// The x for which `self · x = b`, if `self` is positive definite.
    pub fn solve(&self, mut b: [f64; 6]) -> Option<[f64; 6]> {
        // Cholesky: self = l · lᵀ.
        let mut l = [[0.0; 6]; 6];
        for i in 0..6 {
            for j in 0..=i {
                let sum: f64 = (0..j).map(|k| l[i][k] * l[j][k]).sum();
                let v = self.0[i][j] - sum;
                if i != j {
                    l[i][j] = v / l[j][j];
                } else if v > 0.0 && v.is_finite() {
                    l[i][i] = v.sqrt();
                } else {
                    return None;
                }
            }
        }
        for i in 0..6 {
            let sum: f64 = (0..i).map(|k| l[i][k] * b[k]).sum();
            b[i] = (b[i] - sum) / l[i][i];
        }
        for i in (0..6).rev() {
            let sum: f64 = (i + 1..6).map(|k| l[k][i] * b[k]).sum();
            b[i] = (b[i] - sum) / l[i][i];
        }
        Some(b)
    }

    /// The same in a frame that `turn` turns this one's vectors into.
    pub fn turned(&self, turn: Rotation) -> Self {
        let m = [Vector::X, Vector::Y, Vector::Z].map(|axis| {
            let v = turn * axis;
            [v.x, v.y, v.z]
        });
        // Block by block: R · B · Rᵀ, m[k] being the k-th column of R.
        let mut out = Self::ZERO;
        for (bi, bj) in [(0, 0), (0, 3), (3, 0), (3, 3)] {
            let mut half = [[0.0; 3]; 3];
            for (i, row) in half.iter_mut().enumerate() {
                for (j, v) in row.iter_mut().enumerate() {
                    *v = (0..3).map(|k| m[k][i] * self.0[bi + k][bj + j]).sum();
                }
            }
            for (i, row) in half.iter().enumerate() {
                for j in 0..3 {
                    out.0[bi + i][bj + j] = (0..3).map(|k| row[k] * m[k][j]).sum();
                }
            }
        }
        out
    }
}

/// Velocity and spin, or force and torque, as one.
pub(crate) fn six(a: Vector, b: Vector) -> [f64; 6] {
    [a.x, a.y, a.z, b.x, b.y, b.z]
}

/// And as two again.
pub(crate) fn halves(v: [f64; 6]) -> (Vector, Vector) {
    (Vector::new(v[0], v[1], v[2]), Vector::new(v[3], v[4], v[5]))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_turned_matrix_does_the_same_to_turned_vectors() {
        let mut m = Six::ZERO;
        m.along(Vector::new(0.6, 0.0, 0.8), Vector::new(1.0, -2.0, 3.0), 5.0);
        m.point(Vector::new(-1.0, 4.0, 0.5), 2.0);
        m.about(Vector::new(0.0, 1.0, 2.0), 3.0);
        let turn = Rotation::from_axis_angle(Vector::new(1.0, 2.0, 3.0).normalize(), 0.7);
        let (a, b) = (Vector::new(1.0, 2.0, -3.0), Vector::new(0.1, -0.2, 0.3));
        let (p, q) = halves(m.times(six(a, b)));
        let (r, s) = halves(m.turned(turn).times(six(turn * a, turn * b)));
        assert!((turn * p - r).length() < 1e-9 && (turn * q - s).length() < 1e-9);
    }
}
