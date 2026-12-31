package io.github.chabelabela.worldengine.gametest;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.air.SpaceSuit;
import io.github.chabelabela.worldengine.content.TankBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.content.WorldEngineItems;
import io.github.chabelabela.worldengine.gametest.RideGameTests.Deck;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Getting World Engine's things without creative mode: recipes, and tanks that remember what is in them. */
public class SurvivalGameTests {
    /** What one digs, chops, shears and hunts on the home planet and the moon, or gets from a furnace of it. */
    private static final List<Item> FOUND = List.of(Items.OAK_LOG, Items.COBBLESTONE, Items.COAL, Items.RAW_IRON,
            Items.RAW_COPPER, Items.RAW_GOLD, Items.REDSTONE, Items.LAPIS_LAZULI, Items.DIAMOND, Items.AMETHYST_SHARD,
            Items.SAND, Items.WOOL.white(), Items.LEATHER, Items.STRING, Items.GUNPOWDER);

    private static boolean ours(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).getNamespace().equals(WorldEngineMod.MOD_ID);
    }

    /** All items of ours that a player should be able to make. */
    private static List<Item> made() {
        Set<Item> not = new HashSet<>(List.of(WorldEngineBlocks.endlessTank().asItem()));
        WorldEngineBlocks.ground().forEach(block -> not.add(block.asItem()));
        return BuiltInRegistries.ITEM.stream().filter(item -> ours(item) && !not.contains(item)).toList();
    }

    private static List<RecipeHolder<?>> recipes(ServerLevel level) {
        return level.getServer().getRecipeManager().getRecipes().stream()
                .filter(recipe -> recipe.id().identifier().getNamespace().equals(WorldEngineMod.MOD_ID)).toList();
    }

    private static ItemStack first(Ingredient ingredient) {
        return new ItemStack(ingredient.items().findFirst().orElseThrow());
    }

    @GameTest
    public void whatIsLaidOutInACraftingTableMakesWhatItShould(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Set<Item> made = new HashSet<>();
        int laid = 0;
        for (RecipeHolder<?> holder : recipes(level)) {
            if (!(holder.value() instanceof CraftingRecipe recipe)) {
                continue;
            }
            List<ItemStack> grid = new ArrayList<>();
            int width = 3;
            if (recipe instanceof ShapedRecipe shaped) {
                width = shaped.getWidth();
                shaped.getIngredients().forEach(one -> grid.add(one.map(SurvivalGameTests::first)
                        .orElse(ItemStack.EMPTY)));
            } else {
                recipe.placementInfo().ingredients().forEach(one -> grid.add(first(one)));
                while (grid.size() % width != 0) {
                    grid.add(ItemStack.EMPTY);
                }
            }
            CraftingInput input = CraftingInput.of(width, grid.size() / width, grid);
            Optional<RecipeHolder<CraftingRecipe>> found = level.getServer().getRecipeManager()
                    .getRecipeFor(RecipeType.CRAFTING, input, level);
            helper.assertTrue(found.isPresent() && found.get().id().equals(holder.id()), holder.id().identifier()
                    + " is what one gets, not " + found.map(RecipeHolder::id));
            ItemStack result = recipe.assemble(input);
            helper.assertTrue(!result.isEmpty() && ours(result.getItem()), "it makes " + result);
            made.add(result.getItem());
            laid++;
        }
        List<Item> missing = made().stream().filter(item -> !made.contains(item)).toList();
        helper.assertTrue(missing.isEmpty(), "without a recipe: " + missing);
        helper.assertTrue(laid >= 30, "all of them: " + laid);
        helper.succeed();
    }

    /** From raw iron, sand, wool and so on to all that the mod has, with nothing from elsewhere. */
    @GameTest
    public void theHomePlanetHasAllItTakes(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ContextMap context = SlotDisplayContext.fromLevel(level);
        record Way(List<Ingredient> from, List<Item> to) {
        }
        List<Way> ways = level.getServer().getRecipeManager().getRecipes().stream().map(RecipeHolder::value)
                .filter(recipe -> !recipe.isSpecial() && !recipe.placementInfo().isImpossibleToPlace())
                .map(recipe -> new Way(recipe.placementInfo().ingredients(), recipe.display().stream()
                        .flatMap(display -> display.result().resolveForStacks(context).stream()).map(ItemStack::getItem)
                        .toList())).toList();
        Set<Item> has = new HashSet<>(FOUND);
        for (int before = 0; before != has.size();) {
            before = has.size();
            for (Way way : ways) {
                if (way.from().stream().allMatch(one -> one.items().anyMatch(item -> has.contains(item.value())))) {
                    has.addAll(way.to());
                }
            }
            if (has.contains(Items.BUCKET)) {
                has.add(Items.WATER_BUCKET);
            }
        }
        List<Item> missing = made().stream().filter(item -> !has.contains(item)).toList();
        helper.assertTrue(missing.isEmpty(), "out of reach: " + missing);
        helper.assertTrue(!has.contains(Items.OBSIDIAN) && !has.contains(Items.QUARTZ), "that tells something");
        helper.succeed();
    }

    @GameTest
    public void theRecipeBookLearnsThem(GameTestHelper helper) {
        ServerPlayer player = RideGameTests.player(helper, Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)));
        try {
            List<RecipeHolder<?>> ours = recipes(helper.getLevel());
            helper.assertTrue(ours.stream().noneMatch(recipe -> player.getRecipeBook().contains(recipe.id())),
                    "none at first");
            player.getInventory().add(new ItemStack(Items.COMPASS));
            player.inventoryMenu.broadcastChanges();
            helper.assertTrue(ours.stream().filter(recipe -> player.getRecipeBook().contains(recipe.id())).count() == 1,
                    "the Ship Core, with a compass");
            player.getInventory().add(new ItemStack(WorldEngineBlocks.shipCore()));
            player.inventoryMenu.broadcastChanges();
            helper.assertTrue(ours.stream().allMatch(recipe -> player.getRecipeBook().contains(recipe.id())),
                    "all, with a Ship Core");
        } finally {
            BuildGameTests.leave(player);
        }
        helper.succeed();
    }

    private static ItemStack tank(Block tank, int level) {
        ItemStack stack = new ItemStack(tank);
        stack.set(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY.with(TankBlock.LEVEL, level));
        return stack;
    }

    private static int level(ItemStack stack) {
        Integer level = stack.getOrDefault(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY)
                .get(TankBlock.LEVEL);
        return level == null ? TankBlock.FULL : level;
    }

    @GameTest
    public void tanksAreMadeEmptyAndKeepWhatIsInThem(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        for (Block tank : new Block[] {WorldEngineBlocks.fuelTank(), WorldEngineBlocks.oxidizerTank()}) {
            ItemStack made = recipes(level).stream().map(RecipeHolder::value)
                    .filter(CraftingRecipe.class::isInstance).map(CraftingRecipe.class::cast)
                    .map(recipe -> recipe.assemble(CraftingInput.EMPTY)).filter(stack -> stack.is(tank.asItem()))
                    .findFirst().orElseThrow();
            helper.assertTrue(level(made) == 0 && made.getCount() == 2, "made empty: " + made);
            for (int full = 0; full <= TankBlock.FULL; full++) {
                BlockState state = tank.defaultBlockState().setValue(TankBlock.LEVEL, full);
                List<ItemStack> drops = Block.getDrops(state, level, BlockPos.ZERO, null, null,
                        new ItemStack(Items.IRON_PICKAXE));
                helper.assertTrue(drops.size() == 1 && level(drops.getFirst()) == full, full + " eighths: " + drops);
                helper.assertTrue(ItemStack.isSameItemSameComponents(drops.getFirst(),
                        full == TankBlock.FULL ? new ItemStack(tank) : tank(tank, full)), "stacks with others like it");
            }
        }
        helper.assertTrue(TankBlock.level(ShipParts.FUEL * 0.99, ShipParts.FUEL) == 7
                && TankBlock.level(ShipParts.FUEL, ShipParts.FUEL) == 8
                && TankBlock.level(ShipParts.FUEL / 4, ShipParts.FUEL) == 2, "never more than there is");
        helper.succeed();
    }

    @GameTest
    public void canistersFillTanksOnTheGround(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(1, 1, 1));
        level.setBlock(at, WorldEngineBlocks.fuelTank().defaultBlockState().setValue(TankBlock.LEVEL, 5),
                Block.UPDATE_ALL);
        ServerPlayer player = RideGameTests.player(helper, Vec3.atBottomCenterOf(at).add(0, 0, 2));
        try {
            Item fuel = WorldEngineItems.canister(false);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(fuel, 3));
            for (int[] want : new int[][] {{7, 2, 1}, {8, 1, 2}, {8, 1, 2}}) { // level, canisters left, empty ones
                click(player, at);
                helper.assertTrue(level.getBlockState(at).getValue(TankBlock.LEVEL) == want[0]
                        && count(player, fuel) == want[1] && count(player, WorldEngineItems.canister()) == want[2],
                        "it has " + level.getBlockState(at) + ", the player " + player.getMainHandItem());
            }
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(WorldEngineItems.canister(true)));
            level.setBlock(at, WorldEngineBlocks.fuelTank().defaultBlockState().setValue(TankBlock.LEVEL, 0),
                    Block.UPDATE_ALL);
            click(player, at);
            helper.assertTrue(level.getBlockState(at).getValue(TankBlock.LEVEL) == 0, "no oxygen in a fuel tank");
        } finally {
            BuildGameTests.leave(player);
        }
        helper.succeed();
    }

    private static int count(ServerPlayer player, Item item) {
        return player.getInventory().countItem(item);
    }

    private static void click(ServerPlayer player, BlockPos at) {
        player.gameMode.useItemOn(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND,
                new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(at), Direction.SOUTH, at, false));
    }

    /** In a ship the physics world knows best what is in the tanks: it hears of what is poured in, and burns it. */
    @GameTest
    public void aShipFliesWithWhatOneFillsIn(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            FlightGameTests.rocket(deck);
            FlightGameTests.set(deck, 0, -2, 1, Blocks.AIR.defaultBlockState()); // nothing that never ends
            deck.tick(4);
            ServerPlayer player = BuildGameTests.aboard(deck, new Vec3(-0.5, 0, -0.5));
            try {
                double dry = deck.ship.mass().mass();
                Vec3 fuelAt = new Vec3(-1.5, 0.5, 1.5);
                Vec3 oxygenAt = new Vec3(-0.5, 0.5, 1.5);
                BuildGameTests.use(deck, player, tank(WorldEngineBlocks.fuelTank(), 0), new Vec3(-1.5, 0, 1.5));
                BuildGameTests.use(deck, player, tank(WorldEngineBlocks.oxidizerTank(), 0), new Vec3(-0.5, 0, 1.5));
                deck.tick(4);
                helper.assertTrue(deck.ship.parts().tanks().size() == 2, "two tanks");
                helper.assertTrue(Math.abs(deck.ship.mass().mass() - dry - 2 * 150) < 1 && deck.ship.fed() == 0,
                        "empty: " + dry + " kg, then " + deck.ship.mass());

                for (int i = 0; i < 2; i++) {
                    BuildGameTests.use(deck, player, new ItemStack(WorldEngineItems.canister(false)), fuelAt);
                    helper.assertTrue(player.getMainHandItem().is(WorldEngineItems.canister()), "it is empty now");
                    BuildGameTests.use(deck, player, new ItemStack(WorldEngineItems.canister(true)), oxygenAt);
                }
                deck.tick(4);
                double half = (ShipParts.FUEL + ShipParts.OXIDIZER) / 2;
                helper.assertTrue(Math.abs(deck.ship.mass().mass() - dry - 2 * 150 - half) < 1 && deck.ship.fed() != 0,
                        "half full: " + (deck.ship.mass().mass() - dry - 300) + " kg, not " + half + "; "
                                + deck.ship.parts().tanks().stream().map(deck.ship.propellant()::in).toList() + ", fed "
                                + deck.ship.fed());
                shows(deck, 4);

                deck.ship.setControls(1, true);
                deck.tick(7);
                deck.ship.setControls(0, true);
                deck.tick(3);
                double left = deck.ship.propellant().usable();
                helper.assertTrue(left > 0.05 * half && left < 0.8 * half, "some is burnt: " + left + " of " + half);
                helper.assertTrue(velocity(deck.ship).y > 5, "it flies: " + velocity(deck.ship));
                shows(deck, (int) (4 * left / half));

                // What was poured in stays there, and so does what was taken out.
                deck.ship.setControls(0, true);
                deck.motion(null, 0, 0, 0, 0);
                deck.tick(2);
                RideGameTests.send(player, deck.ship.id(), new Vec3(-0.5, 0, -0.5), player.position());
                BuildGameTests.use(deck, player, new ItemStack(WorldEngineItems.canister(false)), fuelAt);
                BuildGameTests.use(deck, player, new ItemStack(WorldEngineItems.canister(true)), oxygenAt);
                deck.tick(5);
                helper.assertTrue(Math.abs(deck.ship.propellant().usable() - left - half / 2) < 1, "a quarter more: "
                        + deck.ship.propellant().usable() + ", " + left + " before");
                BuildGameTests.use(deck, player, new ItemStack(WorldEngineItems.canister()), fuelAt);
                helper.assertTrue(player.getMainHandItem().is(WorldEngineItems.canister(false)), "fuel comes out");
                deck.tick(5);
                double fuel = deck.ship.parts().tanks().stream().filter(tank -> !tank.oxidizer())
                        .mapToDouble(deck.ship.propellant()::in).sum();
                helper.assertTrue(Math.abs(fuel - left * ShipParts.FUEL / (2 * half)) < 1, "as much as before: " + fuel);
                helper.assertTrue(deck.host.failure() == null, "physics runs: " + deck.host.failure());

                // Whoever breaks it has a tank with as much, and may put it back.
                int gauge = TankBlock.level(fuel, ShipParts.FUEL);
                BlockPos tank = deck.ship.anchor().offset(-2, 0, 1);
                deck.level.destroyBlock(tank, true);
                List<ItemStack> drops = deck.level.getEntitiesOfClass(ItemEntity.class, new AABB(player.blockPosition())
                        .inflate(8)).stream().map(ItemEntity::getItem).filter(stack -> stack.is(
                        WorldEngineBlocks.fuelTank().asItem())).toList();
                helper.assertTrue(drops.size() == 1 && level(drops.getFirst()) == gauge, gauge + " eighths: " + drops);
                BuildGameTests.use(deck, player, drops.getFirst(), new Vec3(-1.5, 0, 1.5));
                deck.tick(5);
                fuel = deck.ship.parts().tanks().stream().filter(one -> !one.oxidizer())
                        .mapToDouble(deck.ship.propellant()::in).sum();
                helper.assertTrue(Math.abs(fuel - ShipParts.FUEL * gauge / 8) < 1.0E-6, "no more than that: " + fuel);
            } finally {
                BuildGameTests.leave(player);
            }
        }
        helper.succeed();
    }

    private static void shows(Deck deck, int eighths) {
        List<Integer> levels = Stream.of(new BlockPos(-2, 0, 1), new BlockPos(-1, 0, 1)).map(at -> deck.level
                .getBlockState(deck.ship.anchor().offset(at)).getValue(TankBlock.LEVEL)).toList();
        deck.helper.assertTrue(levels.equals(List.of(eighths, eighths)), "the gauges show " + levels + ", not " + eighths
                + ", with " + deck.ship.parts().tanks().stream().map(deck.ship.propellant()::in).toList());
    }

    private static Vec3 velocity(ShipRecord ship) {
        return new Vec3(ship.motion().vx(), ship.motion().vy(), ship.motion().vz());
    }

    @GameTest
    public void aCanisterFillsOnesSuit(GameTestHelper helper) {
        ServerPlayer player = RideGameTests.player(helper, Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)));
        try {
            Item oxygen = WorldEngineItems.canister(true);
            ItemStack suit = new ItemStack(SpaceSuit.piece(ArmorType.CHESTPLATE));
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(oxygen, 2));
            player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND);
            helper.assertTrue(count(player, oxygen) == 2, "nothing to fill");
            player.setItemSlot(EquipmentSlot.CHEST, suit);
            player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND);
            helper.assertTrue(count(player, oxygen) == 2, "it is full");
            drain(suit);
            player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND);
            helper.assertTrue(SpaceSuit.air(player.getItemBySlot(EquipmentSlot.CHEST)) == SpaceSuit.AIR
                    && count(player, oxygen) == 1 && count(player, WorldEngineItems.canister()) == 1, "it is filled");
        } finally {
            BuildGameTests.leave(player);
        }
        helper.succeed();
    }

    @SuppressWarnings("unchecked")
    private static void drain(ItemStack suit) {
        suit.set((net.minecraft.core.component.DataComponentType<Integer>) BuiltInRegistries.DATA_COMPONENT_TYPE
                .getValue(WorldEngineMod.id("suit_air")), 200);
    }
}
