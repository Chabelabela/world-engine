package io.github.chabelabela.worldengine.content;

import io.github.chabelabela.worldengine.ship.ShipHost;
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
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.redstone.Orientation;

/**
 * Holds two parts of a ship together until it is fired: then it lets go of one and pushes the two apart. The pilot fires
 * them stage by stage, and a redstone signal fires one, with those beside it, at any time. What it holds on to is at its
 * two ends; its sides are like those of any block. {@link ShipHost} does the work: off a ship nothing happens.
 */
public final class DecouplerBlock extends Block {
    /** One of the two ends it holds on with; the other is opposite. Once it is {@link #FIRED}, the one that let go. */
    public static final EnumProperty<Direction> FACING = DirectionalBlock.FACING;
    public static final BooleanProperty FIRED = BooleanProperty.create("fired");
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;

    public DecouplerBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.UP).setValue(FIRED, false)
                .setValue(POWERED, false));
    }

    /** Its ends are the face it is put on and the one across from that. Put on the side of another, it lies as that does. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction facing = context.getClickedFace();
        BlockState on = context.getLevel().getBlockState(context.getClickedPos().relative(facing.getOpposite()));
        if (on.is(this) && facing.getAxis() != on.getValue(FACING).getAxis()) {
            facing = on.getValue(FACING); // beside another: they are one layer
        }
        return defaultBlockState().setValue(FACING, facing)
                .setValue(POWERED, context.getLevel().hasNeighborSignal(context.getClickedPos()));
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, Orientation orientation,
            boolean movedByPiston) {
        if (!level.isClientSide()) {
            boolean powered = level.hasNeighborSignal(pos);
            if (powered != state.getValue(POWERED)) {
                level.setBlock(pos, state.setValue(POWERED, powered), Block.UPDATE_CLIENTS);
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
        builder.add(FACING, FIRED, POWERED);
    }
}
