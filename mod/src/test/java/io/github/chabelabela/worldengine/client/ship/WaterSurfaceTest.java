package io.github.chabelabela.worldengine.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class WaterSurfaceTest {
    /** Twice the area of the last piece, as a vector that points at whoever sees it against the clock. */
    private static double[] facing(WaterSurface surface, int count) {
        double[] sum = new double[3];
        for (int i = 1; i + 1 < count; i++) {
            double[] a = new double[3];
            double[] b = new double[3];
            for (int k = 0; k < 3; k++) {
                a[k] = surface.corner(i, k) - surface.corner(0, k);
                b[k] = surface.corner(i + 1, k) - surface.corner(0, k);
            }
            for (int k = 0; k < 3; k++) {
                sum[k] += a[(k + 1) % 3] * b[(k + 2) % 3] - a[(k + 2) % 3] * b[(k + 1) % 3];
            }
        }
        return sum;
    }

    @Test
    void levelWaterFillsItsBoxFromWallToWall() {
        WaterSurface surface = new WaterSurface(0, 1, 0, 0.75);
        for (boolean above : new boolean[] {true, false}) {
            int count = surface.cut(2, 4, -1, 2, 0, 1, above);
            assertEquals(4, count);
            double[] facing = facing(surface, count);
            assertEquals(above ? 12 : -12, facing[1], 1.0E-9);
            for (int i = 0; i < count; i++) {
                assertEquals(0.75, surface.corner(i, 1), 1.0E-9);
            }
        }
        assertEquals(0, surface.cut(2, 4, -1, 2, 1, 2, true), "it is below this box");
        assertEquals(0, surface.cut(2, 4, -1, 2, -1, 0.5, true), "and above this one");
        assertTrue(surface.isBelow(9, 0.8, 9) && !surface.isBelow(9, 0.7, 9));
    }

    @Test
    void tiltedWaterIsCutByFloorAndCeiling() {
        // At 45° about z through the middle of a cube: a rectangle, 1 by √2. A bit off, a corner of one.
        double s = Math.sqrt(0.5);
        WaterSurface surface = new WaterSurface(-s, s, 0, 0);
        int count = surface.cut(0, 1, 0, 1, 0, 1, true);
        double[] facing = facing(surface, count);
        assertEquals(2 * Math.sqrt(2), Math.sqrt(facing[0] * facing[0] + facing[1] * facing[1]), 1.0E-9);
        assertTrue(facing[1] > 0 && facing[0] < 0);
    }

    @Test
    void piecesStayInTheirBoxOnTheSurfaceAndFaceTheCamera() {
        Random random = new Random(7);
        int cut = 0;
        for (int n = 0; n < 5000; n++) {
            double[] up = {random.nextGaussian(), random.nextGaussian(), random.nextGaussian()};
            double length = Math.sqrt(up[0] * up[0] + up[1] * up[1] + up[2] * up[2]);
            for (int i = 0; i < 3; i++) {
                up[i] /= length;
            }
            double height = random.nextDouble(-1.5, 3);
            WaterSurface surface = new WaterSurface(up[0], up[1], up[2], height);
            double[] box = {0, 0, 0, 1 + random.nextInt(3), 1 + random.nextInt(3), 1 + random.nextInt(3)};
            boolean above = random.nextBoolean();
            int count = surface.cut(box[surface.u], box[surface.u + 3], box[surface.v], box[surface.v + 3],
                    box[surface.axis], box[surface.axis + 3], above);
            assertTrue(count == 0 || count >= 3 && count <= WaterSurface.MOST_CORNERS, "corners: " + count);
            for (int i = 0; i < count; i++) {
                double on = 0;
                for (int k = 0; k < 3; k++) {
                    double at = surface.corner(i, k);
                    on += at * up[k];
                    assertTrue(at >= box[k] - 1.0E-9 && at <= box[k + 3] + 1.0E-9);
                }
                assertEquals(height, on, 1.0E-9);
            }
            if (count > 0) {
                cut++;
                double[] facing = facing(surface, count);
                double seen = facing[0] * up[0] + facing[1] * up[1] + facing[2] * up[2];
                assertTrue(above ? seen > -1.0E-9 : seen < 1.0E-9);
            }
        }
        assertTrue(cut > 1000);
    }
}
