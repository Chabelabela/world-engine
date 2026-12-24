package io.github.chabelabela.worldengine.ship.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.nativebridge.Body;
import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import java.nio.file.Path;
import java.util.List;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class CourseTest {
    private static final SpaceClock NOW = new SpaceClock(500, 1_234, 1);
    private static NativeOrbits orbits;
    private static Body home;
    private static Body moon;

    @BeforeAll
    static void loadCore() {
        orbits = NativeCore.load(Path.of(System.getProperty("worldengine.native.path"))).orbits();
        home = orbits.body(0);
        moon = orbits.body(1);
    }

    /** At its lowest point, {@code low} metres up on the side of the sun, on the way to {@code high} metres up. */
    private static SpaceState from(double low, double high) {
        double r = home.radius() + low;
        double a = (r + home.radius() + high) / 2;
        return new SpaceState(r, 0, 0, 0, 0, -Math.sqrt(home.mu() * (2 / r - 1 / a)));
    }

    private static Vector3d place(SpaceState s) {
        return new Vector3d(s.x(), s.y(), s.z());
    }

    /** That {@code line} is where the ship really comes along, and in that order. */
    private static void assertFollows(Course course, List<Vector3d> line, double tolerance) {
        assertEquals(0, line.getFirst().distance(place(course.from())), tolerance);
        double seconds = 0;
        for (Vector3d point : line) {
            // Go on until the ship is as near to the point as it gets.
            double best = Double.POSITIVE_INFINITY;
            for (double step = course.after() / 2_000; step > course.after() / 1.0e8; step /= 10) {
                while (true) {
                    double next = place(orbits.propagate(course.body(), course.from(), seconds + step)).distance(point);
                    if (next > best) {
                        break;
                    }
                    best = next;
                    seconds += step;
                }
                seconds = Math.max(0, seconds - step);
                best = place(orbits.propagate(course.body(), course.from(), seconds)).distance(point);
            }
            assertEquals(0, best, tolerance);
        }
    }

    @Test
    void anOrbitGoesRoundAndRound() {
        Course course = Course.of(orbits, 0, from(2_000, 6_000), NOW);
        assertSame(Course.End.NONE, course.end());
        assertTrue(course.closed());
        assertNull(course.next(orbits));
        assertEquals(home.radius() + 2_000, course.periapsis().length(), 1e-3);
        assertEquals(-home.radius() - 6_000, course.apoapsis().x, 1e-3);
        List<Vector3d> line = course.line(orbits, 90);
        assertEquals(91, line.size());
        assertEquals(0, line.getFirst().distance(line.getLast()), 1e-3);
        assertFollows(course, line.subList(0, 90), 0.5);
    }

    @Test
    void aShortHopEndsOnTheGround() {
        SpaceState up = from(0, 3_000);
        SpaceState from = orbits.propagate(0, new SpaceState(up.x(), up.y(), up.z(), up.vx() + 80, up.vy(),
                0.5 * up.vz()), 3);
        Course course = Course.of(orbits, 0, from, NOW);
        assertSame(Course.End.GROUND, course.end());
        assertEquals(home.radius(), course.last(orbits).length(), 0.1);
        assertTrue(course.reaches(course.path().untilApoapsis()));
        assertTrue(!course.reaches(course.path().untilPeriapsis()));
        assertFollows(course, course.line(orbits, 30), 0.5);
        // Straight up, there is no way round to go by.
        Course hop = Course.of(orbits, 0, new SpaceState(home.radius() + 100, 0, 0, 50, 0, 0), NOW);
        assertSame(Course.End.GROUND, hop.end());
        assertEquals(home.radius() + 100, hop.line(orbits, 30).getFirst().x, 1e-6);
        assertEquals(home.radius(), hop.line(orbits, 30).getLast().x, 0.1);
    }

    /** The way to the moon goes on about the moon, and from there back to home. */
    @Test
    void theWayToTheMoonGoesOnThere() {
        double r = home.radius() + 2_000;
        double far = place(orbits.bodyState(1, 0)).length();
        double flight = Math.PI * Math.sqrt(Math.pow((r + far) / 2, 3) / home.mu());
        Course there = null;
        // Try the way at all hours: once the moon is where the ship gets to.
        for (double planets = 0; planets < moon.day() && there == null; planets += 40) {
            Course course = Course.of(orbits, 0, from(2_000, far - home.radius()), new SpaceClock(0, planets, 1));
            there = course.end() == Course.End.SPHERE && course.after() < flight ? course : null;
        }
        assertTrue(there != null && there.into() == 1);
        assertFollows(there, there.line(orbits, 60), 1);
        Course about = there.next(orbits);
        assertEquals(1, about.body());
        assertEquals(moon.influence(), place(about.from()).length(), 1);
        assertEquals(there.clock().ships() + there.after(), about.clock().ships(), 1e-9);
        // The speeds against each other: 0.1 s later, both ways of reckoning agree.
        SpaceClock later = about.clock().after(0.1);
        Vector3d direct = place(orbits.propagate(0, there.from(), there.after() + 0.1))
                .sub(place(orbits.bodyState(1, later.planets())));
        assertEquals(0, direct.distance(place(orbits.propagate(1, about.from(), 0.1))), 0.01);
        assertTrue(about.end() == Course.End.GROUND || about.end() == Course.End.SPHERE && about.into() == 0);
        if (about.end() == Course.End.SPHERE) {
            assertEquals(moon.influence(), about.last(orbits).length(), 1);
            assertEquals(0, about.next(orbits).body());
        }
    }

    @Test
    void theMoonGoesRound() {
        List<Vector3d> way = Course.way(orbits, moon, 777, 48);
        assertEquals(0, way.getFirst().distance(place(orbits.bodyState(1, 777))), 1e-3);
        assertEquals(0, way.get(12).distance(place(orbits.bodyState(1, 777 + moon.day() / 4))), 1);
        assertEquals(0, way.getLast().distance(way.getFirst()), 1e-3);
    }

    @Test
    void itIsQuickEnoughForEveryTick() {
        double[] highest = {6_000, 45_000, 60_000, 900_000, -8_000};
        long[] worst = new long[highest.length];
        for (int round = 0; round < 400; round++) {
            for (int i = 0; i < highest.length; i++) {
                long start = System.nanoTime();
                Course course = Course.of(orbits, 0, from(2_000, highest[i]), new SpaceClock(0, round * 7, 1));
                course.next(orbits);
                long took = System.nanoTime() - start;
                worst[i] += round < 200 ? 0 : took / 200;
            }
        }
        System.out.println("A course takes, in ns: " + java.util.Arrays.toString(worst));
        for (long ns : worst) {
            assertTrue(ns < 5_000_000, ns + " ns");
        }
    }
}
