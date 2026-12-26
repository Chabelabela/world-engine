package io.github.chabelabela.worldengine.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.ship.nav.Ways;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class BallViewTest {
    /** Over the equator, where up is +x, north is +y and east is -z; a ship's axes there are east, up and south. */
    private static final Ways WAYS = Ways.of(new Vector3d(9_000, 0, 0), new Vector3d(0, 0, -100));
    private static final Quaterniond LEVEL = new Quaterniond().setFromNormalized(new org.joml.Matrix3d(
            0, 0, -1, 1, 0, 0, 0, -1, 0));
    private static final Vector3d NORTH = new Vector3d(0, 0, -1);
    private static final Vector3d UP = new Vector3d(0, 1, 0);

    private static void assertAt(double x, double y, double z, Vector3d place) {
        assertTrue(place.distance(x, y, z) < 1e-9, place + ", wanted " + x + " " + y + " " + z);
    }

    @Test
    void aPlaneThatGoesNorth() {
        BallView view = BallView.of(WAYS, LEVEL, NORTH, NORTH);
        assertEquals(0, view.pitch(), 1e-9);
        assertEquals(0, view.heading() % 360, 1e-9);
        assertAt(0, 0, 1, view.place(WAYS.north()));
        assertAt(1, 0, 0, view.place(WAYS.east()));
        assertAt(0, 1, 0, view.place(WAYS.up()));
        assertAt(0, 0.5, Math.sqrt(0.75), view.place(view.way(0, Math.toRadians(30))));
    }

    @Test
    void itTurnsAndClimbs() {
        // To the east, and its nose up by 20 degrees.
        Quaterniond turn = new Quaterniond(LEVEL).rotateY(-Math.PI / 2).rotateX(Math.toRadians(20));
        BallView view = BallView.of(WAYS, turn, NORTH, NORTH);
        assertEquals(20, view.pitch(), 1e-9);
        assertEquals(90, view.heading(), 1e-9);
        // The horizon is below the middle then.
        assertAt(0, -Math.sin(Math.toRadians(20)), Math.cos(Math.toRadians(20)), view.place(WAYS.east()));
    }

    @Test
    void aRocketThatStands() {
        BallView view = BallView.of(WAYS, LEVEL, UP, NORTH);
        assertEquals(90, view.pitch(), 1e-9);
        assertAt(0, 0, 1, view.place(WAYS.up()));
        // Whoever leans forward, to the north, brings what is at the bottom up to the middle.
        assertAt(0, -1, 0, view.place(WAYS.north()));
        assertAt(1, 0, 0, view.place(WAYS.east()));
        BallView leans = BallView.of(WAYS, new Quaterniond(LEVEL).rotateX(Math.toRadians(-30)), UP, NORTH);
        assertEquals(60, leans.pitch(), 1e-9);
        assertEquals(0, leans.heading() % 360, 1e-9);
        assertAt(0, 0.5, Math.sqrt(0.75), leans.place(WAYS.up()));
    }

    @Test
    void aNoseToTheSide() {
        Vector3d right = new Vector3d(1, 0, 0);
        BallView view = BallView.of(WAYS, LEVEL, right, NORTH);
        assertEquals(90, view.heading(), 1e-9);
        assertAt(0, 1, 0, view.place(WAYS.up()));
    }
}
