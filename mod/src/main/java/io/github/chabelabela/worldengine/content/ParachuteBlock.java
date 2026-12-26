package io.github.chabelabela.worldengine.content;

import io.github.chabelabela.worldengine.ship.Shipyard;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;

/**
 * A parachute (M5d). Its pilot's stage key, once no stage is left, or a redstone signal gets it ready; it opens as soon as
 * there is air and the ship slow enough for it. A click with an empty hand packs it again.
 */
public final class ParachuteBlock extends Block {
    /** What it does. */
    public enum Canopy implements StringRepresentable {
        PACKED, READY, OPEN;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public static final EnumProperty<Canopy> CANOPY = EnumProperty.create("canopy", Canopy.class);
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;

    public ParachuteBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(CANOPY, Canopy.PACKED).setValue(POWERED, false));
    }

    /** One that is put next to a signal stays packed until there is another. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(POWERED, context.getLevel().hasNeighborSignal(context.getClickedPos()));
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, Orientation orientation,
            boolean movedByPiston) {
        boolean powered = level.hasNeighborSignal(pos);
        if (level.isClientSide() || powered == state.getValue(POWERED)) {
            return;
        }
        BlockState now = state.setValue(POWERED, powered);
        if (powered && state.getValue(CANOPY) == Canopy.PACKED && onShip(pos)) {
            set(level, pos, now, Canopy.READY);
        } else {
            level.setBlock(pos, now, Block.UPDATE_CLIENTS);
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
            BlockHitResult hit) {
        if (!player.getAbilities().mayBuild || state.getValue(CANOPY) == Canopy.PACKED) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide()) {
            set(level, pos, state, Canopy.PACKED);
        }
        return InteractionResult.SUCCESS;
    }

    /** Off a ship there is nothing for it to hold. */
    private static boolean onShip(BlockPos pos) {
        return Shipyard.plotAt(pos.getX(), pos.getZ()) >= 0;
    }

    /** The parachute {@code state} at {@code pos} does {@code canopy} from now on. */
    public static void set(Level level, BlockPos pos, BlockState state, Canopy canopy) {
        level.setBlock(pos, state.setValue(CANOPY, canopy), Block.UPDATE_CLIENTS);
        SoundEvent sound = switch (canopy) {
            case PACKED -> SoundEvents.WOOL_PLACE;
            case READY -> SoundEvents.IRON_TRAPDOOR_OPEN;
            case OPEN -> SoundEvents.FIREWORK_ROCKET_LAUNCH;
        };
        level.playSound(null, pos, sound, SoundSource.BLOCKS, canopy == Canopy.OPEN ? 2 : 1,
                canopy == Canopy.OPEN ? 0.5F : 0.8F);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(CANOPY, POWERED);
    }
}
