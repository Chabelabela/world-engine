package io.github.chabelabela.worldengine.ship.ride;

import net.minecraft.world.phys.Vec3;

/**
 * The {@link ShipJump} that takes a ship from one place and attitude to any other: everything is turned by the unit
 * quaternion ({@code qx}, {@code qy}, {@code qz}, {@code qw}) about {@code from}, which goes to {@code to}. Made by
 * {@link ShipFrame#jumpTo}.
 */
public record FrameJump(Vec3 from, double qx, double qy, double qz, double qw, Vec3 to) implements ShipJump {
    @Override
    public Vec3 move(Vec3 at) {
        return turn(at.subtract(from)).add(to);
    }

    @Override
    public Vec3 turn(Vec3 way) {
        // t = 2 (q × v); v' = v + w t + q × t
        Vec3 q = new Vec3(qx, qy, qz);
        Vec3 t = q.cross(way).scale(2);
        return way.add(t.scale(qw)).add(q.cross(t));
    }

    @Override
    public double[] turn(double x, double y, double z, double w) {
        return multiply(qx, qy, qz, qw, x, y, z, w);
    }

    /** The quaternion of the rotation b and then a. */
    static double[] multiply(double ax, double ay, double az, double aw, double bx, double by, double bz, double bw) {
        return new double[] {
            aw * bx + ax * bw + ay * bz - az * by,
            aw * by - ax * bz + ay * bw + az * bx,
            aw * bz + ax * by - ay * bx + az * bw,
            aw * bw - ax * bx - ay * by - az * bz,
        };
    }
}
