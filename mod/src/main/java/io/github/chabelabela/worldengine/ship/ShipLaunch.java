package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.ship.ride.HoldWater;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.FluidState;

/**
 * What a structure that becomes a ship does to the water it stood in (M2f). Water it holds goes along with it, and the
 * sea closes where it was. Look before its blocks are moved, then {@link #close()}.
 */
final class ShipLaunch {
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private final ServerLevel level;
    private final BoundingBox box;
    /** The box's water that is joined to water around the box, and the rest. */
    private final LongSet sea = new LongOpenHashSet();
    private final LongSet held = new LongOpenHashSet();
    private final double[] water;

    /** Looks at the water in {@code box}, which a structure fills; the ship's (0, 0, 0) is at {@code origin}. */
    ShipLaunch(ServerLevel level, BoundingBox box, BlockPos origin) {
        this.level = level;
        this.box = box;
        eachWater(held);
        LongArrayFIFOQueue next = new LongArrayFIFOQueue();
        for (LongIterator i = held.iterator(); i.hasNext();) {
            long at = i.nextLong();
            BlockPos pos = BlockPos.of(at);
            for (Direction way : Direction.values()) {
                BlockPos beside = pos.relative(way);
                if (!box.isInside(beside) && HoldWater.isWater(level.getFluidState(beside))) {
                    next.enqueue(at);
                    break;
                }
            }
        }
        while (!next.isEmpty()) {
            long at = next.dequeueLong();
            if (held.remove(at)) {
                sea.add(at);
                for (Direction way : Direction.values()) {
                    long beside = BlockPos.offset(at, way);
                    if (held.contains(beside)) {
                        next.enqueue(beside);
                    }
                }
            }
        }
        water = new double[4 * (sea.size() + held.size())];
        int o = 0;
        for (LongSet cells : new LongSet[] {sea, held}) {
            for (LongIterator i = cells.iterator(); i.hasNext();) {
                BlockPos pos = BlockPos.of(i.nextLong());
                water[o++] = pos.getX() - origin.getX() + 0.5;
                water[o++] = pos.getY() - origin.getY() + 0.5;
                water[o++] = pos.getZ() - origin.getZ() + 0.5;
                water[o++] = level.getFluidState(pos).getHeight(level, pos);
            }
        }
    }

    private void eachWater(LongSet found) {
        for (int sx = SectionPos.blockToSectionCoord(box.minX()); sx <= SectionPos.blockToSectionCoord(box.maxX()); sx++) {
            for (int sz = SectionPos.blockToSectionCoord(box.minZ()); sz <= SectionPos.blockToSectionCoord(box.maxZ());
                    sz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(sx, sz);
                if (chunk == null) {
                    continue; // no block of the structure is there
                }
                for (int sy = SectionPos.blockToSectionCoord(box.minY());
                        sy <= SectionPos.blockToSectionCoord(box.maxY()); sy++) {
                    int i = level.getSectionIndexFromSectionY(sy);
                    if (i < 0 || i >= chunk.getSectionsCount() || !chunk.getSection(i).hasFluid()) {
                        continue;
                    }
                    BlockPos low = SectionPos.of(sx, sy, sz).origin();
                    for (BlockPos pos : BlockPos.betweenClosed(Math.max(low.getX(), box.minX()),
                            Math.max(low.getY(), box.minY()), Math.max(low.getZ(), box.minZ()),
                            Math.min(low.getX() + 15, box.maxX()), Math.min(low.getY() + 15, box.maxY()),
                            Math.min(low.getZ() + 15, box.maxZ()))) {
                        if (HoldWater.isWater(chunk.getFluidState(pos))) {
                            found.add(pos.asLong());
                        }
                    }
                }
            }
        }
    }

    /** All water in the box, four numbers each: a place in the ship, then m³. What isn't in its hull is no matter. */
    double[] water() {
        return water;
    }

    /**
     * The structure's blocks are gone: takes the water it held away, and lets the sea in where it stood, as far as it
     * comes by running sideways and down.
     */
    void close() {
        for (LongIterator i = held.iterator(); i.hasNext();) {
            BlockPos pos = BlockPos.of(i.nextLong());
            if (level.getBlockState(pos).getBlock() instanceof LiquidBlock) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
            }
        }
        LongArrayFIFOQueue next = new LongArrayFIFOQueue();
        for (LongIterator i = sea.iterator(); i.hasNext();) {
            next.enqueue(i.nextLong());
        }
        // Water beside the box and above it, too.
        for (int x = box.minX() - 1; x <= box.maxX() + 1; x++) {
            for (int z = box.minZ() - 1; z <= box.maxZ() + 1; z++) {
                boolean side = x < box.minX() || x > box.maxX() || z < box.minZ() || z > box.maxZ();
                for (int y = side ? box.minY() : box.maxY() + 1; y <= box.maxY() + 1; y++) {
                    next.enqueue(BlockPos.asLong(x, y, z));
                }
            }
        }
        BlockState still = Blocks.WATER.defaultBlockState();
        while (!next.isEmpty()) {
            BlockPos pos = BlockPos.of(next.dequeueLong());
            FluidState fluid = level.getFluidState(pos);
            if (!HoldWater.isWater(fluid) || !fluid.isSource()) {
                continue;
            }
            for (Direction way : Direction.values()) {
                BlockPos beside = pos.relative(way);
                if (way != Direction.UP && box.isInside(beside) && level.getBlockState(beside).isAir()) {
                    level.setBlock(beside, still, FLAGS);
                    next.enqueue(beside.asLong());
                }
            }
        }
    }
}
