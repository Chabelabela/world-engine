package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.ride.ShipJump;
import java.util.ArrayDeque;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;

/**
 * Where the client draws a ship, from the poses the server sends at up to 20 a second. Poses are queued and taken one
 * per client tick, like an entity's moves, and a frame draws the ship between the last two (position linearly,
 * rotation along the shorter arc). If poses bunch up, as after a lag spike, the queue is cut back to
 * {@link #MAX_QUEUED} at once rather than drawn late. A ship that stops gets no more poses and stays where it is.
 *
 * <p>A ship that comes from orbit ({@link #put}) goes on from where it was drawn, as fast as the server says, and little
 * by little gets to where its poses are: those come some ticks late, and nobody knows yet how many.
 */
public final class PoseTrack {
    /** Poses may wait this many ticks. */
    public static final int MAX_QUEUED = 2;
    /**
     * So many ticks after the server took a ship out of orbit, or into one, that is what a client draws, if all goes
     * well. In orbit it is drawn as late ({@link OrbitTrack}), so that nothing is seen of the change.
     */
    static final int LATE = 2;
    /** For so many ticks after it was put somewhere a ship gets to its poses little by little: by this part in a tick. */
    private static final int GLIDES = 60;
    private static final double GLIDE = 0.06;
    /** The tick of a pose that didn't come from the server. */
    private static final long UNKNOWN = Long.MIN_VALUE;

    /** One pose: the anchor block's corner in the world, and the rotation (a unit quaternion). */
    public record Pose(long tick, double x, double y, double z, double qx, double qy, double qz, double qw) {
    }

    private final ArrayDeque<Pose> queued = new ArrayDeque<>();
    /** Poses from before it was put where it is, to be drawn first. */
    private final ArrayDeque<Pose> behind = new ArrayDeque<>();
    private Pose previous;
    private Pose current;
    /** The last pose taken, which is the current one unless the ship still glides there. */
    private Pose taken;
    private int glides;
    /** How it moves and turns in a tick, as far as is known. */
    private Vec3 step = Vec3.ZERO;
    private Quaterniond spin = new Quaterniond();
    private long lastTick = UNKNOWN;
    private int paces;

