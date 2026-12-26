package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.space.SpacePlace;
import io.github.chabelabela.worldengine.client.space.SpaceView;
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
    static final double GLIDE = 0.75;

    private final NativeOrbits orbits;
    private final OrbitClock clock;
    private SpacePayloads.Orbit told;
    /** How far from where it should be the ship is shown, metres and a turn, at the end of this tick and before it. */
    private final Vector3d off = new Vector3d();
    private final Vector3d offBefore = new Vector3d();
    private final Quaterniond offTurn = new Quaterniond();
    private final Quaterniond offTurnBefore = new Quaterniond();

    /** {@code clock} has been told what {@code told} says. */
    OrbitTrack(NativeOrbits orbits, OrbitClock clock, SpacePayloads.Orbit told) {
        this.orbits = orbits;
        this.clock = clock;
        this.told = told;
    }

    /** What the server last told. */
    SpacePayloads.Orbit told() {
        return told;
    }

    /** The server tells anew, and has told the clock. */
    void tell(SpacePayloads.Orbit word) {
        SpacePlace shown = at(1, word.centre());
        told = word;
        goOnFrom(shown);
    }

    /** The ship is seen where its centre of mass was at {@code shown}, turned so, and gets to where it is from there. */
    private void goOnFrom(SpacePlace shown) {
        setOff(new Vector3d(), new Quaterniond());
        SpacePlace right = at(1);
        setOff(shown.place().sub(right.place(), new Vector3d()),
                shown.turn().mul(right.turn().conjugate(new Quaterniond()), new Quaterniond()));
    }

    /** The ship was a piece of the one of {@code whole} until now, and goes on from where that is seen. */
    void goOnFrom(OrbitTrack whole) {
        goOnFrom(whole.at(1, centre()));
    }

    /**
     * The ship has just come into orbit, and was drawn until now with its centre of mass and turned as {@code drawn}, some
     * ticks after the server had it there: from there it goes on, and catches up little by little. If it {@code leads},
     * the clock goes on from there with it, so that nothing is seen of the change; else it is seen from another.
     */
    void goOnFrom(SpaceView.AtPlanet drawn, boolean leads) {
        if (drawn.body() != told.body()) {
            return;
        }
        if (leads) {
            double latest = told.clock().ships();
            Vector3d there = atPlanet(latest);
            Vector3d step = there.sub(atPlanet(latest - 0.05), new Vector3d());
            double behind = step.lengthSquared() == 0 ? 0
                    : there.sub(drawn.place()).dot(step) / step.lengthSquared();
            clock.set(latest - Math.clamp(behind, 0, OrbitClock.OFF) / 20);
        }
        SpaceClock now = clock(1);
        Quaterniond toSpace = toSpace(now);
        Vector3d place = toSpace.transform(new Vector3d(drawn.place()))
                .add(SpacePlace.centre(orbits, told.body(), now.planets()));
        goOnFrom(new SpacePlace(told.body(), place, toSpace.mul(drawn.turn()), now));
    }

    /** Where the ship is when its clock says {@code time}, from the middle of its body and along the axes of that. */
    private Vector3d atPlanet(double time) {
        ShipMotion motion = motion(time);
        return toSpace(told.clock().after(time - told.clock().ships())).conjugate()
                .transform(new Vector3d(motion.x(), motion.y(), motion.z()));
    }

    private Quaterniond toSpace(SpaceClock clock) {
        return SpaceView.toSpace(WorldEngineMod.core(), orbits.body(told.body()), clock.planets());
    }

    private void setOff(Vector3d metres, Quaterniond turn) {
        off.set(metres);
        offBefore.set(metres);
        offTurn.set(turn);
        offTurnBefore.set(turn);
    }

    /** One client tick. */
    void tick() {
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
        return at(partialTick, told.centre());
    }

    /** As {@link #at(float)}, but where the place {@code of} in the ship is. */
    SpacePlace at(float partialTick, Vec3 of) {
        SpaceClock time = clock(partialTick);
        ShipMotion motion = motion(time.ships());
        Quaterniond turn = offTurnBefore.slerp(offTurn, partialTick, new Quaterniond());
        turn.mul(new Quaterniond(motion.qx(), motion.qy(), motion.qz(), motion.qw())).normalize();
        Vec3 from = of.subtract(told.centre());
        Vector3d place = turn.transform(new Vector3d(from.x, from.y, from.z))
                .add(SpacePlace.centre(orbits, told.body(), time.planets()))
                .add(motion.x(), motion.y(), motion.z()).add(offBefore.lerp(off, partialTick, new Vector3d()));
        return new SpacePlace(told.body(), place, turn, time);
    }

    /** What time it is for the ship, {@code partialTick} of the way through the current tick. */
    SpaceClock clock(float partialTick) {
        return told.clock().after(clock.at(partialTick) - told.clock().ships());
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
