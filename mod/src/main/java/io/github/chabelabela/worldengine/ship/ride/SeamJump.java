package io.github.chabelabela.worldengine.ship.ride;

import io.github.chabelabela.worldengine.planet.SeamBand;
import net.minecraft.world.phys.Vec3;

/**
 * The rigid move that takes a ship, and everyone aboard, across a planet's seam: from an overlap band to its twin on the
 * neighbouring face. Everything is turned by {@code turns} quarter turns clockwise seen from above, then shifted by
 * ({@code tx}, {@code tz}); heights stay. The terrain is the same on both sides, so nothing about the ship and what is
 * around it changes.
 */
public record SeamJump(int turns, double tx, double tz) implements ShipJump {
    private static final double HALF = Math.sqrt(0.5);
    /** The cosine and sine of half the turn about the world's up, by quarter turns; clockwise is negative there. */
    private static final double[] COS = {1, HALF, 0, -HALF};
    private static final double[] SIN = {0, -HALF, -1, -HALF};

    /** The jump from {@code band} to its twin. */
    public static SeamJump across(SeamBand band) {
        return new SeamJump(band.turns(), band.tx(), band.tz());
    }

    @Override
    public Vec3 move(Vec3 at) {
        double[] r = SeamBand.rotate(turns, at.x, at.z);
        return new Vec3(r[0] + tx, at.y, r[1] + tz);
    }

    @Override
    public Vec3 turn(Vec3 way) {
        double[] r = SeamBand.rotate(turns, way.x, way.z);
        return new Vec3(r[0], way.y, r[1]);
    }

    /** Only the yaw changes, by whole quarters. */
    @Override
    public Look turn(Look look) {
        return new Look(look.yaw() + 90.0F * turns, look.pitch());
    }

    @Override
    public double[] turn(double qx, double qy, double qz, double qw) {
        double c = COS[turns];
        double s = SIN[turns];
        return new double[] {c * qx + s * qz, c * qy + s * qw, c * qz - s * qx, c * qw - s * qy};
    }
}
