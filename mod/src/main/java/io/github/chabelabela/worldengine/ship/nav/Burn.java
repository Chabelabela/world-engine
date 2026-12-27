package io.github.chabelabela.worldengine.ship.nav;

import io.github.chabelabela.worldengine.nativebridge.Heading;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import org.joml.Vector3d;

/**
 * A burn that a pilot plans (M5f): when the ships' clock is at {@code at}, their ship, which will be {@code there} by
 * then if nobody touches its engines, is to get so much faster, in m/s: {@code along} the way it goes, {@code normal} to
 * its orbit and {@code outwards}, each of them the way of the {@link Heading} of that name.
 */
public record Burn(int body, double at, SpaceState there, double along, double normal, double outwards) {
    /** Done to so many m/s, it is done. */
    private static final double DONE = 0.3;

    /** One that changes nothing yet, {@code after} seconds along {@code course}. */
    public static Burn on(NativeOrbits orbits, Course course, double after) {
        return new Burn(course.body(), course.clock().ships() + after, orbits.propagate(course.body(), course.from(),
                after), 0, 0, 0);
    }

    public Burn with(double along, double normal, double outwards) {
        return new Burn(body, at, there, along, normal, outwards);
    }

    /** By what it changes the ship's velocity, along axes that don't turn. */
    public Vector3d change() {
        Ways ways = Ways.of(new Vector3d(there.x(), there.y(), there.z()),
                new Vector3d(there.vx(), there.vy(), there.vz()));
        Vector3d change = new Vector3d();
        add(change, ways.way(Heading.PROGRADE), along);
        add(change, ways.way(Heading.NORMAL), normal);
        add(change, ways.way(Heading.OUTWARDS), outwards);
        return change;
    }

    private static void add(Vector3d to, Vector3d way, double speed) {
        if (way != null) {
            to.fma(speed, way);
        }
    }

    /** Where the ship goes after it, if it were over in no time; {@code now} is what the clocks show. */
    public Course after(NativeOrbits orbits, SpaceClock now) {
        Vector3d change = change();
        return Course.of(orbits, body, new SpaceState(there.x(), there.y(), there.z(), there.vx() + change.x,
                there.vy() + change.y, there.vz() + change.z), now.after(at - now.ships()));
    }

    /**
     * What is left of it to do, along axes that don't turn, for a ship that is at {@code state} when the clocks show
     * {@code now}: by what its velocity would differ from the one that is wanted, when it is where it burns.
     */
    public Vector3d left(NativeOrbits orbits, SpaceState state, SpaceClock now) {
        SpaceState then = orbits.propagate(body, state, at - now.ships());
        return change().add(there.vx() - then.vx(), there.vy() - then.vy(), there.vz() - then.vz());
    }

    /**
     * Whether it is over, with {@code left} of it to do as {@link #left} tells, when it should begin in {@code begins}
     * seconds.
     */
    public boolean done(Vector3d left, double begins) {
        Vector3d change = change();
        double all = change.length();
        if (all == 0) {
            return false;
        }
        double much = left.length();
        // With a small one, a single tick can take the ship from the beginning to far past the end.
        boolean begun = much < 0.9 * all || begins <= 0;
        return begun && (left.dot(change) <= 0 || much < Math.min(DONE, all / 10));
    }

    /** The seconds that engines which push with {@code push} N and burn {@code flow} kg/s take for {@code speed} m/s. */
    public static double seconds(double speed, double mass, double push, double flow) {
        return push <= 0 || flow <= 0 ? Double.POSITIVE_INFINITY : mass * (1 - Math.exp(-speed * flow / push)) / flow;
    }
}
