package io.github.chabelabela.worldengine.ship.nav;

import io.github.chabelabela.worldengine.nativebridge.Body;
import io.github.chabelabela.worldengine.nativebridge.Conic;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.nativebridge.SphereCrossing;
import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3d;

/**
 * Where a ship goes if nobody touches its engines any more (M3d): from {@code from} about {@code body}, when the clocks
 * say {@code clock}, along {@code path}, until {@code end} happens {@code after} seconds later. If it doesn't within
 * the next turn, or for a long time on a path that never closes, {@code end} is {@link End#NONE}.
 *
 * <p>Places are in metres from the body's centre, along axes that don't turn.
 */
public record Course(int body, SpaceState from, SpaceClock clock, Conic path, End end, double after, int into) {
    /** How a course ends. */
    public enum End {
        NONE,
        /** It comes down to the body's datum, the height of the sea. */
        GROUND,
        /** It gets into the sphere of influence of the body {@code into}. */
        SPHERE
    }

    /** How many seconds are looked ahead on a path that never closes, or takes even longer. */
    private static final double HORIZON = 40_000;
    /** A path whose lowest point is this near to the centre, in metres, goes as good as straight up and down. */
    private static final double STRAIGHT = 1;

    public static Course of(NativeOrbits orbits, int body, SpaceState from, SpaceClock clock) {
        Conic path = orbits.conic(body, from);
        double horizon = Math.min(HORIZON, path.period());
        double ground = untilDown(orbits, body, from, path);
        SphereCrossing crossing = orbits.nextCrossing(body, from, clock, Math.min(horizon, ground));
        if (crossing.into() >= 0) {
            return new Course(body, from, clock, path, End.SPHERE, crossing.after(), crossing.into());
        }
        return ground <= horizon ? new Course(body, from, clock, path, End.GROUND, ground, -1)
                : new Course(body, from, clock, path, End.NONE, horizon, -1);
    }

    /** The seconds until something that coasts from {@code from} comes down to the datum of {@code body}, or infinite. */
    private static double untilDown(NativeOrbits orbits, int body, SpaceState from, Conic path) {
        double radius = orbits.body(body).radius();
        if (path.periapsis() >= radius || !(path.untilPeriapsis() < Double.POSITIVE_INFINITY)) {
            return Double.POSITIVE_INFINITY;
        }
        boolean rises = from.x() * from.vx() + from.y() * from.vy() + from.z() * from.vz() > 0;
        double low = rises ? path.untilApoapsis() : 0;
        double high = path.untilPeriapsis();
        if (orbits.propagate(body, from, low).distance() <= radius) {
            return low;
        }
        for (int i = 0; i < 50 && high - low > 1.0e-4; i++) {
            double middle = (low + high) / 2;
            if (orbits.propagate(body, from, middle).distance() > radius) {
                low = middle;
            } else {
                high = middle;
            }
        }
        return high;
    }

    /** Whether the ship goes round and round. */
    public boolean closed() {
        return end == End.NONE && path.inverseAxis() > 0 && after >= path.period();
    }

    /** What follows once the ship is at another body, or null. */
    public Course next(NativeOrbits orbits) {
        if (end != End.SPHERE) {
            return null;
        }
        SpaceClock then = clock.after(after);
        SpaceState there = orbits.propagate(body, from, after);
        boolean inwards = orbits.body(into).parent() == body;
        SpaceState moon = orbits.bodyState(inwards ? into : body, then.planets());
        double sign = inwards ? -1 : 1;
        double moves = sign * clock.pace(); // the moon goes by the planets' clock
        return of(orbits, into, new SpaceState(there.x() + sign * moon.x(), there.y() + sign * moon.y(),
                there.z() + sign * moon.z(), there.vx() + moves * moon.vx(), there.vy() + moves * moon.vy(),
                there.vz() + moves * moon.vz()), then);
    }

    /** Points along the course from its beginning to its end, {@code pieces} + 1 of them. */
    public List<Vector3d> line(NativeOrbits orbits, int pieces) {
        List<Vector3d> points = new ArrayList<>(pieces + 1);
        if (path.periapsis() < STRAIGHT) {
            for (int i = 0; i <= pieces; i++) {
                points.add(place(orbits.propagate(body, from, after * i / pieces)));
            }
            return points;
        }
        double start = anomaly(path, from);
        double stop = closed() ? start + 2 * Math.PI : anomaly(path, orbits.propagate(body, from, after));
        if (stop <= start) {
            stop += 2 * Math.PI;
        }
        for (int i = 0; i <= pieces; i++) {
            points.add(at(path, start + (stop - start) * i / pieces));
        }
        return points;
    }

    /** All of the way {@code body} goes round its parent, {@code pieces} + 1 points of it. */
    public static List<Vector3d> way(NativeOrbits orbits, Body body, double planets, int pieces) {
        SpaceState now = orbits.bodyState(body.index(), planets);
        Conic path = orbits.conic(body.parent(), now);
        double start = anomaly(path, now);
        List<Vector3d> points = new ArrayList<>(pieces + 1);
        for (int i = 0; i <= pieces; i++) {
            points.add(at(path, start + 2 * Math.PI * i / pieces));
        }
        return points;
    }

    /** Where the ship is lowest. */
    public Vector3d periapsis() {
        return new Vector3d(path.px(), path.py(), path.pz()).mul(path.periapsis());
    }

    /** Where the ship is highest, or null on an escape. */
    public Vector3d apoapsis() {
        return path.apoapsis() < Double.POSITIVE_INFINITY
                ? new Vector3d(path.px(), path.py(), path.pz()).mul(-path.apoapsis()) : null;
    }

    /** Where the course ends. */
    public Vector3d last(NativeOrbits orbits) {
        return place(orbits.propagate(body, from, after));
    }

    /** Whether the ship gets to where it is lowest, or highest, before the course ends. */
    public boolean reaches(double until) {
        return end == End.NONE || until <= after;
    }

    private static Vector3d place(SpaceState state) {
        return new Vector3d(state.x(), state.y(), state.z());
    }

    /** How far round {@code state} is from the lowest point of {@code path}, in radians, the way it goes. */
    private static double anomaly(Conic path, SpaceState state) {
        Vector3d p = new Vector3d(path.px(), path.py(), path.pz());
        Vector3d q = new Vector3d(path.nx(), path.ny(), path.nz()).cross(p);
        Vector3d at = place(state);
        return Math.atan2(at.dot(q), at.dot(p));
    }

    private static Vector3d at(Conic path, double anomaly) {
        double cos = Math.cos(anomaly);
        double distance = path.periapsis() * (1 + path.eccentricity()) / (1 + path.eccentricity() * cos);
        Vector3d p = new Vector3d(path.px(), path.py(), path.pz());
        Vector3d q = new Vector3d(path.nx(), path.ny(), path.nz()).cross(p, new Vector3d());
        return p.mul(distance * cos).add(q.mul(distance * Math.sin(anomaly)));
    }
}
