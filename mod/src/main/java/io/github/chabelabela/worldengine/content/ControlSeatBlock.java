package io.github.chabelabela.worldengine.content;

import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Whoever uses a ship's Control Seat sits down in it and flies the ship ({@link SeatEntity}). */
public final class ControlSeatBlock extends HorizontalDirectionalBlock {
    /** The height of the cushion's top, in blocks. */
    public static final double CUSHION = 0.5;

    private static final Map<Direction, VoxelShape> SHAPES = Shapes.rotateHorizontal(Shapes.or(
            Block.box(1, 0, 1, 15, 8, 15), Block.box(1, 8, 12, 15, 16, 15)));

    public ControlSeatBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    /** It faces the way the player does who puts it down. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection());
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
            BlockHitResult hit) {
        if (!(player instanceof ServerPlayer pilot)) {
            return InteractionResult.SUCCESS;
        }
        RideShip ship = Plots.at(level, pos);
        if (ship == null) {
            pilot.sendOverlayMessage(Component.translatable("block.worldengine.control_seat.no_ship"));
            return InteractionResult.FAIL;
        }
        if (SeatEntity.at(ship, level, pos) != null) {
            pilot.sendOverlayMessage(Component.translatable("block.worldengine.control_seat.taken"));
            return InteractionResult.FAIL;
        }
        return SeatEntity.sit(pilot, ship, pos) ? InteractionResult.SUCCESS_SERVER : InteractionResult.FAIL;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }
}
