package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.client.space.SpacePlace;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.ship.ride.Pull;
import io.github.chabelabela.worldengine.ship.sync.SpacePayloads;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Where a ship in orbit is in space, on a client (M3c). The server only tells now and then ({@link SpacePayloads.Orbit}):
 * in between, the ship goes on along its orbit by this client's own clock, so that the view outside moves evenly however
 * the network does. Where a new word puts it somewhere else, it glides there.
 */
final class OrbitTrack {
    /** What is left after a tick of how far off the ship was shown. */
    private static final double GLIDE = 0.75;
    /** How much of its difference to the server's the clock makes up for with each word from there. */
    private static final double SETTLE = 0.1;
    /** A clock this many ticks off is set right at once. */
    private static final double OFF = 4;

    private final NativeOrbits orbits;
    private SpacePayloads.Orbit told;
    /** The ships' clock here, at the end of this tick and the one before. */
    private double now;
    private double before;
    /** How far from where it should be the ship is shown, metres and a turn, at the end of this tick and before it. */
    private final Vector3d off = new Vector3d();
    private final Vector3d offBefore = new Vector3d();
    private final Quaterniond offTurn = new Quaterniond();
    private final Quaterniond offTurnBefore = new Quaterniond();

    OrbitTrack(NativeOrbits orbits, SpacePayloads.Orbit told) {
        this.orbits = orbits;
        this.told = told;
        this.now = told.clock().ships();
        this.before = now;
    }

    /** What the server last told. */
    SpacePayloads.Orbit told() {
        return told;
    }

    void tell(SpacePayloads.Orbit word) {
        SpacePlace shown = at(1);
        double late = word.clock().ships() - now;
        boolean off = word.warp() != told.warp() || Math.abs(late) > OFF * word.warp() / 20;
        now += off ? late : late * SETTLE;
        before += off ? late : late * SETTLE;
        told = word;
        setOff(new Vector3d(), new Quaterniond());
        SpacePlace right = at(1);
        setOff(shown.place().sub(right.place(), new Vector3d()),
                shown.turn().mul(right.turn().conjugate(new Quaterniond()), new Quaterniond()));
    }

    private void setOff(Vector3d metres, Quaterniond turn) {
        off.set(metres);
        offBefore.set(metres);
        offTurn.set(turn);
        offTurnBefore.set(turn);
    }

    /** One client tick. */
    void tick() {
        before = now;
        now += told.warp() / 20;
        offBefore.set(off);
        off.mul(GLIDE);
        offTurnBefore.set(offTurn);
        new Quaterniond().slerp(offTurnBefore, GLIDE, offTurn);
    }

    /**
     * Where the ship's centre of mass is, and how the ship is turned, {@code partialTick} of the way through the
     * current tick.
     */
    SpacePlace at(float partialTick) {
        SpaceClock clock = clock(partialTick);
        ShipMotion motion = motion(clock.ships());
        Quaterniond turn = offTurnBefore.slerp(offTurn, partialTick, new Quaterniond());
        turn.mul(new Quaterniond(motion.qx(), motion.qy(), motion.qz(), motion.qw())).normalize();
        Vector3d place = SpacePlace.centre(orbits, told.body(), clock.planets())
                .add(motion.x(), motion.y(), motion.z()).add(offBefore.lerp(off, partialTick, new Vector3d()));
        return new SpacePlace(told.body(), place, turn, clock);
    }

    /** What time it is for the ship, {@code partialTick} of the way through the current tick. */
    SpaceClock clock(float partialTick) {
        return told.clock().after(before + (now - before) * partialTick - told.clock().ships());
    }

    /** How the ship moves about its body when the ships' clock says {@code time}, as far as this client knows. */
    ShipMotion motion(double time) {
        return told.after(orbits, time - told.clock().ships());
    }

    /** Where in the ship its centre of mass is. */
    Vec3 centre() {
        return told.centre();
    }

    Pull pull() {
        return told.pull();
    }
}
