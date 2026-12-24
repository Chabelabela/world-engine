package io.github.chabelabela.worldengine.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4f;
import org.joml.Vector2d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class FlightMarksTest {
    /** Looks towards −Z, 70° from top to bottom, on a screen of 640 by 360. */
    private static final Matrix4f LOOK = new Matrix4f().setPerspective((float) Math.toRadians(70), 640F / 360, 0.05F, 100);
    private static final double RING = 135;

    private static Vector2d place(double x, double y, double z) {
        return FlightMarks.place(LOOK, new Vector3d(x, y, z), 640, 360);
    }

    @Test
    void whatIsInSightIsWhereItIsSeen() {
        Vector2d ahead = place(0, 0, -50);
        assertEquals(320, ahead.x, 1e-3);
        assertEquals(180, ahead.y, 1e-3);
        Vector2d upRight = place(0.2, 0.3, -1);
        double focal = 180 / Math.tan(Math.toRadians(35));
        assertEquals(320 + 0.2 * focal, upRight.x, 1e-2);
        assertEquals(180 - 0.3 * focal, upRight.y, 1e-2);
    }

    @Test
    void whatIsNotIsOnTheRingOnTheSideToTurnTo() {
        Vector2d right = place(1, 0, 0);
        assertEquals(-(320 + RING), right.x, 1e-3);
        assertEquals(180, right.y, 1e-3);
        Vector2d behindLeft = place(-0.1, 0, 1);
        assertEquals(-(320 - RING), behindLeft.x, 1e-3);
        Vector2d above = place(0, 1, 0.5);
        assertEquals(-320, above.x, 1e-3);
        assertEquals(180 - RING, above.y, 1e-3);
        Vector2d behind = place(0, 0, 1);
        assertTrue(behind.isFinite() && behind.x < 0, "straight behind: " + behind);
    }

    @Test
    void aMarkDoesNotJumpWhereItGetsOntoTheRing() {
        Vector2d last = null;
        for (double angle = 0; angle < Math.PI - 0.05; angle += 0.002) {
            Vector2d at = place(Math.sin(angle), 0.4 * Math.sin(angle), -Math.cos(angle));
            at.x = Math.abs(at.x);
            if (last != null) {
                assertTrue(at.distance(last) < 2, "at " + angle + " from " + last + " to " + at);
            }
            last = at;
        }
    }
}
