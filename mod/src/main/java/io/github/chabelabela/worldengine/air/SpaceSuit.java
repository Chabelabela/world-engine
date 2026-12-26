package io.github.chabelabela.worldengine.air;

import com.mojang.serialization.Codec;
import io.github.chabelabela.worldengine.WorldEngineMod;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.equipment.ArmorMaterial;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.item.equipment.Equippable;

/**
 * The Space Suit (M5g): a helmet, a suit with a tank of air on its back, trousers and boots. Only all four together hold
 * air. They don't wear out: a suit that falls apart in space would be a death nobody saw coming.
 */
public final class SpaceSuit {
    /** The air in a full tank, in ticks: a quarter of an hour. */
    public static final int AIR = 18_000;
    /** An empty tank is full again after so many ticks. */
    static final int FILLS_IN = 600;
    private static final int COLD = 0xFF8FD8FF;
    private static final int LOW = 0xFFFF7A3D;
    private static final Map<ArmorType, Item> PIECES = new EnumMap<>(ArmorType.class);
    private static DataComponentType<Integer> airLeft;

    private SpaceSuit() {
    }

    /** One of its pieces; null before {@link #register()}. */
    public static Item piece(ArmorType type) {
        return PIECES.get(type);
    }

    /** All of it, from the helmet down. */
    public static List<Item> pieces() {
        return new ArrayList<>(PIECES.values());
    }

    /** Registers its pieces, and puts them into the creative Combat tab, with the armour. Call once, at the start. */
    public static void register() {
        airLeft = Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE, WorldEngineMod.id("suit_air"),
                DataComponentType.<Integer>builder().persistent(Codec.intRange(0, AIR))
                        .networkSynchronized(ByteBufCodecs.VAR_INT).build());
        ArmorMaterial material = new ArmorMaterial(1, Map.of(ArmorType.HELMET, 2, ArmorType.CHESTPLATE, 4,
                ArmorType.LEGGINGS, 3, ArmorType.BOOTS, 1), 0, SoundEvents.ARMOR_EQUIP_LEATHER, 0, 0,
                ItemTags.REPAIRS_LEATHER_ARMOR,
                ResourceKey.create(EquipmentAssets.ROOT_ID, WorldEngineMod.id("space_suit")));
        add("space_helmet", ArmorType.HELMET, material);
        add("space_suit", ArmorType.CHESTPLATE, material);
        add("space_trousers", ArmorType.LEGGINGS, material);
        add("space_boots", ArmorType.BOOTS, material);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.COMBAT)
                .register(output -> PIECES.values().forEach(output::accept));
    }

    private static void add(String name, ArmorType type, ArmorMaterial material) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, WorldEngineMod.id(name));
        Item.Properties properties = new Item.Properties().setId(key).stacksTo(1)
                .attributes(material.createAttributes(type))
                .component(DataComponents.EQUIPPABLE, Equippable.builder(type.getSlot())
                        .setEquipSound(material.equipSound()).setAsset(material.assetId()).setDamageOnHurt(false)
                        .build());
        Item item = type == ArmorType.CHESTPLATE ? new Tank(properties.component(airLeft, AIR)) : new Item(properties);
        PIECES.put(type, Registry.register(BuiltInRegistries.ITEM, key, item));
    }

    /** Whether {@code entity} wears all of it. */
    public static boolean whole(LivingEntity entity) {
        for (Map.Entry<ArmorType, Item> piece : PIECES.entrySet()) {
            if (!entity.getItemBySlot(piece.getKey().getSlot()).is(piece.getValue())) {
                return false;
            }
        }
        return true;
    }

    /** What {@code entity} wears that has a tank, or an empty stack. */
    public static ItemStack tank(LivingEntity entity) {
        ItemStack worn = entity.getItemBySlot(ArmorType.CHESTPLATE.getSlot());
        return worn.is(PIECES.get(ArmorType.CHESTPLATE)) ? worn : ItemStack.EMPTY;
    }

    /** The air left in {@code tank}, in ticks. */
    public static int air(ItemStack tank) {
        return tank.getOrDefault(airLeft, 0);
    }

    /** Fills {@code tank} up. */
    public static void fill(ItemStack tank) {
        setAir(tank, AIR);
    }

    static void setAir(ItemStack tank, int air) {
        tank.set(airLeft, air);
    }

    /** Minutes and seconds of {@code air}. */
    public static String time(int air) {
        int seconds = (air + 19) / 20;
        return seconds / 60 + (seconds % 60 < 10 ? ":0" : ":") + seconds % 60;
    }

    /** The colour of a gauge with {@code air} left. */
    public static int colour(int air) {
        return air > AIR / 5 ? COLD : LOW;
    }

    /** The piece with the tank: its bar shows how much air there is. */
    private static final class Tank extends Item {
        Tank(Properties properties) {
            super(properties);
        }

        @Override
        public boolean isBarVisible(ItemStack stack) {
            return air(stack) < AIR;
        }

        @Override
        public int getBarWidth(ItemStack stack) {
            return Mth.ceil(13.0F * air(stack) / AIR);
        }

        @Override
        public int getBarColor(ItemStack stack) {
            return colour(air(stack));
        }

        @Override
        @SuppressWarnings("deprecation")
        public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                Consumer<Component> lines, TooltipFlag flag) {
            lines.accept(Component.translatable("item.worldengine.space_suit.air", time(air(stack)))
                    .withStyle(ChatFormatting.GRAY));
        }
    }
}
