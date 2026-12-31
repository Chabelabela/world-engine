package io.github.chabelabela.worldengine.content;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.air.LifeSupportEntity;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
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
    private static Block vacuumEngine;
    private static Block fuelTank;
    private static Block oxidizerTank;
    private static Block endlessTank;
    private static Block gasJets;
    private static Block wing;
    private static Block landingLeg;
    private static Block landingWheel;
    private static Block airframe;
    private static Block airframeStairs;
    private static Block airframeSlab;
    private static Block decoupler;
    private static Block heatShield;
    private static Block parachute;
    private static Block lifeSupport;
    private static Block regolith;
    private static Block darkRegolith;
    private static Block moonRock;
    private static BlockEntityType<LifeSupportEntity> lifeSupportEntity;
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

    public static Block vacuumEngine() {
        return vacuumEngine;
    }

    public static Block fuelTank() {
        return fuelTank;
    }

    public static Block oxidizerTank() {
        return oxidizerTank;
    }

    public static Block endlessTank() {
        return endlessTank;
    }

    public static Block gasJets() {
        return gasJets;
    }

    public static Block wing() {
        return wing;
    }

    public static Block landingLeg() {
        return landingLeg;
    }

    public static Block landingWheel() {
        return landingWheel;
    }

    public static Block airframe() {
        return airframe;
    }

    public static Block airframeStairs() {
        return airframeStairs;
    }

    public static Block airframeSlab() {
        return airframeSlab;
    }

    public static Block decoupler() {
        return decoupler;
    }

    public static Block heatShield() {
        return heatShield;
    }

    public static Block parachute() {
        return parachute;
    }

    public static Block lifeSupport() {
        return lifeSupport;
    }

    /** The dust that covers the moon. */
    public static Block regolith() {
        return regolith;
    }

    /** The same on its dark plains. */
    public static Block darkRegolith() {
        return darkRegolith;
    }

    /** What the moon is made of under its dust. */
    public static Block moonRock() {
        return moonRock;
    }

    public static BlockEntityType<LifeSupportEntity> lifeSupportEntity() {
        return lifeSupportEntity;
    }

    /** What the moon's ground is made of. */
    public static List<Block> ground() {
        return List.of(regolith, darkRegolith, moonRock);
    }

    /** All that ships are built from: everything but {@link #ground()}. */
    public static List<Block> parts() {
        return ALL.stream().filter(block -> !ground().contains(block)).toList();
    }

    /** What someone sits on in a Control Seat. */
    public static EntityType<SeatEntity> seat() {
        return seat;
    }

    /**
     * Registers the blocks and their items. Call once, from the mod initializer.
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
        vacuumEngine = register("vacuum_engine", ThrusterBlock::new, metal().noOcclusion());
        fuelTank = register("fuel_tank", properties -> new TankBlock(properties, false), metal(), TankBlock.TankItem::new);
        oxidizerTank = register("oxidizer_tank", properties -> new TankBlock(properties, true), metal(),
                TankBlock.TankItem::new);
        endlessTank = register("endless_tank", Block::new, metal());
        gasJets = register("gas_jets", GasJetsBlock::new, metal().noOcclusion());
        wing = register("wing", WingBlock::new, metal().noOcclusion());
        landingLeg = register("landing_leg", LandingLegBlock::new, metal().noOcclusion());
        landingWheel = register("landing_wheel", LandingWheelBlock::new, metal().noOcclusion());
        airframe = register("airframe", Block::new, metal());
        airframeStairs = register("airframe_stairs",
                properties -> new StairBlock(airframe.defaultBlockState(), properties), metal());
        airframeSlab = register("airframe_slab", SlabBlock::new, metal());
        decoupler = register("decoupler", DecouplerBlock::new, metal());
        heatShield = register("heat_shield", Block::new, metal().mapColor(MapColor.TERRACOTTA_BROWN)
                .sound(SoundType.TUFF_BRICKS));
        parachute = register("parachute", ParachuteBlock::new, metal());
        lifeSupport = register("life_support", LifeSupportBlock::new,
                metal().lightLevel(state -> state.getValue(LifeSupportBlock.LIT) ? 5 : 0));
        lifeSupportEntity = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, WorldEngineMod.id("life_support"),
                FabricBlockEntityTypeBuilder.create(LifeSupportEntity::new, lifeSupport).build());

        regolith = register("regolith", Block::new, dust(MapColor.COLOR_LIGHT_GRAY));
        darkRegolith = register("dark_regolith", Block::new, dust(MapColor.STONE));
        moonRock = register("moon_rock", Block::new, BlockBehaviour.Properties.of().mapColor(MapColor.STONE)
                .instrument(NoteBlockInstrument.BASEDRUM).requiresCorrectToolForDrops().strength(1.5F, 6.0F));

        ResourceKey<EntityType<?>> key = ResourceKey.create(Registries.ENTITY_TYPE, WorldEngineMod.id("seat"));
        seat = Registry.register(BuiltInRegistries.ENTITY_TYPE, key,
                EntityType.Builder.<SeatEntity>of(SeatEntity::new, MobCategory.MISC).noSummon().noLootTable()
                        .fireImmune().sized(0.25F, 0.25F).passengerAttachments(0.0F).clientTrackingRange(32)
                        .updateInterval(Integer.MAX_VALUE).dontTrackDeltas().build(key));
    }

    private static BlockBehaviour.Properties dust(MapColor color) {
        return BlockBehaviour.Properties.of().mapColor(color).instrument(NoteBlockInstrument.SNARE).strength(0.5F)
                .sound(SoundType.SAND);
    }

    private static BlockBehaviour.Properties metal() {
        return BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(3.5F, 6.0F).sound(SoundType.METAL);
    }

    private static Block register(String name, Function<BlockBehaviour.Properties, Block> make,
            BlockBehaviour.Properties properties) {
        return register(name, make, properties, BlockItem::new);
    }

    private static Block register(String name, Function<BlockBehaviour.Properties, Block> make,
            BlockBehaviour.Properties properties, BiFunction<Block, Item.Properties, Item> makeItem) {
        ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, WorldEngineMod.id(name));
        Block block = Registry.register(BuiltInRegistries.BLOCK, key, make.apply(properties.setId(key)));
        ResourceKey<Item> item = ResourceKey.create(Registries.ITEM, WorldEngineMod.id(name));
        Registry.register(BuiltInRegistries.ITEM, item, makeItem.apply(block,
                new Item.Properties().setId(item).useBlockDescriptionPrefix()));
        ALL.add(block);
        return block;
    }
}
