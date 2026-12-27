package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.content.DecouplerBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import java.util.Arrays;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Which of a ship's blocks hold on to each other: any two that share a face, unless a {@link DecouplerBlock} has let go
 * there. A ladder only holds on to the wall it hangs on, so one can lead past a decoupler. Blocks are given by their
 * place in the ship, {@link ShipCells}-packed.
 */
public final class ShipJoints {
    private static final Direction[] WAYS = Direction.values();

    /** Whether a block and its neighbour on the side {@code way} belong together. */
    @FunctionalInterface
    public interface Joint {
        boolean holds(BlockState block, Direction way, BlockState neighbour);
    }

    /** Joints that tore, given by either of their two blocks. */
    public static final class Torn {
        private final Long2ByteOpenHashMap sides = new Long2ByteOpenHashMap();

        /** The block at {@code cell} doesn't hold on to its neighbour on the side {@code way} any more. */
        public void add(long cell, Direction way) {
            sides.put(cell, (byte) (sides.get(cell) | 1 << way.ordinal()));
        }

        void addAll(Torn others) {
            others.sides.forEach((cell, some) -> sides.put((long) cell, (byte) (sides.get((long) cell) | some)));
        }

        public boolean isEmpty() {
            return sides.isEmpty();
        }

        boolean has(long cell, Direction way, long next) {
            return (sides.get(cell) >> way.ordinal() & 1) == 1
                    || (sides.get(next) >> way.getOpposite().ordinal() & 1) == 1;
        }
    }

    private ShipJoints() {
    }

    /** Whether {@code block} and its {@code neighbour} on the side {@code way} hold on to each other. */
    public static boolean joined(BlockState block, Direction way, BlockState neighbour) {
        Direction back = way.getOpposite();
        return !letsGo(block, way) && !letsGo(neighbour, back) && reaches(block, way) && reaches(neighbour, back);
    }

    /** Whether they do so for good, and not by an end of a decoupler that is still to be fired. */
    public static boolean firm(BlockState block, Direction way, BlockState neighbour) {
        return joined(block, way, neighbour) && !holdsOn(block, way) && !holdsOn(neighbour, way);
    }

    private static boolean reaches(BlockState state, Direction way) {
        return !(state.getBlock() instanceof LadderBlock) || state.getValue(LadderBlock.FACING) == way.getOpposite();
    }

    private static boolean letsGo(BlockState state, Direction way) {
        return state.is(WorldEngineBlocks.decoupler()) && state.getValue(DecouplerBlock.FIRED)
                && state.getValue(DecouplerBlock.FACING) == way;
    }

    private static boolean holdsOn(BlockState state, Direction way) {
        return isSet(state) && state.getValue(DecouplerBlock.FACING).getAxis() == way.getAxis();
    }

    /** Whether {@code state} is a decoupler that is still to be fired. */
    public static boolean isSet(BlockState state) {
        return state.is(WorldEngineBlocks.decoupler()) && !state.getValue(DecouplerBlock.FIRED);
    }

    /** The place next to {@code cell} on the side {@code way}. */
    public static long next(long cell, Direction way) {
        return ShipCells.pack(ShipCells.x(cell) + way.getStepX(), ShipCells.y(cell) + way.getStepY(),
                ShipCells.z(cell) + way.getStepZ());
    }

    /**
     * Numbers the parts that {@code blocks} fall into if only a {@code joint} keeps them together, from 0 on, always in
     * the same way: which part each block is in, -1 where there is none.
     */
    public static Long2IntOpenHashMap parts(Long2ObjectMap<BlockState> blocks, Joint joint) {
        return parts(blocks, joint, new Torn());
    }

    /** As {@link #parts(Long2ObjectMap, Joint)}, where some joints are {@code torn}. */
    public static Long2IntOpenHashMap parts(Long2ObjectMap<BlockState> blocks, Joint joint, Torn torn) {
        long[] cells = blocks.keySet().toLongArray();
        Arrays.sort(cells);
        Long2IntOpenHashMap parts = new Long2IntOpenHashMap(cells.length);
        parts.defaultReturnValue(-1);
        LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
        int count = 0;
        for (long start : cells) {
            if (parts.get(start) >= 0) {
                continue;
            }
            parts.put(start, count);
            queue.enqueue(start);
            while (!queue.isEmpty()) {
                long cell = queue.dequeueLong();
                BlockState state = blocks.get(cell);
                for (Direction way : WAYS) {
                    long next = next(cell, way);
                    BlockState neighbour = blocks.get(next);
                    if (neighbour != null && joint.holds(state, way, neighbour) && !torn.has(cell, way, next)
                            && parts.putIfAbsent(next, count) < 0) {
                        queue.enqueue(next);
                    }
                }
            }
            count++;
        }
        return parts;
    }
}
