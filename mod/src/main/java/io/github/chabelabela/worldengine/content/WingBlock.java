package io.github.chabelabela.worldengine.content;

import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;

/** A thin plate that the air flowing past it lifts, or keeps from sliding sideways ({@code ShipParts}). */
public final class WingBlock extends PlateBlock {
    public WingBlock(Properties properties) {
        super(properties, 2);
    }

    /** It is put down flat; upright on a floor, and by one who sneaks. */
    @Override
    protected Direction.Axis across(BlockPlaceContext context, Direction.Axis along) {
        if (along.isHorizontal() && !context.isSecondaryUseActive()) {
            return Direction.Axis.Y;
        }
        Direction.Axis out = along.isHorizontal() ? along : context.getHorizontalDirection().getAxis();
        return out == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X;
    }
}
