package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.ship.Shipyard;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * The plots of the ships this client has, as chunks of its level: far from any player, so the server never sends
 * them, but filled from the ships' copies. With them, whatever looks at a ship's blocks by their plot positions (their
 * shapes, sounds, friction, the other half of a double chest) finds them as it finds the world's
 * ({@code ClientChunkCacheMixin}), and whatever changes them, such as the client's player before the server has
 * confirmed it, does so as in the world.
 */
final class PlotChunks {
    private final Map<Long, LevelChunk> chunks = new ConcurrentHashMap<>();

    /** The chunk at (x, z), or null if no ship has or could next be given blocks there. Any thread. */
    LevelChunk get(int x, int z) {
        return chunks.get(ChunkPos.pack(x, z));
    }

    /** Makes the chunks of plot {@code plot} that the blocks from {@code from} to {@code to} are in. */
    void ensure(ClientLevel level, int plot, BlockPos from, BlockPos to) {
        for (int x = from.getX() >> 4; x <= to.getX() >> 4; x++) {
            for (int z = from.getZ() >> 4; z <= to.getZ() >> 4; z++) {
                if (Shipyard.plotAt(x << 4, z << 4) == plot && get(x, z) == null) {
                    chunks.put(ChunkPos.pack(x, z), new LevelChunk(level, new ChunkPos(x, z)));
                }
            }
        }
    }

    /** Sets a block of a ship that is being received: nobody is told of it. */
    void setBlock(ClientLevel level, BlockPos pos, BlockState state) {
        if (level.isOutsideBuildHeight(pos)) {
            return;
        }
        LevelChunk chunk = chunks.get(ChunkPos.pack(pos));
        if (chunk == null) {
            return;
        }
        // Straight into the section: the light engine and the renderer have no business here.
        chunk.getSection(level.getSectionIndex(pos.getY())).setBlockState(pos.getX() & 15, pos.getY() & 15,
                pos.getZ() & 15, state);
    }

    /** Forgets the chunks of plot {@code plot}. */
    void forget(int plot) {
        chunks.values().removeIf(chunk -> {
            if (Shipyard.plotAt(chunk.getPos().getMinBlockX(), chunk.getPos().getMinBlockZ()) != plot) {
                return false;
            }
            chunk.clearAllBlockEntities();
            return true;
        });
    }

    void clear() {
        chunks.values().forEach(LevelChunk::clearAllBlockEntities);
        chunks.clear();
    }
}
