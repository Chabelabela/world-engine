package io.github.chabelabela.worldengine.content;

import io.github.chabelabela.worldengine.WorldEngineMod;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/** World Engine's blocks and their items. */
public final class WorldEngineBlocks {
    public static final ResourceKey<Block> SHIP_CORE_KEY = ResourceKey.create(Registries.BLOCK,
            WorldEngineMod.id("ship_core"));
    private static Block shipCore;

    private WorldEngineBlocks() {
    }

    /** The Ship Core block; null before {@link #register()}. */
    public static Block shipCore() {
        return shipCore;
    }

    /**
     * Registers the blocks and their items, and puts the items in the creative Functional Blocks tab. Call once, from
     * the mod initializer.
     */
    public static void register() {
        shipCore = Registry.register(BuiltInRegistries.BLOCK, SHIP_CORE_KEY, new ShipCoreBlock(
                BlockBehaviour.Properties.of().setId(SHIP_CORE_KEY).mapColor(MapColor.METAL).strength(3.5F, 6.0F)
                        .sound(SoundType.LODESTONE)));
        ResourceKey<Item> item = ResourceKey.create(Registries.ITEM, WorldEngineMod.id("ship_core"));
        Registry.register(BuiltInRegistries.ITEM, item, new BlockItem(shipCore,
                new Item.Properties().setId(item).useBlockDescriptionPrefix()));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS)
                .register(output -> output.accept(shipCore));
    }
}
