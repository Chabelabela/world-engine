package io.github.chabelabela.worldengine.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FarTileTest {
    @Test
    void heightsAreInStepsOfHalfACell() {
        for (int level = 0; level <= 8; level++) {
            int step = level == 0 ? 1 : (1 << level) / 2;
            for (int height = -400; height <= 700; height++) {
                int rounded = FarTile.rounded(height, level);
                assertEquals(0, Math.floorMod(rounded, step));
                assertTrue(2 * Math.abs(rounded - height) <= step, height + " at " + level + ": " + rounded);
                // Land stays land.
                assertTrue(height < 0 || rounded >= 0);
            }
        }
    }
}
