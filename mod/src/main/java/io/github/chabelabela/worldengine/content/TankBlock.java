package io.github.chabelabela.worldengine.content;

import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;

/**
 * A tank for one of the two propellants. Its gauge shows, in eighths, what is in it, rounded down: in a ship the physics
 * world knows it to the gram. It keeps that when it is broken. Canisters fill it, and take from it.
 */
public final class TankBlock extends Block {
    /** How many eighths are in it. */
    public static final IntegerProperty LEVEL = BlockStateProperties.LEVEL_COMPOSTER;
    public static final int FULL = 8;
    /** A canister holds so many eighths of a tank. */
    public static final int CANISTER = 2;

    private final boolean oxidizer;

    public TankBlock(Properties properties, boolean oxidizer) {
        super(properties);
        this.oxidizer = oxidizer;
        registerDefaultState(defaultBlockState().setValue(LEVEL, FULL));
    }

    /** Whether it is for oxidizer, not fuel. */
    public boolean oxidizer() {
        return oxidizer;
    }

    /** What fits in, in kg. */
    public double capacity() {
        return oxidizer ? ShipParts.OXIDIZER : ShipParts.FUEL;
    }

    /** What is in {@code tank} as far as its gauge tells, in kg. */
    public static double amount(BlockState tank) {
        return ((TankBlock) tank.getBlock()).capacity() * tank.getValue(LEVEL) / FULL;
    }

    /** What the gauge of a tank shows that has {@code amount} in it, in kg. */
    public static int level(double amount, double capacity) {
        return Mth.clamp((int) Math.floor(FULL * amount / capacity + 1e-6), 0, FULL);
    }

    @Override
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
            InteractionHand hand, BlockHitResult hit) {
        boolean fills = stack.is(WorldEngineItems.canister(oxidizer));
        if (!fills && !stack.is(WorldEngineItems.canister())) {
            return super.useItemOn(stack, state, level, pos, player, hand, hit);
        }
        if (!(level instanceof ServerLevel server)) {
            return InteractionResult.SUCCESS;
        }
        double canister = capacity() * CANISTER / FULL;
        double has = ShipHost.inTank(server, pos, state);
        if (fills ? level(has, capacity()) == FULL : has < canister * (1 - 1e-6)) {
            player.sendOverlayMessage(Component.translatable("block.worldengine.tank." + (fills ? "full" : "too_little")));
            return InteractionResult.FAIL;
        }
        double now = Math.clamp(has + (fills ? canister : -canister), 0, capacity());
        ShipHost.setInTank(server, pos, state, now);
        player.setItemInHand(hand, ItemUtils.createFilledResult(stack, player,
                new ItemStack(fills ? WorldEngineItems.canister() : WorldEngineItems.canister(oxidizer))));
        SoundEvent sound = fills ? SoundEvents.BUCKET_EMPTY : SoundEvents.BUCKET_FILL;
        level.playSound(null, pos, sound, SoundSource.BLOCKS, 0.7F, oxidizer ? 1.4F : 1);
        player.sendOverlayMessage(holds(now / capacity()));
        return InteractionResult.SUCCESS_SERVER;
    }

    private static Component holds(double share) {
        return Component.translatable("block.worldengine.tank.holds", (int) Math.floor(100 * share + 1e-6));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LEVEL);
    }

    /** Shows what is in the tank it is. */
    static final class TankItem extends BlockItem {
        private static final int FUEL = 0xFFFF9A3D;
        private static final int OXIDIZER = 0xFF6FC3FF;

        TankItem(Block block, Properties properties) {
            super(block, properties);
        }

        private static int level(ItemStack stack) {
            Integer level = stack.getOrDefault(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY).get(LEVEL);
            return level == null ? FULL : level;
        }

        @Override
        public boolean isBarVisible(ItemStack stack) {
            return level(stack) < FULL;
        }

        @Override
        public int getBarWidth(ItemStack stack) {
            return Mth.ceil(13.0F * level(stack) / FULL);
        }

        @Override
        public int getBarColor(ItemStack stack) {
            return ((TankBlock) getBlock()).oxidizer ? OXIDIZER : FUEL;
        }

        @Override
        @SuppressWarnings("deprecation")
        public void appendHoverText(ItemStack stack, Item.TooltipContext context, TooltipDisplay display,
                Consumer<Component> lines, TooltipFlag flag) {
            lines.accept(holds((double) level(stack) / FULL).copy().withStyle(ChatFormatting.GRAY));
        }
    }
}
