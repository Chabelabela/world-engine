package io.github.chabelabela.worldengine.client.far;

import io.github.chabelabela.worldengine.client.far.TileTree.Node;
import io.github.chabelabela.worldengine.far.TileKey;
import org.joml.Matrix3d;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Where a planet's ground is drawn, seen from the camera, in one frame (M4). Near the camera it is as flat as the level
 * is; from {@code flatTo} metres on it bends until it is where the sphere has it, {@link #ROUND_AT} times as far away.
 * With height all of it does ({@code roundness}).
 *
 * <p>That is worked out for the lattice points of each tile. In between, ground of the same height is flat pieces between
 * them, so tiles and what they are made of always meet.
 */
final class Ground {
    /**
     * Numbers for each lattice point: x, y and z of the datum there and how far it has turned coarser; and which way up is
     * and how round it is there, 0 to 1.
     */
    static final int NUMBERS = 8;
    static final int POINTS = TileTree.LATTICE * TileTree.LATTICE;
    static final double ROUND_AT = 3;
    /** Numbers for each of them in its tile's own shape: where, which way up is, and how round. */
    private static final int OWN = 7;

    private final Vector3dc eye;
    private final Matrix3d toLevel;
    private final double radius;
    private final double height;
    private final Detail detail;
    private final Charts charts;
    private final double altitude;
    private final double roundness;
    private final double flatTo;
    private final long frame;
    // Where the planet's middle is from the eye, in the level's axes.
    private final Vector3d middle;

    /**
     * @param eye where the camera is from the planet's middle, along its axes
     * @param height of the ground near the camera, for how far away tiles are ({@link TileTree#look})
     * @param frame a number that no other of the planet's has
     */
    Ground(Vector3dc eye, Quaterniondc toLevel, double radius, double height, Detail detail, Charts charts,
            double altitude, double roundness, double flatTo, long frame) {
        this.eye = eye;
        this.toLevel = new Matrix3d().rotation(toLevel);
        this.radius = radius;
        this.height = height;
        this.detail = detail;
        this.charts = charts;
        this.altitude = altitude;
        this.roundness = roundness;
        this.flatTo = flatTo;
        this.frame = frame;
        this.middle = this.toLevel.transform(eye, new Vector3d()).negate();
    }

    static double smooth(double t) {
        double c = Math.clamp(t, 0, 1);
        return c * c * (3 - 2 * c);
    }

    /**
     * Writes a tile's lattice points to {@code to}, from {@code at} on. It is {@code folded} at least so far. Returns
     * whether it is bent so much around a corner of the cube that its sides may face anywhere.
     */
    boolean lay(Node node, double folded, float[] to, int at) {
        double[] own = own(node);
        double[] parent = node.parent == null ? null : own(node.parent);
        for (int k = 0; k < POINTS; k++) {
            int from = OWN * k;
            int out = at + 4 * k;
            int up = out + 4 * POINTS;
            double t = 0;
            if (parent != null) {
                double dx = node.directions[3 * k] * (radius + height) - eye.x();
                double dy = node.directions[3 * k + 1] * (radius + height) - eye.y();
                double dz = node.directions[3 * k + 2] * (radius + height) - eye.z();
                t = Math.max(folded, detail.morph(node.key.level(), Math.sqrt(dx * dx + dy * dy + dz * dz)));
            }
            for (int i = 0; i < OWN; i++) {
                double value = own[from + i];
                if (t > 0) {
                    value += t * (TileTree.onParent(parent, OWN, i, node.key, k) - value);
                }
                to[(i < 3 ? out : up - 3) + i] = (float) value;
            }
            to[out + 3] = (float) t;
        }
        return node.bent || node.parent != null && node.parent.bent;
    }

    /** A tile's lattice points in its own shape: for each where its datum is, and which way up is. */
    private double[] own(Node node) {
        if (node.laid == null) {
            node.laid = new double[OWN * POINTS];
        } else if (node.laidIn == frame) {
            return node.laid;
        }
        node.laidIn = frame;
        node.bent = false;
        double[] laid = node.laid;
        TileKey key = node.key;
        boolean flat = roundness < 1 && charts.has(key.face());
        double step = key.across() / (TileTree.LATTICE - 1.0);
        for (int k = 0; k < POINTS; k++) {
            double dx = node.directions[3 * k];
            double dy = node.directions[3 * k + 1];
            double dz = node.directions[3 * k + 2];
            double ux = toLevel.m00 * dx + toLevel.m10 * dy + toLevel.m20 * dz;
            double uy = toLevel.m01 * dx + toLevel.m11 * dy + toLevel.m21 * dz;
            double uz = toLevel.m02 * dx + toLevel.m12 * dy + toLevel.m22 * dz;
            double x = middle.x + ux * radius;
            double y = middle.y + uy * radius;
            double z = middle.z + uz * radius;
            double round = 1;
            if (flat) {
                double blockX = key.x() * (double) key.across() + step * (k % TileTree.LATTICE);
                double blockZ = key.z() * (double) key.across() + step * (k / TileTree.LATTICE);
                double fx = charts.x(key.face(), blockX, blockZ);
                double fz = charts.z(key.face(), blockX, blockZ);
                double share = Math.sqrt(fx * fx + fz * fz) / flatTo - 1;
                round = Math.max(roundness, smooth(share / (ROUND_AT - 1)));
                double corner = charts.atCorner(fx, fz);
                if (corner > round) {
                    round = corner;
                    node.bent = true;
                }
                x = fx + round * (x - fx);
                y = -altitude + round * (y + altitude);
                z = fz + round * (z - fz);
                ux *= round;
                uy = 1 + round * (uy - 1);
                uz *= round;
            }
            laid[OWN * k] = x;
            laid[OWN * k + 1] = y;
            laid[OWN * k + 2] = z;
            laid[OWN * k + 3] = ux;
            laid[OWN * k + 4] = uy;
            laid[OWN * k + 5] = uz;
            laid[OWN * k + 6] = round;
        }
        return laid;
    }
}
