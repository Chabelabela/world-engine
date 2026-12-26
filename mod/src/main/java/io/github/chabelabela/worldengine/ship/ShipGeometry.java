package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.nativebridge.ShipMotion;

/** Where a ship's blocks are in the world. */
public final class ShipGeometry {
    /** Seconds of travel a ship's terrain box covers: two server ticks. */
    public static final double LOOKAHEAD = 0.1;

    private ShipGeometry() {
    }

    /**
     * The world box (min x, y, z, max x, y, z) that a ship's blocks, from {@code min} to {@code max} inclusive in its
     * frame, fill at {@code m} and on the way it goes in the next {@link #LOOKAHEAD} seconds, grown by {@code margin}
     * blocks and by how far its spin can move any of its blocks in that time.
     */
    public static double[] worldBox(ShipMotion m, int[] min, int[] max, double margin) {
        double[] box = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE,
            -Double.MAX_VALUE};
        for (int corner = 0; corner < 8; corner++) {
            double[] local = {(corner & 1) == 0 ? min[0] : max[0] + 1, (corner & 2) == 0 ? min[1] : max[1] + 1,
                (corner & 4) == 0 ? min[2] : max[2] + 1};
            double[] world = rotate(m, local);
            for (int i = 0; i < 3; i++) {
                double v = world[i] + (i == 0 ? m.x() : i == 1 ? m.y() : m.z());
                box[i] = Math.min(box[i], v);
                box[i + 3] = Math.max(box[i + 3], v);
            }
        }
        double sx = max[0] + 1 - min[0];
        double sy = max[1] + 1 - min[1];
        double sz = max[2] + 1 - min[2];
        double reach = Math.sqrt(sx * sx + sy * sy + sz * sz); // no block is further than this from the centre of mass
        double spin = Math.sqrt(m.wx() * m.wx() + m.wy() * m.wy() + m.wz() * m.wz());
        double grow = margin + LOOKAHEAD * spin * reach;
        for (int i = 0; i < 3; i++) {
            double way = LOOKAHEAD * (i == 0 ? m.vx() : i == 1 ? m.vy() : m.vz());
            box[i] += Math.min(way, 0) - grow;
            box[i + 3] += Math.max(way, 0) + grow;
        }
        return box;
    }

    /** The box (min x, y, z, max x, y, z) that blocks from {@code min} to {@code max} inclusive fill, in their frame. */
    public static double[] box(int[] min, int[] max) {
        return new double[] {min[0], min[1], min[2], max[0] + 1, max[1] + 1, max[2] + 1};
    }

    /** {@code v} turned by the motion's rotation. */
    public static double[] rotate(ShipMotion m, double[] v) {
        double qx = m.qx();
        double qy = m.qy();
        double qz = m.qz();
        double qw = m.qw();
        // t = 2 (q × v); v' = v + w t + q × t
        double tx = 2 * (qy * v[2] - qz * v[1]);
        double ty = 2 * (qz * v[0] - qx * v[2]);
        double tz = 2 * (qx * v[1] - qy * v[0]);
        return new double[] {
            v[0] + qw * tx + (qy * tz - qz * ty),
            v[1] + qw * ty + (qz * tx - qx * tz),
            v[2] + qw * tz + (qx * ty - qy * tx),
        };
    }
}
