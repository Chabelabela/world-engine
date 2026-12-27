package io.github.chabelabela.worldengine.ship.ride;

import io.github.chabelabela.worldengine.ship.Shipyard;
import java.util.function.BooleanSupplier;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.lighting.LevelLightEngine;

/**
 * Lets those aboard a fast ship be where there is no land yet (M5h). Vanilla looks at what is around an entity in each of
 * its ticks and moves, and has the whole server wait for that chunk; but a ship comes home at 350 m/s, which is faster
 * than land is generated. So for whoever is aboard one, land that isn't there is empty. Their ship's plot is not: it
 * holds the floor.
 */
public final class AheadOfLand {
    private static final int SHIPYARD = SectionPos.blockToSectionCoord(Shipyard.ORIGIN_X);

    /** Whether the server's thread is busy with someone aboard a ship. Only that thread sets it. */
    private static boolean aboard;
    /** The last chunk that wasn't there, for as long as {@link #aboard}. */
    private static EmptyLevelChunk none;

    private AheadOfLand() {
    }

    /** Does {@code what} to {@code entity}, on the server's thread, without waiting for land if it is aboard a ship. */
    public static void during(Entity entity, Runnable what) {
        boolean before = aboard;
        aboard = Riding.ship(entity) != 0;
        try {
            what.run();
        } finally {
            aboard = before;
            if (!before) {
                none = null;
            }
        }
    }

    /** Whether {@link #source} is worth asking. */
    public static boolean isAboard() {
        return aboard;
    }

    /**
     * Where to get chunk ({@code x}, {@code z}) from: from {@code usual}, unless the server would now wait for it for someone
     * aboard a ship.
     */
    public static ChunkSource source(ChunkSource usual, int x, int z, ChunkStatus status, boolean load) {
        return aboard && usual instanceof ServerChunkCache chunks && chunks.getLevel() instanceof ServerLevel level
                && level.getServer().isSameThread() && x < SHIPYARD && (status == ChunkStatus.FULL || !load)
                && chunks.getChunkNow(x, z) == null ? new Nowhere(level) : usual;
    }

    /** Has no chunks, and doesn't make anyone wait for that. */
    private static final class Nowhere extends ChunkSource {
        private final ServerLevel level;

        Nowhere(ServerLevel level) {
            this.level = level;
        }

        @Override
        public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load) {
            if (!load) {
                return null;
            }
            if (none == null || none.getLevel() != level || none.getPos().x() != x || none.getPos().z() != z) {
                none = new EmptyLevelChunk(level, new ChunkPos(x, z),
                        level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS));
            }
            return none;
        }

        @Override
        public BlockGetter getLevel() {
            return level;
        }

        @Override
        public LevelLightEngine getLightEngine() {
            return level.getLightEngine();
        }

        @Override
        public void tick(BooleanSupplier haveTime, boolean tickChunks) {
        }

        @Override
        public String gatherStats() {
            return "nowhere";
        }

        @Override
        public int getLoadedChunksCount() {
            return 0;
        }
    }
}
