package io.github.chabelabela.worldengine.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class ChunkCoverTest {
    private static boolean flat(int renderDistance, double y, int chunkX) {
        return ChunkCover.out(renderDistance, new Vec3(8, y, 8), chunkX, 0, 63, 63, false) < 1;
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
                    if (ChunkCover.out(distance, new Vec3(8, y, 8), x, 0, 40, 90, false) < 1) {
                        assertTrue(Math.abs((y >> 4) - (40 >> 4)) <= distance && Math.abs((y >> 4) - (90 >> 4)) <= distance);
                    }
                }
            }
        }
    }

    /** With height they go from the outside in, and are gone before the planet looks round. */
    @Test
    void chunksGiveWayWithHeight() {
        int last = 13;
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
        assertFalse(ChunkCover.out(32, new Vec3(8, 63 + 900, 8), 0, 0, 750, 762, false) < 1);
        assertTrue(ChunkCover.out(32, new Vec3(8, 63 + 700, 8), 30, 0, 750, 762, false) < 1);
    }

    /** On the way up a chunk gives way little by little, and never comes back. */
    @Test
    void chunksGiveWayLittleByLittle() {
        for (int x = 0; x < 12; x++) {
            int last = ChunkCover.share(out(65, x, false), out(65, x, true), 100);
            for (double y = 65; out(y, x, false) < 1; y++) {
                int share = ChunkCover.share(out(y, x, false), out(y, x, true), 100);
                assertTrue(share <= last && share >= last - 1, "at " + y + " from " + last + " to " + share);
                last = share;
            }
            assertEquals(1, last);
        }
    }

    private static double out(double y, int chunkX, boolean farthest) {
        return ChunkCover.out(12, new Vec3(8, y, 8), chunkX, 0, 63, 63, farthest);
    }

    /**
     * Where the far terrain hasn't taken over altogether, Minecraft has the chunk. Otherwise one would see where its
     * chunks end.
     */
    @Test
    void noChunkEndsWhereItCanBeSeen() {
        for (int distance : new int[] {2, 5, 8, 12}) {
            for (int inX = 0; inX < 16; inX += 3) {
                for (int inZ = 0; inZ < 16; inZ += 3) {
                    Vec3 camera = new Vec3(inX + 0.5, 65, inZ + 0.5);
                    for (int z = -distance - 2; z <= distance + 2; z++) {
                        for (int x = -distance - 2; x <= distance + 2; x++) {
                            assertTrue(ChunkCover.out(distance, camera, x, z, 63, 63, false) >= 1
                                    || ChunkTrackingView.isInViewDistance(0, 0, distance, x, z), x + " " + z);
                        }
                    }
                }
            }
        }
    }

    /** One that may be seen everywhere counts as all there is only if no place in it is far enough out to give way. */
    @Test
    void aChunkIsWholeOnlyIfAllOfItIs() {
        assertEquals(ChunkCover.WHOLLY, ChunkCover.share(0.7, 0.8, 100));
        assertEquals(ChunkCover.WHOLE, ChunkCover.share(0.7, 0.81, 100));
        assertTrue(out(65, 10, true) > 0.8 && out(65, 10, false) < 0.8);
        assertEquals(ChunkCover.WHOLE, ChunkCover.share(out(65, 10, false), out(65, 10, true), 100));
    }

    @Test
    void aChunkThatHasJustBeenBuiltTakesOverLittleByLittle() {
        assertEquals(1, ChunkCover.share(0, 0, 0));
        assertEquals(7, ChunkCover.share(0, 0, 0.25));
        assertEquals(ChunkCover.WHOLLY, ChunkCover.share(0, 0, 0.5));
        assertEquals(1, ChunkCover.share(0.999, 1.1, 100));
    }
}
