package io.github.chabelabela.worldengine.client.ship;

/**
 * A level surface of water in a ship's frame, where it is tilted: the plane {@code up · p = height}. Cuts pieces of it
 * out of boxes of the ship.
 */
final class WaterSurface {
    /** A piece has at most this many corners. */
    static final int MOST_CORNERS = 6;

    private final double[] up;
    private final double height;
    /** The axis of the ship nearest to up; pieces are cut along the two others, {@link #u} and {@link #v}. */
    final int axis;
    final int u;
    final int v;
    private final double[] corners = new double[3 * MOST_CORNERS];
    private final double[] cut = new double[3 * MOST_CORNERS];

    /** {@code up} is a unit vector in the ship's frame. */
    WaterSurface(double upX, double upY, double upZ, double height) {
        this.up = new double[] {upX, upY, upZ};
        this.height = height;
        double x = Math.abs(upX);
        double y = Math.abs(upY);
        double z = Math.abs(upZ);
        axis = y >= x && y >= z ? 1 : x >= z ? 0 : 2;
        u = (axis + 1) % 3;
        v = (axis + 2) % 3;
    }

    /** True if the surface is below the place, so that one there sees its upper side. */
    boolean isBelow(double x, double y, double z) {
        return up[0] * x + up[1] * y + up[2] * z > height;
    }

    /**
     * Cuts out the piece over {@code u0} to {@code u1} and {@code v0} to {@code v1} that is between {@code low} and
     * {@code high} along {@link #axis}. Returns how many corners it has, 0 if there is nothing left; they go against
     * the clock for one who sees its upper side, or its lower side if not {@code above}.
     */
    int cut(double u0, double u1, double v0, double v1, double low, double high, boolean above) {
        boolean turned = up[axis] > 0 == above;
        corner(0, u0, v0);
        corner(turned ? 1 : 3, u1, v0);
        corner(2, u1, v1);
        corner(turned ? 3 : 1, u0, v1);
        return clip(clip(4, low, 1), high, -1);
    }

    /** Coordinate {@code i} (0 to 2) of corner {@code corner} of the last piece. */
    double corner(int corner, int i) {
        return corners[3 * corner + i];
    }

    private void corner(int i, double atU, double atV) {
        corners[3 * i + u] = atU;
        corners[3 * i + v] = atV;
        corners[3 * i + axis] = (height - up[u] * atU - up[v] * atV) / up[axis];
    }

    /** Keeps what is on the {@code side} (1: above, -1: below) of {@code limit} along the axis. */
    private int clip(int count, double limit, int side) {
        boolean all = true;
        for (int i = 0; i < count; i++) {
            all &= side * (corners[3 * i + axis] - limit) >= 0;
        }
        if (all) {
            return count;
        }
        int kept = 0;
        for (int i = 0; i < count; i++) {
            int j = (i + 1) % count;
            double a = side * (corners[3 * i + axis] - limit);
            double b = side * (corners[3 * j + axis] - limit);
            if (a >= 0) {
                System.arraycopy(corners, 3 * i, cut, 3 * kept++, 3);
            }
            if (a >= 0 != b >= 0) {
                for (int k = 0; k < 3; k++) {
                    cut[3 * kept + k] = corners[3 * i + k] + (corners[3 * j + k] - corners[3 * i + k]) * a / (a - b);
                }
                kept++;
            }
        }
        System.arraycopy(cut, 0, corners, 0, 3 * kept);
        return kept < 3 ? 0 : kept;
    }
}
