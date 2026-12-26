package io.github.chabelabela.worldengine.air;

import io.github.chabelabela.worldengine.content.LifeSupportBlock;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * The space a Life Support blows its air into (M5g): every block it gets to through sides that nothing covers all of. A
 * wall, a window and a closed door hold air; a fence, a pane and a slab standing on its edge don't.
 *
 * <p>{@code blocks} are the packed places of the blocks it fills. If it gets out, or is more than it can fill, the room
 * is {@link #open()}: then it holds nothing, and {@code way} leads out, from the machine on.
 */
public record Room(LongSet blocks, List<BlockPos> way) {
    /** So many blocks each Life Support in a room can fill, and all in it together. */
    public static final int EACH = 4_096;
    public static final int MOST = 8 * EACH;
    /** There is nothing to fill. */
    public static final Room NONE = new Room(LongSet.of(), List.of());

    private static final Direction[] WAYS = Direction.values();

    /** True if it holds no air. */
    public boolean open() {
        return !way.isEmpty();
    }

    /** Whether there is air in the block at {@code pos}. */
    public boolean has(BlockPos pos) {
        return !open() && blocks.contains(pos.asLong());
    }

    /** The room that the Life Support at {@code machine}, which blows {@code towards} there, is in. */
    public static Room of(ServerLevel level, BlockPos machine, Direction towards) {
        return new Search(level).run(machine, towards);
    }

    /** One look around. */
    private static final class Search {
        private final ServerLevel level;
        /** The blocks found, in the order they were, and for each the one it was found from. */
        private final LongArrayList found = new LongArrayList();
        private final Long2IntOpenHashMap from = new Long2IntOpenHashMap();
        private int limit = EACH;
        private LevelChunk chunk;

        Search(ServerLevel level) {
            this.level = level;
        }

        Room run(BlockPos machine, Direction towards) {
            BlockPos first = machine.relative(towards);
            BlockState start = state(first);
            if (start == null || start.isFaceSturdy(level, first, towards.getOpposite())) {
                return NONE;
            }
            add(first, -1);
            BlockPos.MutableBlockPos next = new BlockPos.MutableBlockPos();
            for (int n = 0; n < found.size(); n++) {
                BlockPos at = BlockPos.of(found.getLong(n));
                BlockState here = state(at);
                for (Direction way : WAYS) {
                    next.setWithOffset(at, way);
                    if (from.containsKey(next.asLong()) || !here.isAir() && here.isFaceSturdy(level, at, way)) {
                        continue;
                    }
                    BlockState there = state(next);
                    if (there == null) {
                        return out(n); // where the level ends, or nobody is near
                    }
                    if (!there.isAir() && there.isFaceSturdy(level, next, way.getOpposite())) {
                        if (there.getBlock() instanceof LifeSupportBlock && !next.equals(machine)
                                && there.getValue(LifeSupportBlock.FACING) == way.getOpposite()) {
                            limit = Math.min(limit + EACH, MOST);
                        }
                        continue;
                    }
                    add(next, n);
                }
                if (found.size() > limit) {
                    return out(found.size() - 1);
                }
            }
            return new Room(new LongOpenHashSet(found), List.of());
        }

        private void add(BlockPos pos, int by) {
            from.put(pos.asLong(), by);
            found.add(pos.asLong());
        }

        /** The way from the machine to block {@code n} of those found. */
        private Room out(int n) {
            List<BlockPos> way = new ArrayList<>();
            for (int at = n; at >= 0; at = from.get(found.getLong(at))) {
                way.add(BlockPos.of(found.getLong(at)));
            }
            return new Room(LongSet.of(), List.copyOf(way.reversed()));
        }

        /** The block at {@code pos}; null outside the level and where it isn't loaded. */
        private BlockState state(BlockPos pos) {
            if (level.isOutsideBuildHeight(pos)) {
                return null;
            }
            int x = SectionPos.blockToSectionCoord(pos.getX());
            int z = SectionPos.blockToSectionCoord(pos.getZ());
            if (chunk == null || chunk.getPos().x() != x || chunk.getPos().z() != z) {
                chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) {
                    return null;
                }
            }
            return chunk.getBlockState(pos);
        }
    }
}
