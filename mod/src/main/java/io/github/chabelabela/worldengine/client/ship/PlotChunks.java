package io.github.chabelabela.worldengine.client.ship;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * The plots of the ships this client has, as chunks of its level: far from any player, so the server never sends
 * them, but filled from the ships' copies. With them, whatever looks at a ship's blocks by their plot positions (their
 * shapes, sounds, friction, the other half of a double chest) finds them as it finds the world's
 * ({@code ClientChunkCacheMixin}).
 */
final class PlotChunks {
    private final Map<Long, LevelChunk> chunks = new ConcurrentHashMap<>();

    /** The chunk at (x, z), or null if no ship has blocks there. Any thread. */
    LevelChunk get(int x, int z) {
        return chunks.get(ChunkPos.pack(x, z));
    }

    void setBlock(ClientLevel level, BlockPos pos, BlockState state) {
        if (level.isOutsideBuildHeight(pos)) {
            return;
        }
        long key = ChunkPos.pack(pos);
        LevelChunk chunk = chunks.get(key);
        if (chunk == null) {
            if (state.isAir()) {
                return;
            }
            chunk = new LevelChunk(level, new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4));
            chunks.put(key, chunk);
        }
        // Straight into the section: the light engine and the renderer have no business here.
        chunk.getSection(level.getSectionIndex(pos.getY())).setBlockState(pos.getX() & 15, pos.getY() & 15,
                pos.getZ() & 15, state);
    }

    /** Puts {@code blockEntity} at its position or, if null, takes away the one at {@code pos}. */
    void setBlockEntity(BlockPos pos, BlockEntity blockEntity) {
        LevelChunk chunk = chunks.get(ChunkPos.pack(pos));
        if (chunk == null) {
            return;
        }
        if (blockEntity == null) {
            chunk.removeBlockEntity(pos);
        } else {
            chunk.setBlockEntity(blockEntity);
        }
    }

    /** Forgets the chunks of the plot whose chunks reach from ({@code x0}, {@code z0}) to ({@code x1}, {@code z1}). */
    void forget(int x0, int z0, int x1, int z1) {
        chunks.values().removeIf(chunk -> {
            ChunkPos pos = chunk.getPos();
            if (pos.x() < x0 || pos.x() > x1 || pos.z() < z0 || pos.z() > z1) {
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