    /** A pose from the server; older ticks than one already taken are ignored. */
    public void add(Pose pose) {
        if (pose.tick() <= lastTick) {
            return;
        }
        lastTick = pose.tick();
        if (current == null) {
            previous = pose;
            current = pose;
            taken = pose;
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
        Pose next = behind.isEmpty() ? queued.poll() : behind.poll();
        paces = glides > 0 ? 1 : 0;
        if (next != null) {
            if (glides == 0) {
                paces = taken.tick == UNKNOWN || next.tick == UNKNOWN ? 1 : (int) Math.min(next.tick - taken.tick, 100);
            }
            learn(taken, next);
            taken = next;
        }
        current = glides == 0 ? taken : glide();
    }

    /** How the ship moves, from two poses that follow each other. */
    private void learn(Pose from, Pose to) {
        long ticks = to.tick - from.tick;
        if (glides == 0 || ticks <= 0 || from.tick == UNKNOWN) {
            return;
        }
        step = new Vec3(to.x - from.x, to.y - from.y, to.z - from.z).scale(1.0 / ticks);
        Quaterniond turn = turn(to).mul(turn(from).conjugate());
        spin = new Quaterniond().slerp(turn, 1.0 / ticks);
    }

    /** On from where it is, and a little of the way to where it should be. */
    private Pose glide() {
        glides--;
        Vec3 on = new Vec3(current.x, current.y, current.z).add(step);
        Quaterniond turn = spin.mul(turn(current), new Quaterniond()).slerp(turn(taken), GLIDE).normalize();
        return new Pose(taken.tick, on.x + (taken.x - on.x) * GLIDE, on.y + (taken.y - on.y) * GLIDE,
                on.z + (taken.z - on.z) * GLIDE, turn.x, turn.y, turn.z, turn.w);
    }

    private static Quaterniond turn(Pose pose) {
        return new Quaterniond(pose.qx, pose.qy, pose.qz, pose.qw);
    }

    /** The ship crosses a seam: every pose here is from before it, and goes along, so that nothing is seen to move. */
    public void jump(ShipJump jump) {
        boolean still = previous == current;
        previous = previous == null ? null : jump(previous, jump);
        boolean there = taken == current;
        current = still ? previous : jump(current, jump);
        taken = there ? current : jump(taken, jump);
        step = jump.turn(step);
        double[] turned = jump.turn(0, 0, 0, 1);
        Quaterniond turn = new Quaterniond(turned[0], turned[1], turned[2], turned[3]);
        spin = turn.mul(spin, new Quaterniond()).mul(turn.conjugate(new Quaterniond()));
        for (ArrayDeque<Pose> poses : List.of(behind, queued)) {
            for (int i = poses.size(); i > 0; i--) {
                poses.add(jump(poses.remove(), jump));
            }
        }
    }

    /**
     * The ship is somewhere else at once, and goes on from there as {@code to} says until the next pose from after that.
     * What is drawn is late, so it begins {@link #LATE} ticks before, and one more for the tick that is about to come;
     * or where it was {@code drawn} last, if that is known.
     */
    void put(ShipMotion to, Pose drawn) {
        queued.clear();
        behind.clear();
        for (int ago = LATE; ago >= 0; ago--) {
            behind.add(before(to, ago / 20.0));
        }
        taken = before(to, (LATE + 1) / 20.0);
        current = drawn == null ? taken : drawn;
        previous = current;
        step = new Vec3(to.vx(), to.vy(), to.vz()).scale(0.05);
        spin = turn(before(to, 0)).mul(turn(before(to, 0.05)).conjugate());
        glides = to.equals(ShipMotion.at(to.x(), to.y(), to.z())) ? 0 : GLIDES;
    }

    /** The ship was a piece of the one of {@code whole} until now: it is drawn where that is, and goes on from there. */
    void goOnFrom(PoseTrack whole) {
        queued.clear();
        queued.addAll(whole.queued);
        behind.clear();
        behind.addAll(whole.behind);
        previous = whole.previous;
        current = whole.current;
        taken = whole.taken;
        glides = whole.glides;
        step = whole.step;
        spin = new Quaterniond(whole.spin);
        lastTick = whole.lastTick;
    }

    private Pose before(ShipMotion to, double seconds) {
        Quaterniond turn = new Quaterniond(to.qx(), to.qy(), to.qz(), to.qw());
        double spin = Math.sqrt(to.wx() * to.wx() + to.wy() * to.wy() + to.wz() * to.wz());
        if (spin > 0) {
            turn.premul(new Quaterniond().fromAxisAngleRad(to.wx() / spin, to.wy() / spin, to.wz() / spin,
                    -spin * seconds));
        }
        return new Pose(UNKNOWN, to.x() - to.vx() * seconds, to.y() - to.vy() * seconds, to.z() - to.vz() * seconds,
                turn.x, turn.y, turn.z, turn.w);
    }

    private static Pose jump(Pose pose, ShipJump jump) {
        Vec3 at = jump.move(new Vec3(pose.x, pose.y, pose.z));
        double[] q = jump.turn(pose.qx, pose.qy, pose.qz, pose.qw);
        return new Pose(pose.tick, at.x, at.y, at.z, q[0], q[1], q[2], q[3]);
    }

    /** The server's ticks between the last place and this tick's; 0 if this tick had no new one. */
    int paces() {
        return paces;
    }

    public boolean hasPose() {
        return current != null;
    }

    /** True if the ship is drawn still: no pose in between ticks to go to. */
    public boolean still() {
        return previous == current && queued.isEmpty() && behind.isEmpty() && glides == 0;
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
