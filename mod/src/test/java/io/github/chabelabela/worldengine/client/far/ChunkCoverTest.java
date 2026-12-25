package io.github.chabelabela.worldengine.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class ChunkCoverTest {
    private static boolean flat(int renderDistance, double y, int chunkX) {
        return ChunkCover.within(renderDistance, new Vec3(8, y, 8), chunkX, 0, 63, 63);
    }

    @Test
    void nearTheGroundAllThatIsLoadedIsDrawn() {
        for (int distance : new int[] {2, 5, 12, 32}) {
            assertTrue(flat(distance, 65, 0));
            assertTrue(flat(distance, 65, distance));
        }
    }

    /** Minecraft leaves out sections more than the render distance above or below the camera's. */
    @Test
    void nothingIsDrawnThatMinecraftLeavesOut() {
        for (int distance : new int[] {2, 5, 12, 32}) {
            for (int y = -300; y < 895; y++) {
                for (int x = 0; x <= distance + 1; x++) {
                    if (ChunkCover.within(distance, new Vec3(8, y, 8), x, 0, 40, 90)) {
                        assertTrue(Math.abs((y >> 4) - (40 >> 4)) <= distance && Math.abs((y >> 4) - (90 >> 4)) <= distance);
                    }
                }
            }
        }
    }

    /** With height they go from the outside in, and are gone before the planet looks round. */
    @Test
    void chunksGiveWayWithHeight() {
        int last = 14;
        for (int y = 63; y < 1_000; y++) {
            int reach = 0;
            while (flat(12, y, reach)) {
                reach++;
            }
            assertTrue(reach <= last && reach >= last - 2, "at " + y + " from " + last + " to " + reach);
            last = reach;
        }
        assertEquals(0, last);
        // Even on the highest mountain, or with the largest render distance.
        assertFalse(ChunkCover.within(32, new Vec3(8, 63 + 900, 8), 0, 0, 750, 762));
        assertTrue(ChunkCover.within(32, new Vec3(8, 63 + 700, 8), 30, 0, 750, 762));
    }
}
