package io.github.chabelabela.worldengine.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.redstone.Orientation;

/**
 * Pushes the ship it is part of away from its nozzle ({@code ShipParts}). It burns with the pilot's throttle or with the
 * redstone signal it gets, whichever is stronger.
 */
public final class ThrusterBlock extends Block {
    /** Where the nozzle points. */
    public static final EnumProperty<Direction> FACING = DirectionalBlock.FACING;
    /** The redstone signal it gets. */
    public static final IntegerProperty POWER = BlockStateProperties.POWER;

    public ThrusterBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.DOWN).setValue(POWER, 0));
    }

    /**
     * The nozzle points away from the block it is put on, but down when that is below: rockets are built from the
     * ground up. For one who sneaks, it is the other way round.
     */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction nozzle = context.getClickedFace() == Direction.UP ? Direction.DOWN : context.getClickedFace();
        if (context.isSecondaryUseActive()) {
            nozzle = nozzle.getOpposite();
        }
        return defaultBlockState().setValue(FACING, nozzle).setValue(POWER,
                context.getLevel().getBestNeighborSignal(context.getClickedPos()));
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, Orientation orientation,
            boolean movedByPiston) {
        if (!level.isClientSide()) {
            int signal = level.getBestNeighborSignal(pos);
            if (signal != state.getValue(POWER)) {
                level.setBlock(pos, state.setValue(POWER, signal), Block.UPDATE_CLIENTS);
            }
        }
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, POWER);
    }
}
