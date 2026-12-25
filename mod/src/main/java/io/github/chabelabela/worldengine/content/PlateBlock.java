package io.github.chabelabela.worldengine.content;

import java.util.EnumMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A plate that air or water flows past. Whoever uses it with an empty hand turns it over; one that is put on another
 * lies as that does, if it can.
 */
public abstract class PlateBlock extends Block implements SimpleWaterloggedBlock {
    /** The way across the plate: it is upright along the other two, or flat if this is up. */
    public static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.AXIS;
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;

    private final Map<Direction.Axis, VoxelShape> shapes = new EnumMap<>(Direction.Axis.class);

    /** A plate that is {@code thick} sixteenths of a block. */
    protected PlateBlock(Properties properties, double thick) {
        super(properties);
        double from = 8 - thick / 2;
        double to = 8 + thick / 2;
        shapes.put(Direction.Axis.X, Block.box(from, 0, 0, to, 16, 16));
        shapes.put(Direction.Axis.Y, Block.box(0, from, 0, 16, to, 16));
        shapes.put(Direction.Axis.Z, Block.box(0, 0, from, 16, 16, to));
        registerDefaultState(defaultBlockState().setValue(AXIS, Direction.Axis.X).setValue(WATERLOGGED, false));
    }

    /** The way across a plate that is put on something that is no plate; {@code along} is the way it sticks out. */
    protected abstract Direction.Axis across(BlockPlaceContext context, Direction.Axis along);

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction.Axis along = context.getClickedFace().getAxis();
        BlockState on = context.getLevel().getBlockState(context.getClickedPos()
                .relative(context.getClickedFace().getOpposite()));
        Direction.Axis across = on.getBlock() instanceof PlateBlock && on.getValue(AXIS) != along ? on.getValue(AXIS)
                : across(context, along);
        return defaultBlockState().setValue(AXIS, across)
                .setValue(WATERLOGGED, context.getLevel().getFluidState(context.getClickedPos()).is(Fluids.WATER));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
            BlockHitResult hit) {
        if (!player.getAbilities().mayBuild) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide()) {
            level.setBlock(pos, state.cycle(AXIS), Block.UPDATE_ALL);
            level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.5F, 1.4F);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
            Direction side, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        if (state.getValue(WATERLOGGED)) {
            ticks.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        return super.updateShape(state, level, ticks, pos, side, neighborPos, neighbor, random);
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.get(state.getValue(AXIS));
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        Direction.Axis axis = state.getValue(AXIS);
        boolean quarter = rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90;
        return !quarter || axis == Direction.Axis.Y ? state
                : state.setValue(AXIS, axis == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(AXIS, WATERLOGGED);
    }
}
