package io.github.chabelabela.worldengine.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

class MapViewTest {
    private static final double RADIUS = 10_000;

    private static MapView view(Vector3d focus, double yaw, double pitch, double distance) {
        return MapView.of(focus, yaw, pitch, distance, new Vector3d(), RADIUS, 640, 360);
    }

    @Test
    void whatItIsTurnedAboutIsInTheMiddleAndNorthIsUp() {
        Vector3d focus = new Vector3d(500, -200, 900);
        for (double yaw = -7; yaw < 7; yaw += 0.7) {
            for (double pitch = -1.55; pitch <= 1.55; pitch += 0.31) {
                MapView view = view(focus, yaw, pitch, 40_000);
                MapView.Spot middle = view.spot(focus);
                assertEquals(320, middle.x(), 1e-6);
                assertEquals(180, middle.y(), 1e-6);
                assertEquals(40_000, middle.away(), 1e-6);
                MapView.Spot north = view.spot(new Vector3d(focus).add(0, 1_000, 0));
                assertEquals(320, north.x(), 1e-6, "no tilt");
                assertTrue(north.y() < 180, "north is up at " + yaw + ", " + pitch);
            }
        }
    }

    @Test
    void fromTheSunTheMorningSideIsLeft() {
        // Planets turn towards the east, +Y being north: seen from +X, the east is at −Z, on the right.
        MapView view = view(new Vector3d(), 0, 0, 40_000);
        assertEquals(new Vector3d(40_000, 0, 0), view.eye());
        assertTrue(view.spot(new Vector3d(0, 0, -1_000)).x() > 320);
        // One radian to the east of that, one looks from there.
        assertTrue(view(new Vector3d(), 1, 0, 40_000).eye().z < 0);
    }

    @Test
    void whatIsBehindTheEyeOrAPlanetIsNotSeen() {
        MapView view = view(new Vector3d(), 0, 0, 40_000);
        assertNull(view.spot(new Vector3d(41_000, 0, 0)));
        Vector3d planet = new Vector3d();
        assertTrue(view.hides(planet, RADIUS, new Vector3d(-12_000, 0, 0)));
        assertTrue(view.hides(planet, RADIUS, new Vector3d(-10_000, 0, 0)));
        assertFalse(view.hides(planet, RADIUS, new Vector3d(10_000, 0, 0)), "the near side");
        assertFalse(view.hides(planet, RADIUS, new Vector3d(12_000, 0, 0)));
        assertFalse(view.hides(planet, RADIUS, new Vector3d(0, 12_000, 0)));
        assertFalse(view.hides(planet, RADIUS, new Vector3d(80_000, 0, 0)), "what is behind the eye");
    }

    @Test
    void nobodyLooksFromInsideAPlanet() {
        Vector3d ship = new Vector3d(10_500, 0, 0);
        for (double yaw = 0; yaw < 6.3; yaw += 0.1) {
            MapView view = view(ship, yaw, 0.2, 4_000);
            assertTrue(view.eye().length() >= RADIUS * 1.0199, "at " + view.eye().length());
            assertNotNull(view.spot(ship));
        }
        assertTrue(view(new Vector3d(), 0, 0, 500).eye().length() >= RADIUS * 1.0199);
    }

    /** The globes, which the graphics card draws, are where the lines are, which are worked out here. */
    @Test
    void globesAreWhereLinesAre() {
        Random random = new Random(1);
        Vector3d centre = new Vector3d(3_000, 500, -7_000);
        MapView view = view(new Vector3d(1_000, 2_000, 3_000), 2.1, 0.6, 60_000);
        double turned = 1.3;
        Matrix4f projection = new Matrix4f().setPerspective((float) Math.toRadians(MapView.FOV), 640F / 360, 0.001F,
                10_000);
        Matrix4f all = projection.mul(view.ball(centre, 2_600, turned), new Matrix4f());
        for (int i = 0; i < 100; i++) {
            Vector3d on = new Vector3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize();
            Vector4f clip = all.transform(new Vector4f((float) on.x, (float) on.y, (float) on.z, 1));
            Vector3d place = on.rotateY(turned, new Vector3d()).mul(2_600).add(centre);
            MapView.Spot spot = view.spot(place);
            assertEquals(spot.x(), 320 + 320 * clip.x / clip.w, 0.01);
            assertEquals(spot.y(), 180 - 180 * clip.y / clip.w, 0.01);
        }
    }
}
