package io.github.chabelabela.worldengine.ship.ride;

import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.SeamBand;
import net.minecraft.world.phys.Vec3;

/**
 * The rigid move that takes a ship, and everyone aboard, across a planet's seam: from an overlap band to its twin on the
 * neighbouring face. Everything is turned by {@code turns} quarter turns clockwise seen from above, then shifted by
 * ({@code tx}, {@code tz}); heights stay. The terrain is the same on both sides, so nothing about the ship and what is
 * around it changes.
 */
public record SeamJump(int turns, double tx, double tz) {
    private static final double HALF = Math.sqrt(0.5);
    /** The cosine and sine of half the turn about the world's up, by quarter turns; clockwise is negative there. */
    private static final double[] COS = {1, HALF, 0, -HALF};
    private static final double[] SIN = {0, -HALF, -1, -HALF};

    /** The jump from {@code band} to its twin. */
    public static SeamJump across(SeamBand band) {
        return new SeamJump(band.turns(), band.tx(), band.tz());
    }

    /** Where a world place goes. */
    public Vec3 move(Vec3 at) {
        double[] r = SeamBand.rotate(turns, at.x, at.z);
        return new Vec3(r[0] + tx, at.y, r[1] + tz);
    }

    /** Where a world direction or movement points. */
    public Vec3 turn(Vec3 way) {
        double[] r = SeamBand.rotate(turns, way.x, way.z);
        return new Vec3(r[0], way.y, r[1]);
    }

    /** A Minecraft yaw, turned; not wrapped, so that a yaw and the one of the tick before stay as near as they were. */
    public float turn(float yaw) {
        return yaw + 90.0F * turns;
    }

    /** A rotation (x, y, z, w), turned. */
    public double[] turn(double qx, double qy, double qz, double qw) {
        double c = COS[turns];
        double s = SIN[turns];
        return new double[] {c * qx + s * qz, c * qy + s * qw, c * qz - s * qx, c * qw - s * qy};
    }

    public ShipMotion move(ShipMotion m) {
        Vec3 at = move(new Vec3(m.x(), m.y(), m.z()));
        double[] q = turn(m.qx(), m.qy(), m.qz(), m.qw());
        Vec3 v = turn(new Vec3(m.vx(), m.vy(), m.vz()));
        Vec3 w = turn(new Vec3(m.wx(), m.wy(), m.wz()));
        return new ShipMotion(at.x, at.y, at.z, q[0], q[1], q[2], q[3], v.x, v.y, v.z, w.x, w.y, w.z);
    }
}
