package io.github.chabelabela.worldengine.content;

import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;

/**
 * A plate that steers the ship it is part of by the water or air that flows past it ({@code ShipParts}): upright it
 * turns the ship left and right, lying flat it makes it dive and climb.
 */
public final class RudderBlock extends PlateBlock {
    public RudderBlock(Properties properties) {
        super(properties, 3);
        registerDefaultState(defaultBlockState().setValue(PartShown.SHOWN, PartShown.WHOLE));
    }

    /** It is put down upright, sticking out of the wall it is put on, or along the player's look on a floor. */
    @Override
    protected Direction.Axis across(BlockPlaceContext context, Direction.Axis along) {
        Direction.Axis out = along.isHorizontal() ? along : context.getHorizontalDirection().getAxis();
        return out == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(PartShown.SHOWN);
    }
}
