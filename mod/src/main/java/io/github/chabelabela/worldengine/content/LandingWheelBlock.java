package io.github.chabelabela.worldengine.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A sprung wheel under a ship, which rolls on it ({@code ShipParts}). It is braked unless a pilot gives throttle. */
public final class LandingWheelBlock extends Block {
    /** The way it rolls. */
    public static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.HORIZONTAL_AXIS;

    private static final VoxelShape STRUT = Block.box(4, 9, 4, 12, 16, 12);
    private static final VoxelShape ALONG_X = Shapes.or(STRUT, Block.box(1, 0, 5, 15, 14, 11));
    private static final VoxelShape ALONG_Z = Shapes.or(STRUT, Block.box(5, 0, 1, 11, 14, 15));

    public LandingWheelBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(AXIS, Direction.Axis.Z)
                .setValue(PartShown.SHOWN, PartShown.WHOLE));
    }

    /** It rolls the way the player looks. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(AXIS, context.getHorizontalDirection().getAxis());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(AXIS) == Direction.Axis.X ? ALONG_X : ALONG_Z;
    }

    /** Only the strut: the wheel gives way. */
    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return STRUT;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        boolean quarter = rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90;
        return !quarter ? state : state.setValue(AXIS, state.getValue(AXIS) == Direction.Axis.X ? Direction.Axis.Z
                : Direction.Axis.X);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(AXIS, PartShown.SHOWN);
    }
}
