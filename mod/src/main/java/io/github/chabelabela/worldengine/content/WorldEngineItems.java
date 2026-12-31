package io.github.chabelabela.worldengine.content;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.air.SpaceSuit;
import java.util.List;
import java.util.function.Function;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.level.Level;

/** World Engine's items that aren't blocks or clothes, and the creative tab with all it has. */
public final class WorldEngineItems {
    private static Item canister;
    private static Item fuelCanister;
    private static Item oxygenCanister;

    private WorldEngineItems() {
    }

    /** An empty canister. */
    public static Item canister() {
        return canister;
    }

    /** A canister of what goes into tanks for {@code oxidizer}, or else for fuel. */
    public static Item canister(boolean oxidizer) {
        return oxidizer ? oxygenCanister : fuelCanister;
    }

    /** Registers the items, and the tab. Call once, after {@link WorldEngineBlocks} and {@link SpaceSuit}. */
    public static void register() {
        canister = register("canister", Item::new);
        fuelCanister = register("fuel_canister", Item::new);
        oxygenCanister = register("oxygen_canister", OxygenCanister::new);
        List<Item> all = List.of(canister, fuelCanister, oxygenCanister);
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, WorldEngineMod.id("world_engine"),
                FabricCreativeModeTab.builder().title(Component.translatable("itemGroup.worldengine"))
                        .icon(() -> new ItemStack(WorldEngineBlocks.shipCore()))
                        .displayItems((parameters, output) -> {
                            WorldEngineBlocks.parts().forEach(output::accept);
                            all.forEach(output::accept);
                            SpaceSuit.pieces().forEach(output::accept);
                            WorldEngineBlocks.ground().forEach(output::accept);
                        }).build());
    }

    private static Item register(String name, Function<Item.Properties, Item> make) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, WorldEngineMod.id(name));
        return Registry.register(BuiltInRegistries.ITEM, key, make.apply(new Item.Properties().setId(key)));
    }

    /** It fills the tank of the suit one wears, too. */
    private static final class OxygenCanister extends Item {
        OxygenCanister(Properties properties) {
            super(properties);
        }

        @Override
        public InteractionResult use(Level level, Player player, InteractionHand hand) {
            ItemStack tank = SpaceSuit.tank(player);
            if (tank.isEmpty() || SpaceSuit.air(tank) >= SpaceSuit.AIR) {
                return InteractionResult.PASS;
            }
            if (!level.isClientSide()) {
                SpaceSuit.fill(tank);
                level.playSound(null, player, SoundEvents.BUCKET_EMPTY, SoundSource.PLAYERS, 0.7F, 1.4F);
                player.sendOverlayMessage(Component.translatable("item.worldengine.space_suit.filled"));
            }
            return InteractionResult.SUCCESS.heldItemTransformedTo(ItemUtils.createFilledResult(
                    player.getItemInHand(hand), player, new ItemStack(canister)));
        }
    }
}
