package io.github.chabelabela.worldengine.ship.ride;

import io.github.chabelabela.worldengine.mixin.ServerChunkCacheAccessor;
import io.github.chabelabela.worldengine.ship.Shipyard;
import java.util.function.BooleanSupplier;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ChunkHolder;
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
 * its ticks and moves, and once a second at what structures a player is in, and has the whole server wait for that
 * chunk; but a ship comes home at 350 m/s, which is faster than land is generated. So for whoever is aboard one, land
 * that isn't there is empty. Their ship's plot is not: it holds the floor.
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
     * Where to get chunk ({@code x}, {@code z}) from: from {@code usual}, unless the server would now wait for land for
     * someone aboard a ship.
     */
    public static ChunkSource source(ChunkSource usual, int x, int z, ChunkStatus status) {
        return aboard && usual instanceof ServerChunkCache chunks && chunks.getLevel() instanceof ServerLevel level
                && level.getServer().isSameThread() && !isThere(chunks, x, z, status)
                ? new NotThere(level, x < SHIPYARD ? null : usual) : usual;
    }

    /** Whether chunk ({@code x}, {@code z}) is generated as far as {@code status}, so that nobody has to wait for that. */
    public static boolean isThere(ServerChunkCache chunks, int x, int z, ChunkStatus status) {
        if (chunks.getChunkNow(x, z) != null) {
            return true;
        }
        ChunkHolder holder = status == ChunkStatus.FULL ? null
                : ((ServerChunkCacheAccessor) chunks).worldengine$holder(ChunkPos.pack(x, z));
        return holder != null && holder.getChunkIfPresent(status) != null;
    }

    /** Has no land, and doesn't make anyone wait for it. A ship's plot it does get, from {@code plots}. */
    private static final class NotThere extends ChunkSource {
        private final ServerLevel level;
        private final ChunkSource plots;

        NotThere(ServerLevel level, ChunkSource plots) {
            this.level = level;
            this.plots = plots;
        }

        @Override
        public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load) {
            if (plots != null) {
                // While it waits, the server gets on with other chunks, and those need their neighbours as they are.
                aboard = false;
                try {
                    return plots.getChunk(x, z, status, load);
                } finally {
                    aboard = true;
                }
            }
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
