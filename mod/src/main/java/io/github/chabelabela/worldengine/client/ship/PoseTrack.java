package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.ship.ride.ShipJump;
import java.util.ArrayDeque;
import net.minecraft.world.phys.Vec3;

/**
 * Where the client draws a ship, from the poses the server sends at up to 20 a second. Poses are queued and taken one
 * per client tick, like an entity's moves, and a frame draws the ship between the last two (position linearly,
 * rotation along the shorter arc). If poses bunch up, as after a lag spike, the queue is cut back to
 * {@link #MAX_QUEUED} at once rather than drawn late. A ship that stops gets no more poses and stays where it is.
 */
public final class PoseTrack {
    /** Poses may wait this many ticks. */
    public static final int MAX_QUEUED = 2;

    /** One pose: the anchor block's corner in the world, and the rotation (a unit quaternion). */
    public record Pose(long tick, double x, double y, double z, double qx, double qy, double qz, double qw) {
    }

    private final ArrayDeque<Pose> queued = new ArrayDeque<>();
    private Pose previous;
    private Pose current;
    private long lastTick = Long.MIN_VALUE;

    /** A pose from the server; older ticks than one already taken are ignored. */
    public void add(Pose pose) {
        if (pose.tick() <= lastTick) {
            return;
        }
        lastTick = pose.tick();
        if (current == null) {
            previous = pose;
            current = pose;
        } else {
            queued.add(pose);
        }
    }

    /** One client tick: the next pose becomes the one drawn at the end of the tick. */
    public void tick() {
        if (current == null) {
            return;
        }
        previous = current;
        while (queued.size() > MAX_QUEUED) {
            queued.poll();
        }
        Pose next = queued.poll();
        if (next != null) {
            current = next;
        }
    }

    /** The ship crosses a seam: every pose here is from before it, and goes along, so that nothing is seen to move. */
    public void jump(ShipJump jump) {
        boolean still = previous == current;
        previous = previous == null ? null : jump(previous, jump);
        current = still ? previous : jump(current, jump);
        for (int i = queued.size(); i > 0; i--) {
            queued.add(jump(queued.remove(), jump));
        }
    }

    /** The ship is somewhere else at once, and stays there until the next pose from after that. */
    public void put(double x, double y, double z, double qx, double qy, double qz, double qw) {
        queued.clear();
        previous = new Pose(lastTick, x, y, z, qx, qy, qz, qw);
        current = previous;
    }

    private static Pose jump(Pose pose, ShipJump jump) {
        Vec3 at = jump.move(new Vec3(pose.x, pose.y, pose.z));
        double[] q = jump.turn(pose.qx, pose.qy, pose.qz, pose.qw);
        return new Pose(pose.tick, at.x, at.y, at.z, q[0], q[1], q[2], q[3]);
    }

    public boolean hasPose() {
        return current != null;
    }

    /** True if the ship is drawn still: no pose in between ticks to go to. */
    public boolean still() {
        return previous == current && queued.isEmpty();
    }

    /** The pose drawn {@code partialTick} of the way through the current tick; null before the first pose. */
    public Pose at(float partialTick) {
        if (current == null) {
            return null;
        }
        Pose a = previous;
        Pose b = current;
        if (a == b) {
            return b;
        }
        double t = partialTick;
        double[] q = slerp(a, b, t);
        return new Pose(b.tick(), a.x() + (b.x() - a.x()) * t, a.y() + (b.y() - a.y()) * t,
                a.z() + (b.z() - a.z()) * t, q[0], q[1], q[2], q[3]);
    }

    /** Spherical interpolation from a's rotation to b's, along the shorter arc. */
    static double[] slerp(Pose a, Pose b, double t) {
        double bx = b.qx();
        double by = b.qy();
        double bz = b.qz();
        double bw = b.qw();
        double dot = a.qx() * bx + a.qy() * by + a.qz() * bz + a.qw() * bw;
        if (dot < 0) {
            dot = -dot;
            bx = -bx;
            by = -by;
            bz = -bz;
            bw = -bw;
        }
        double wa;
        double wb;
        if (dot > 0.9995) {
            wa = 1 - t;
            wb = t;
        } else {
            double theta = Math.acos(dot);
            double sin = Math.sin(theta);
            wa = Math.sin((1 - t) * theta) / sin;
            wb = Math.sin(t * theta) / sin;
        }
        double x = wa * a.qx() + wb * bx;
        double y = wa * a.qy() + wb * by;
        double z = wa * a.qz() + wb * bz;
        double w = wa * a.qw() + wb * bw;
        double n = Math.sqrt(x * x + y * y + z * z + w * w);
        return new double[] {x / n, y / n, z / n, w / n};
    }
}
