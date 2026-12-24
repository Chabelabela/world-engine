package io.github.chabelabela.worldengine.content;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/** World Engine's blocks and their items, and the entity that comes with one of them. */
public final class WorldEngineBlocks {
    private static final List<Block> ALL = new ArrayList<>();
    private static Block shipCore;
    private static Block thruster;
    private static Block reactionWheel;
    private static Block controlSeat;
    private static Block hullPlating;
    private static Block propeller;
    private static Block rudder;
    private static Block ballastTank;
    private static Block pump;
    private static Block artificialGravity;
    private static EntityType<SeatEntity> seat;

    private WorldEngineBlocks() {
    }

    /** The Ship Core block; null before {@link #register()}, as are the others. */
    public static Block shipCore() {
        return shipCore;
    }

    public static Block thruster() {
        return thruster;
    }

    public static Block reactionWheel() {
        return reactionWheel;
    }

    public static Block controlSeat() {
        return controlSeat;
    }

    public static Block hullPlating() {
        return hullPlating;
    }

    public static Block propeller() {
        return propeller;
    }

    public static Block rudder() {
        return rudder;
    }

    public static Block ballastTank() {
        return ballastTank;
    }

    public static Block pump() {
        return pump;
    }

    public static Block artificialGravity() {
        return artificialGravity;
    }

    /** What someone sits on in a Control Seat. */
    public static EntityType<SeatEntity> seat() {
        return seat;
    }

    /**
     * Registers the blocks and their items, and puts the items in the creative Functional Blocks tab. Call once, from
     * the mod initializer.
     */
    public static void register() {
        shipCore = register("ship_core", ShipCoreBlock::new, metal().sound(SoundType.LODESTONE));
        thruster = register("thruster", ThrusterBlock::new, metal().noOcclusion());
        reactionWheel = register("reaction_wheel", Block::new, metal());
        controlSeat = register("control_seat", ControlSeatBlock::new, metal().strength(1.5F).noOcclusion());
        hullPlating = register("hull_plating", Block::new, metal());
        propeller = register("propeller", PropellerBlock::new, metal().noOcclusion());
        rudder = register("rudder", RudderBlock::new, metal().noOcclusion());
        ballastTank = register("ballast_tank", Block::new, metal());
        pump = register("pump", Block::new, metal());
        artificialGravity = register("artificial_gravity", ArtificialGravityBlock::new,
                metal().lightLevel(state -> state.getValue(ArtificialGravityBlock.POWERED) ? 7 : 0));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS)
                .register(output -> ALL.forEach(output::accept));

        ResourceKey<EntityType<?>> key = ResourceKey.create(Registries.ENTITY_TYPE, WorldEngineMod.id("seat"));
        seat = Registry.register(BuiltInRegistries.ENTITY_TYPE, key,
                EntityType.Builder.<SeatEntity>of(SeatEntity::new, MobCategory.MISC).noSummon().noLootTable()
                        .fireImmune().sized(0.25F, 0.25F).passengerAttachments(0.0F).clientTrackingRange(32)
                        .updateInterval(Integer.MAX_VALUE).dontTrackDeltas().build(key));
    }

    private static BlockBehaviour.Properties metal() {
        return BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(3.5F, 6.0F).sound(SoundType.METAL);
    }

    private static Block register(String name, Function<BlockBehaviour.Properties, Block> make,
            BlockBehaviour.Properties properties) {
        ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, WorldEngineMod.id(name));
        Block block = Registry.register(BuiltInRegistries.BLOCK, key, make.apply(properties.setId(key)));
        ResourceKey<Item> item = ResourceKey.create(Registries.ITEM, WorldEngineMod.id(name));
        Registry.register(BuiltInRegistries.ITEM, item, new BlockItem(block,
                new Item.Properties().setId(item).useBlockDescriptionPrefix()));
        ALL.add(block);
        return block;
    }
}
