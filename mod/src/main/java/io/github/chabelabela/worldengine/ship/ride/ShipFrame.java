package io.github.chabelabela.worldengine.ship.ride;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Where a ship is at one moment: its frame's origin in the world and the rotation from its frame to the world's
 * (a unit quaternion). Turns places and directions from one to the other. Immutable.
 */
public final class ShipFrame {
    /**
     * Another axis of the ship becomes the one that is up for those aboard only once it points this much more upwards
     * (difference of the axes' world y) than the one that was: a ship lying near 45° doesn't flicker between two.
     */
    static final double UP_HYSTERESIS = 0.1;

    private static final Vec3 WORLD_UP = new Vec3(0, 1, 0);

    private final double x;
    private final double y;
    private final double z;
    private final double qx;
    private final double qy;
    private final double qz;
    private final double qw;
    /** The rotation matrix, by row: world = m × ship. */
    private final double[] m;

    public ShipFrame(double x, double y, double z, double qx, double qy, double qz, double qw) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.qx = qx;
        this.qy = qy;
        this.qz = qz;
        this.qw = qw;
        this.m = new double[] {
            1 - 2 * (qy * qy + qz * qz), 2 * (qx * qy - qz * qw), 2 * (qx * qz + qy * qw),
            2 * (qx * qy + qz * qw), 1 - 2 * (qx * qx + qz * qz), 2 * (qy * qz - qx * qw),
            2 * (qx * qz - qy * qw), 2 * (qy * qz + qx * qw), 1 - 2 * (qx * qx + qy * qy),
        };
    }

    /** The world place of the frame's origin. */
    public Vec3 origin() {
        return new Vec3(x, y, z);
    }

    /** The jump that takes the ship from here to where {@code to} is. */
    public FrameJump jumpTo(ShipFrame to) {
        double[] q = FrameJump.multiply(to.qx, to.qy, to.qz, to.qw, -qx, -qy, -qz, qw);
        return new FrameJump(origin(), q[0], q[1], q[2], q[3], to.origin());
    }

    /** The frame of the same ship once it has made {@code jump}. */
    public ShipFrame jump(ShipJump jump) {
        Vec3 at = jump.move(new Vec3(x, y, z));
        double[] q = jump.turn(qx, qy, qz, qw);
        return new ShipFrame(at.x, at.y, at.z, q[0], q[1], q[2], q[3]);
    }

    /** The world place of a place in the ship. */
    public Vec3 toWorld(Vec3 ship) {
        return new Vec3(
                x + m[0] * ship.x + m[1] * ship.y + m[2] * ship.z,
                y + m[3] * ship.x + m[4] * ship.y + m[5] * ship.z,
                z + m[6] * ship.x + m[7] * ship.y + m[8] * ship.z);
    }

    /** The place in the ship of a world place. */
    public Vec3 toShip(Vec3 world) {
        return turnToShip(new Vec3(world.x - x, world.y - y, world.z - z));
    }

    /** A direction or movement in the ship's frame, in the world's. */
    public Vec3 turnToWorld(Vec3 ship) {
        return new Vec3(
                m[0] * ship.x + m[1] * ship.y + m[2] * ship.z,
                m[3] * ship.x + m[4] * ship.y + m[5] * ship.z,
                m[6] * ship.x + m[7] * ship.y + m[8] * ship.z);
    }

    /** A world direction or movement, in the ship's frame. */
    public Vec3 turnToShip(Vec3 world) {
        return new Vec3(
                m[0] * world.x + m[3] * world.y + m[6] * world.z,
                m[1] * world.x + m[4] * world.y + m[7] * world.z,
                m[2] * world.x + m[5] * world.y + m[8] * world.z);
    }

    /** How much {@code axis} of the ship points up in the world: its world y, from -1 to 1. */
    private double upward(Direction axis) {
        double s = axis.getAxisDirection().getStep();
        return s * switch (axis.getAxis()) {
            case X -> m[3];
            case Y -> m[4];
            case Z -> m[5];
        };
    }

    /**
     * The ship's axis nearest to the world's up: the one its passengers stand along. {@code previous} (null for none)
     * stays until another points clearly more upwards.
     */
    public Direction up(Direction previous) {
        Direction best = previous == null ? Direction.UP : previous;
        double most = upward(best) + (previous == null ? 0 : UP_HYSTERESIS);
        for (Direction axis : Direction.values()) {
            double upward = upward(axis);
            if (upward > most) {
                best = axis;
                most = upward;
            }
        }
        return best;
    }

    /** The world direction of {@code axis} of the ship. */
    public Vec3 axis(Direction axis) {
        return turnToWorld(new Vec3(axis.getStepX(), axis.getStepY(), axis.getStepZ()));
    }

    /**
     * A walker's world movement, in the ship's frame, for one who stands along {@code up}: its horizontal part runs
     * along the deck however the ship is tilted, as far as it would on level ground, and its vertical part runs along
     * {@code up}. (The world's up is turned onto {@code up} by the smallest rotation that does it.)
     */
    public Vec3 walkToShip(Vec3 world, Direction up) {
        return turnToShip(tilt(world, axis(up), 1));
    }

    /** The world movement whose {@link #walkToShip} is {@code ship}. */
    public Vec3 walkToWorld(Vec3 ship, Direction up) {
        return tilt(turnToWorld(ship), axis(up), -1);
    }

    /** {@code v} turned by the smallest rotation from the world's up to {@code to}, or back with {@code sign} -1. */
    private static Vec3 tilt(Vec3 v, Vec3 to, int sign) {
        // Rodrigues' formula for the rotation about k = up × to, whose length is the sine and to.y the cosine.
        Vec3 k = WORLD_UP.cross(to).scale(sign);
        double c = to.y;
        return v.scale(c).add(k.cross(v)).add(k.scale(k.dot(v) / (1 + c)));
    }

    /** How far the ship's heading turns from here to {@code next}, in degrees of yaw (clockwise from above). */
    public float yawTo(ShipFrame next) {
        // The rotation q' q⁻¹'s part about the world's vertical.
        double ty = -next.qw * qy + next.qy * qw - next.qz * qx + next.qx * qz;
        double tw = next.qw * qw + next.qx * qx + next.qy * qy + next.qz * qz;
        double angle = 2 * Math.atan2(ty, tw);
        if (angle > Math.PI) {
            angle -= 2 * Math.PI;
        } else if (angle < -Math.PI) {
            angle += 2 * Math.PI;
        }
        return (float) -Math.toDegrees(angle);
    }

    /** The world box of {@code box}, a box in the ship's frame. */
    public AABB worldBox(AABB box) {
        Vec3 centre = toWorld(box.getCenter());
        double hx = box.getXsize() / 2;
        double hy = box.getYsize() / 2;
        double hz = box.getZsize() / 2;
        double wx = Math.abs(m[0]) * hx + Math.abs(m[1]) * hy + Math.abs(m[2]) * hz;
        double wy = Math.abs(m[3]) * hx + Math.abs(m[4]) * hy + Math.abs(m[5]) * hz;
        double wz = Math.abs(m[6]) * hx + Math.abs(m[7]) * hy + Math.abs(m[8]) * hz;
        return new AABB(centre.x - wx, centre.y - wy, centre.z - wz, centre.x + wx, centre.y + wy, centre.z + wz);
    }

    /** True if the ship is in the same place, turned the same way. */
    public boolean samePlace(ShipFrame o) {
        return o == this || x == o.x && y == o.y && z == o.z && qx == o.qx && qy == o.qy && qz == o.qz && qw == o.qw;
    }

    @Override
    public String toString() {
        return "ShipFrame[" + x + ", " + y + ", " + z + "; " + qx + ", " + qy + ", " + qz + ", " + qw + "]";
    }
}
