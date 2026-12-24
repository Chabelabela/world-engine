package io.github.chabelabela.worldengine.ship;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import org.junit.jupiter.api.Test;

class ShipGeometryTest {
    private static final double H = Math.sqrt(0.5); // sin and cos of 45°: a quarter turn
    private static final int[] MIN = {0, 0, 0};
    private static final int[] MAX = {1, 2, 3};

    private static ShipMotion at(double qx, double qy, double qz, double qw, double v, double w) {
        return new ShipMotion(10, 20, 30, qx, qy, qz, qw, v, 0, 0, w, 0, 0);
    }

    @Test
    void quarterTurnsFollowTheRightHandRule() {
        double[] x = {1, 0, 0};
        double[] y = {0, 1, 0};
        double[] z = {0, 0, 1};
        ShipMotion aboutX = at(H, 0, 0, H, 0, 0);
        ShipMotion aboutY = at(0, H, 0, H, 0, 0);
        ShipMotion aboutZ = at(0, 0, H, H, 0, 0);
        assertArrayEquals(x, ShipGeometry.rotate(aboutX, x), 1e-12);
        assertArrayEquals(z, ShipGeometry.rotate(aboutX, y), 1e-12);
        assertArrayEquals(new double[] {0, -1, 0}, ShipGeometry.rotate(aboutX, z), 1e-12);
        assertArrayEquals(new double[] {0, 0, -1}, ShipGeometry.rotate(aboutY, x), 1e-12);
        assertArrayEquals(y, ShipGeometry.rotate(aboutY, y), 1e-12);
        assertArrayEquals(x, ShipGeometry.rotate(aboutY, z), 1e-12);
        assertArrayEquals(y, ShipGeometry.rotate(aboutZ, x), 1e-12);
        assertArrayEquals(new double[] {-1, 0, 0}, ShipGeometry.rotate(aboutZ, y), 1e-12);
        assertArrayEquals(z, ShipGeometry.rotate(aboutZ, z), 1e-12);
    }

    @Test
    void aStillShipFillsItsBlocksPlusTheMargin() {
        double[] box = ShipGeometry.worldBox(at(0, 0, 0, 1, 0, 0), MIN, MAX, 2);
        assertArrayEquals(new double[] {8, 18, 28, 14, 25, 36}, box, 1e-12);
    }

    @Test
    void aTurnedShipFillsTheTurnedBox() {
        // A quarter turn about +y swaps its 2 (x) by 4 (z) footprint: it is now 4 wide in x and 2 in z.
        double[] box = ShipGeometry.worldBox(at(0, H, 0, H, 0, 0), MIN, MAX, 2);
        assertArrayEquals(new double[] {4 + 4, 3 + 4, 2 + 4},
                new double[] {box[3] - box[0], box[4] - box[1], box[5] - box[2]}, 1e-9);
    }

    @Test
    void speedAndSpinGrowTheBox() {
        ShipMotion still = at(0, 0, 0, 1, 0, 0);
        double[] base = ShipGeometry.worldBox(still, MIN, MAX, 2);
        double[] fast = ShipGeometry.worldBox(at(0, 0, 0, 1, 10, 0), MIN, MAX, 2);
        double[] spinning = ShipGeometry.worldBox(at(0, 0, 0, 1, 0, 1), MIN, MAX, 2);
        double speedGrow = 1;
        double spinGrow = 0.1 * Math.sqrt(2 * 2 + 3 * 3 + 4 * 4);
        for (int i = 0; i < 6; i++) {
            double sign = i < 3 ? -1 : 1;
            // Only along +x, the way it goes.
            assertArrayEquals(new double[] {base[i] + (i == 3 ? speedGrow : 0)}, new double[] {fast[i]}, 1e-9);
            assertArrayEquals(new double[] {base[i] + sign * spinGrow}, new double[] {spinning[i]}, 1e-9);
        }
    }
}
