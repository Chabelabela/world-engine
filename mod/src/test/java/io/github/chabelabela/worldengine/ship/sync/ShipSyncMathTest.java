package io.github.chabelabela.worldengine.ship.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class ShipSyncMathTest {
    @Test
    void cellsRoundTripNegativeAndPositive() {
        int[][] cases = {{0, 0, 0}, {-1, -1, -1}, {255, 2047, -256}, {-256, -2048, 255}, {33_000_000, 5, -33_000_000}};
        for (int[] c : cases) {
            long packed = ShipCells.pack(c[0], c[1], c[2]);
            assertEquals(c[0], ShipCells.x(packed));
            assertEquals(c[1], ShipCells.y(packed));
            assertEquals(c[2], ShipCells.z(packed));
        }
    }

    @Test
    void sectionsAndIndicesFloorNegativeBlocks() {
        assertEquals(ShipCells.pack(-1, -1, -1), ShipCells.sectionOf(-1, -16, -16));
        assertEquals(ShipCells.pack(0, 0, 0), ShipCells.sectionOf(15, 15, 15));
        assertEquals(15 << 8 | 15 << 4 | 15, ShipCells.indexIn(-1, -1, -1));
        assertEquals(1 << 8 | 2 << 4 | 3, ShipCells.indexIn(19, 17, 18));
    }

    @Test
    void hashFollowsEditsInAnyOrder() {
        ShipHash a = new ShipHash();
        a.change(0, 0, 0, 0, 5);
        a.change(1, 0, 0, 0, 7);
        a.change(0, 0, 0, 5, 9);
        ShipHash b = new ShipHash();
        b.change(1, 0, 0, 0, 7);
        b.change(0, 0, 0, 0, 9);
        assertEquals(a.value(), b.value());
        b.change(1, 0, 0, 7, 0);
        assertNotEquals(a.value(), b.value());
        b.change(1, 0, 0, 0, 7);
        assertEquals(a.value(), b.value());
    }

    @Test
    void hashTellsSwappedBlocksApart() {
        ShipHash a = new ShipHash();
        a.change(0, 0, 0, 0, 5);
        a.change(1, 0, 0, 0, 7);
        ShipHash b = new ShipHash();
        b.change(0, 0, 0, 0, 7);
        b.change(1, 0, 0, 0, 5);
        assertNotEquals(a.value(), b.value());
        assertEquals(0, ShipHash.term(3, 4, 5, 0));
    }

    @Test
    void rotationsComeBackWithinFourMicroradians() {
        Random random = new Random(42);
        for (int i = 0; i < 10_000; i++) {
            double[] q = {random.nextGaussian(), random.nextGaussian(), random.nextGaussian(), random.nextGaussian()};
            double n = Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
            for (int k = 0; k < 4; k++) {
                q[k] /= n;
            }
            double[] back = PoseCodec.unpack(PoseCodec.pack(q[0], q[1], q[2], q[3]));
            double dot = Math.abs(q[0] * back[0] + q[1] * back[1] + q[2] * back[2] + q[3] * back[3]);
            double angle = 2 * Math.acos(Math.min(1, dot));
            assertTrue(angle < 4e-6, "angle " + angle + " for case " + i);
        }
    }

    @Test
    void identityAndAxisRotationsSurvive() {
        double[] identity = PoseCodec.unpack(PoseCodec.pack(0, 0, 0, 1));
        assertTrue(identity[0] == 0 && identity[1] == 0 && identity[2] == 0, "an upright ship is exactly upright");
        assertEquals(1, identity[3], 1e-9);
        double s = Math.sqrt(0.5);
        double[] half = PoseCodec.unpack(PoseCodec.pack(0, -s, 0, -s));
        // -q is the same rotation as q: the codec may return either.
        assertEquals(1, Math.abs(half[1] * -s + half[3] * -s), 1e-9);
        double[] zero = PoseCodec.unpack(PoseCodec.pack(0, 0, 0, 0));
        assertEquals(1, zero[3], 1e-9);
    }
}
