package io.github.chabelabela.worldengine.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class ChunkCoverTest {
    private static boolean flat(int renderDistance, double y, int chunkX) {
        return ChunkCover.out(renderDistance, new Vec3(8, y, 8), chunkX, 0, 63, 63) < 1;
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
                    if (ChunkCover.out(distance, new Vec3(8, y, 8), x, 0, 40, 90) < 1) {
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
        assertFalse(ChunkCover.out(32, new Vec3(8, 63 + 900, 8), 0, 0, 750, 762) < 1);
        assertTrue(ChunkCover.out(32, new Vec3(8, 63 + 700, 8), 30, 0, 750, 762) < 1);
    }

    /** On the way up a chunk gives way little by little, and never comes back. */
    @Test
    void chunksGiveWayLittleByLittle() {
        for (int x = 0; x < 12; x++) {
            int last = ChunkCover.WHOLLY;
            for (double y = 65; ChunkCover.out(12, new Vec3(8, y, 8), x, 0, 63, 63) < 1; y++) {
                int share = ChunkCover.share(ChunkCover.out(12, new Vec3(8, y, 8), x, 0, 63, 63), 100);
                assertTrue(share <= last && share >= last - 1, "at " + y + " from " + last + " to " + share);
                last = share;
            }
            assertEquals(1, last);
        }
    }

    @Test
    void aChunkThatHasJustBeenBuiltTakesOverLittleByLittle() {
        assertEquals(1, ChunkCover.share(0, 0));
        assertEquals(8, ChunkCover.share(0, 0.25));
        assertEquals(ChunkCover.WHOLLY, ChunkCover.share(0, 0.5));
        assertEquals(1, ChunkCover.share(0.999, 100));
    }
}
