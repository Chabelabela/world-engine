package io.github.chabelabela.worldengine.ship.ride;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A ray that hit a ship's block: its location is in the world, where the ray went, while its block is the ship's, in its
 * plot, and its direction is the side of that block.
 */
public final class ShipHit extends BlockHitResult {
    private final Vec3 plotLocation;

    ShipHit(Vec3 location, Direction direction, BlockPos pos, boolean inside, Vec3 plotLocation) {
        super(location, direction, pos, inside);
        this.plotLocation = plotLocation;
    }

    /** The same hit with its location in the plot too, as vanilla has it for a block it is about to use. */
    public BlockHitResult inPlot() {
        return new BlockHitResult(plotLocation, getDirection(), getBlockPos(), isInside());
    }

    /** {@code hit} as vanilla is to use the block it hit. */
    public static BlockHitResult toUse(BlockHitResult hit) {
        return hit instanceof ShipHit ship ? ship.inPlot() : hit;
    }
}
