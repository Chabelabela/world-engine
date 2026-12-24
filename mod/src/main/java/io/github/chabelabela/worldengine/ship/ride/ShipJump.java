package io.github.chabelabela.worldengine.ship.ride;

import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import net.minecraft.world.phys.Vec3;

/**
 * A rigid move that takes a ship, and everyone aboard, to another part of the level at once: over a planet's seam
 * ({@link SeamJump}), or between the ground and its plot in the shipyard, where it is while it is in orbit
 * ({@link FrameJump}). Aboard, nothing changes.
 */
public interface ShipJump {
    /** Which way someone looks, as Minecraft has it, in degrees. */
    record Look(float yaw, float pitch) {
    }

    /** Where a world place goes. */
    Vec3 move(Vec3 at);

    /** Where a world direction or movement points. */
    Vec3 turn(Vec3 way);

    /** A rotation (x, y, z, w), turned. */
    double[] turn(double qx, double qy, double qz, double qw);

    /** A look, turned. */
    default Look turn(Look look) {
        Vec3 way = turn(Vec3.directionFromRotation(look.pitch, look.yaw));
        float pitch = (float) -Math.toDegrees(Math.atan2(way.y, Math.hypot(way.x, way.z)));
        if (way.x * way.x + way.z * way.z < 1.0E-8) {
            // Straight up or down: the way the top of the head points tells the yaw.
            way = turn(Vec3.directionFromRotation(look.pitch - 90, look.yaw)).scale(way.y > 0 ? -1 : 1);
        }
        return new Look((float) Math.toDegrees(Math.atan2(-way.x, way.z)), pitch);
    }

    default ShipMotion move(ShipMotion m) {
        Vec3 at = move(new Vec3(m.x(), m.y(), m.z()));
        double[] q = turn(m.qx(), m.qy(), m.qz(), m.qw());
        Vec3 v = turn(new Vec3(m.vx(), m.vy(), m.vz()));
        Vec3 w = turn(new Vec3(m.wx(), m.wy(), m.wz()));
        return new ShipMotion(at.x, at.y, at.z, q[0], q[1], q[2], q[3], v.x, v.y, v.z, w.x, w.y, w.z);
    }
}
