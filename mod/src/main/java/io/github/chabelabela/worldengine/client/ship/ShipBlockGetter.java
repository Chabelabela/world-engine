package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;

/**
 * A ship's blocks in its own frame, as the block mesher reads them: from a snapshot of the client's copy, lit by
 * {@link ShipLight}, and tinted as the world is where the ship is. Air outside the ship. Safe off the render thread.
 */
final class ShipBlockGetter implements BlockAndTintGetter {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private final Long2ObjectMap<BlockState[]> sections;
    private final ShipLight light;
    private final ClientLevel level;
    private final BlockPos tintAt;
    private final CardinalLighting cardinalLighting;
    private final int minY;
    private final int height;

    /**
     * {@code sections} by {@link ShipCells} key; {@code tintAt}, the world block whose grass, foliage and water colours
     * the ship takes; {@code minY} and {@code height} bound the ship's frame.
     */
    ShipBlockGetter(Long2ObjectMap<BlockState[]> sections, ShipLight light, ClientLevel level, BlockPos tintAt,
            int minY, int height) {
        this.sections = sections;
        this.light = light;
        this.level = level;
        this.tintAt = tintAt;
        this.cardinalLighting = level.cardinalLighting();
        this.minY = minY;
        this.height = height;
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        BlockState[] section = sections.get(ShipCells.sectionOf(pos.getX(), pos.getY(), pos.getZ()));
        return section == null ? AIR : section[ShipCells.indexIn(pos.getX(), pos.getY(), pos.getZ())];
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        return getBlockState(pos).getFluidState();
    }

    @Override
    public BlockEntity getBlockEntity(BlockPos pos) {
        return null;
    }

    @Override
    public int getBrightness(LightLayer layer, BlockPos pos) {
        return layer == LightLayer.SKY ? light.sky(pos.getX(), pos.getY(), pos.getZ())
                : light.block(pos.getX(), pos.getY(), pos.getZ());
    }

    @Override
    public int getRawBrightness(BlockPos pos, int darkening) {
        return Math.max(light.block(pos.getX(), pos.getY(), pos.getZ()),
                light.sky(pos.getX(), pos.getY(), pos.getZ()) - darkening);
    }

    @Override
    public LevelLightEngine getLightEngine() {
        return LevelLightEngine.EMPTY;
    }

    @Override
    public CardinalLighting cardinalLighting() {
        return cardinalLighting;
    }

    @Override
    public int getBlockTint(BlockPos pos, ColorResolver resolver) {
        return level.getBlockTint(tintAt, resolver);
    }

    @Override
    public int getMinY() {
        return minY;
    }

    @Override
    public int getHeight() {
        return height;
    }
}
