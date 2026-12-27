package io.github.chabelabela.worldengine.ship.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.nativebridge.Body;
import io.github.chabelabela.worldengine.nativebridge.Heading;
import io.github.chabelabela.worldengine.nativebridge.InSpace;
import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.OverGround;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import java.nio.file.Path;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class BurnTest {
    private static final SpaceClock NOW = new SpaceClock(500, 1_234, 1);
    private static NativeOrbits orbits;
    private static Body home;

    @BeforeAll
    static void loadCore() {
        orbits = NativeCore.load(Path.of(System.getProperty("worldengine.native.path"))).orbits();
        home = orbits.body(0);
    }

    /** Round the equator the way the planet turns, 3 km up. */
    private static SpaceState round() {
        double r = home.radius() + 3_000;
        return new SpaceState(r, 0, 0, 0, 0, -Math.sqrt(home.mu() / r));
    }

    private static void assertNear(Vector3d wanted, Vector3d is, double tolerance) {
        assertTrue(wanted.distance(is) < tolerance, is + ", wanted " + wanted);
    }

    @Test
    void theWaysOfAShip() {
        Ways ways = Ways.of(new Vector3d(5_000, 0, 0), new Vector3d(0, 0, -200));
        assertNear(new Vector3d(0, 0, -1), ways.way(Heading.PROGRADE), 1e-12);
        assertNear(new Vector3d(0, 0, 1), ways.way(Heading.RETROGRADE), 1e-12);
        assertNear(new Vector3d(0, 1, 0), ways.way(Heading.NORMAL), 1e-12);
        assertNear(new Vector3d(0, -1, 0), ways.way(Heading.ANTINORMAL), 1e-12);
        assertNear(new Vector3d(1, 0, 0), ways.way(Heading.OUTWARDS), 1e-12);
        assertNear(new Vector3d(-1, 0, 0), ways.way(Heading.INWARDS), 1e-12);
        assertNear(new Vector3d(1, 0, 0), ways.way(Heading.UP), 1e-12);
        assertNear(new Vector3d(0, 1, 0), ways.north(), 1e-12);
        assertNear(new Vector3d(0, 0, -1), ways.east(), 1e-12);
        // Outwards is square to the way it goes, when that isn't level.
        Ways climbs = Ways.of(new Vector3d(0, 0, 7_000), new Vector3d(30, 0, 40));
        assertNear(new Vector3d(-0.8, 0, 0.6), climbs.way(Heading.OUTWARDS), 1e-12);
        // Standing still, and going straight up, some of them are nowhere.
        Ways still = Ways.of(new Vector3d(0, 9_000, 0), new Vector3d(0.1, 0, 0));
        assertNull(still.way(Heading.PROGRADE));
        assertNull(still.way(Heading.NORMAL));
        assertNear(new Vector3d(0, 1, 0), still.way(Heading.OUTWARDS), 1e-12);
        assertEquals(1, still.north().length(), 1e-12); // over the pole
        assertNull(Ways.of(new Vector3d(0, 0, 1), new Vector3d(0, 0, 5)).way(Heading.NORMAL));
    }

    @Test
    void theGroundGoesRoundWithThePlanet() {
        for (int body = 0; body < 2; body++) {
            for (int face = 0; face < 6; face++) {
                SpaceClock clock = new SpaceClock(10, 700, 0.5);
                InSpace rests = orbits.toSpace(body, new OverGround(face, 900, 40, 700, 0, 0, 0), clock);
                SpaceState s = rests.state();
                assertNear(new Vector3d(s.vx(), s.vy(), s.vz()), Ways.ground(orbits.body(body), new Vector3d(s.x(), s.y(),
                        s.z()), clock), 1e-6);
            }
        }
    }

    @Test
    void aBurnRaisesTheOrbit() {
        SpaceState from = round();
        Course course = Course.of(orbits, 0, from, NOW);
        Burn burn = Burn.on(orbits, course, 60).with(20, 0, 0);
        assertEquals(20, burn.change().length(), 1e-9);
        Course after = burn.after(orbits, NOW);
        double r = home.radius() + 3_000;
        double v = Math.sqrt(home.mu() / r) + 20;
        assertEquals(1 / (2 / r - v * v / home.mu()) * 2 - r, after.path().apoapsis(), 1);
        assertEquals(r, after.path().periapsis(), 1);
        assertEquals(560, after.clock().ships(), 1e-9);
        assertEquals(1_294, after.clock().planets(), 1e-9);

        // Nothing is done yet, whenever one looks.
        for (double t : new double[] {0, 30, 60, 90}) {
            Vector3d left = burn.left(orbits, orbits.propagate(0, from, t), NOW.after(t));
            assertNear(burn.change(), left, 1e-3);
        }
        // Half of it done, half is left; all of it, and nothing is.
        SpaceState there = burn.there();
        Vector3d change = burn.change();
        for (double done : new double[] {0.5, 1}) {
            SpaceState now = orbits.propagate(0, new SpaceState(there.x(), there.y(), there.z(), there.vx() + done
                    * change.x, there.vy() + done * change.y, there.vz() + done * change.z), 12);
            assertNear(new Vector3d(change).mul(1 - done), burn.left(orbits, now, NOW.after(72)), 1e-3);
        }
    }

    @Test
    void sidewaysAndOutwards() {
        Burn burn = Burn.on(orbits, Course.of(orbits, 0, round(), NOW), 0).with(0, 30, -40);
        assertNear(new Vector3d(-40, 30, 0), burn.change(), 1e-6);
        Course tilted = burn.with(0, 30, 0).after(orbits, NOW);
        assertTrue(tilted.path().ny() < 0.999 && tilted.path().ny() > 0.98, "its plane tilts: " + tilted.path());
    }

    @Test
    void whenItIsDone() {
        Burn burn = Burn.on(orbits, Course.of(orbits, 0, round(), NOW), 60).with(20, 0, 0);
        Vector3d change = burn.change();
        assertFalse(burn.done(change, 50), "not begun yet");
        assertFalse(burn.done(change, 0), "it is time");
        assertFalse(burn.done(new Vector3d(change).mul(0.5), 0), "half of it");
        assertTrue(burn.done(new Vector3d(change).mul(0.01), 0), "all but the last bit");
        assertTrue(burn.done(new Vector3d(change).mul(-0.1), 0), "a bit more");
        assertFalse(burn.done(new Vector3d(change).mul(-2), 50), "the ship did something else before");

        // One tick of a strong engine is more than all of a small one.
        Burn small = burn.with(0.2, 0, 0);
        change = small.change();
        assertFalse(small.done(change, 0));
        assertTrue(small.done(new Vector3d(change).mul(-0.5), -0.1), "one tick too much");
        assertTrue(small.done(new Vector3d(change).mul(-3), -0.1), "far too much");
        assertFalse(small.done(new Vector3d(change).mul(-3), 20), "long before it is time");
        assertFalse(burn.with(0, 0, 0).done(new Vector3d(), -1), "nothing is planned yet");
    }

    @Test
    void howLongItTakes() {
        // 10 t, 1.25 MN at 2,850 m/s: 125 m/s² to begin with.
        double flow = 1.25e6 / 2_850;
        assertEquals(0.8, Burn.seconds(100, 10_000, 1.25e6, flow), 0.02);
        assertEquals(10_000 * (1 - Math.exp(-1)) / flow, Burn.seconds(2_850, 10_000, 1.25e6, flow), 1e-6);
        assertEquals(Double.POSITIVE_INFINITY, Burn.seconds(100, 10_000, 0, 0));
    }
}
