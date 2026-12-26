package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.nativebridge.ShipBlocks;
import io.github.chabelabela.worldengine.nativebridge.TerrainSection;
import io.github.chabelabela.worldengine.ship.ride.HoldWater;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Blocks' collision shapes, as the physics core takes them: a full cube, boxes, or nothing; and the world's water. */
public final class BlockShapes {
    private BlockShapes() {
    }

    /**
     * The boxes of a block that collides but isn't a full cube, in its own frame, clamped to the -1..2 the core
     * accepts; empty if it doesn't collide; null if it is a full cube. Shapes of more boxes than a block may have
     * become their bounding box.
     */
    static List<AABB> boxes(BlockGetter level, BlockPos pos, BlockState state) {
        if (state.isCollisionShapeFullBlock(level, pos)) {
            return null; // most blocks, and vanilla has looked before
        }
        VoxelShape shape = state.getCollisionShape(level, pos);
        if (shape.isEmpty()) {
            return List.of();
        }
        if (Block.isShapeFullBlock(shape)) {
            return null;
        }
        List<AABB> raw = shape.toAabbs();
        if (raw.size() > ShipBlocks.MAX_BOXES_PER_BLOCK) {
            raw = List.of(shape.bounds());
        }
        List<AABB> boxes = new ArrayList<>(raw.size());
        for (AABB b : raw) {
            AABB c = new AABB(clamp(b.minX), clamp(b.minY), clamp(b.minZ), clamp(b.maxX), clamp(b.maxY), clamp(b.maxZ));
            if (c.minX < c.maxX && c.minY < c.maxY && c.minZ < c.maxZ) {
                boxes.add(c);
            }
        }
        return boxes;
    }

    /** What {@code state} at {@code pos} weighs as a block of a ship, in kg: see {@link #addToShip}. */
    static double mass(BlockGetter level, BlockPos pos, BlockState state) {
        List<AABB> boxes = boxes(level, pos, state);
        return BlockMatter.mass(state, boxes == null ? 1 : volume(boxes));
    }

    private static double volume(List<AABB> boxes) {
        double volume = 0;
        for (AABB b : boxes) {
            volume += b.getXsize() * b.getYsize() * b.getZsize();
        }
        return volume;
    }

    /** True if {@code state} at {@code pos} has something to collide with. */
    public static boolean collides(BlockGetter level, BlockPos pos, BlockState state) {
        List<AABB> boxes = boxes(level, pos, state);
        return boxes == null || !boxes.isEmpty();
    }

    /** True if a ship's body is the same with {@code a} at {@code pos} as with {@code b}: shape and mass. */
    static boolean sameBody(BlockGetter level, BlockPos pos, BlockState a, BlockState b) {
        if (a.isAir() || b.isAir()) {
            return a.isAir() && b.isAir();
        }
        if (!BlockMatter.same(a, b)) {
            return false;
        }
        VoxelShape one = a.getCollisionShape(level, pos);
        VoxelShape other = b.getCollisionShape(level, pos);
        return one == other || one.toAabbs().equals(other.toAabbs());
    }

    private static double clamp(double v) {
        return Math.max(-1, Math.min(2, v));
    }

    /**
     * Adds the block {@code state} at {@code pos} to {@code blocks} as ship block ({@code x}, {@code y}, {@code z}),
     * with what it is made of. Returns true if it collides.
     */
    public static boolean addToShip(ShipBlocks blocks, int x, int y, int z, BlockGetter level, BlockPos pos,
            BlockState state) {
        List<AABB> boxes = boxes(level, pos, state);
        if (boxes == null) {
            blocks.full(x, y, z, BlockMatter.of(state, 1));
            return true;
        }
        if (boxes.isEmpty()) {
            blocks.empty(x, y, z, BlockMatter.of(state, 0));
            return false;
        }
        double[] minMax = new double[6 * boxes.size()];
        for (int i = 0; i < boxes.size(); i++) {
            AABB b = boxes.get(i);
            System.arraycopy(new double[] {b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ}, 0, minMax, 6 * i, 6);
        }
        blocks.boxes(x, y, z, BlockMatter.of(state, volume(boxes)), minMax);
        return true;
    }

    /** How full of water a block with {@code fluid} is, in ninths. Water that falls holds nothing up. */
    private static int water(FluidState fluid) {
        return !HoldWater.isWater(fluid) || fluid.getValueOrElse(FlowingFluid.FALLING, false) ? 0 : fluid.getAmount();
    }

    /** The terrain section whose blocks are {@code section}'s, the block at its (0, 0, 0) being at {@code origin}. */
    public static TerrainSection section(LevelChunkSection section, BlockGetter level, BlockPos origin) {
        TerrainSection terrain = new TerrainSection();
        if (section.hasOnlyAir()) {
            return terrain;
        }
        boolean wet = section.hasFluid();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    BlockState state = section.getBlockState(x, y, z);
                    if (state.isAir()) {
                        continue;
                    }
                    if (wet) {
                        terrain.water(x, y, z, water(state.getFluidState()));
                    }
                    pos.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z);
                    List<AABB> boxes = boxes(level, pos, state);
                    if (boxes == null) {
                        terrain.full(x, y, z);
                    } else {
                        for (AABB b : boxes) {
                            terrain.box(x + b.minX, y + b.minY, z + b.minZ, x + b.maxX, y + b.maxY, z + b.maxZ);
                        }
                    }
                }
            }
        }
        return terrain;
    }
}
