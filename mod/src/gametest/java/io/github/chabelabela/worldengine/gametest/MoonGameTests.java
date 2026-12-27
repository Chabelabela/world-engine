package io.github.chabelabela.worldengine.gametest;

import io.github.chabelabela.worldengine.air.Air;
import io.github.chabelabela.worldengine.air.Breath;
import io.github.chabelabela.worldengine.air.LifeSupportEntity;
import io.github.chabelabela.worldengine.air.Room;
import io.github.chabelabela.worldengine.air.SpaceSuit;
import io.github.chabelabela.worldengine.content.LifeSupportBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.gametest.OrbitGameTests.Day;
import io.github.chabelabela.worldengine.gametest.RideGameTests.Deck;
import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.CircularOrbit;
import io.github.chabelabela.worldengine.ship.ShipRules;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** The moon as a place (M5g): its weak gravity, no air, and what holds air. */
public class MoonGameTests {
    private static final int MOON_X = Planets.MOON.layout().faceOriginX(PlanetFace.E1) + 1_000;
    private static final int MOON_Z = Planets.MOON.layout().faceOriginZ(PlanetFace.E1) + 1_000;
    /** What things weigh on the moon, in times of what they do at home. */
    private static final double SIXTH = 1.62 / 9.81;

    /** Each test has a place on the moon of its own. */
    private static BlockPos place(ServerLevel level, int n) {
        BlockPos at = new BlockPos(MOON_X + 96 * n, 200, MOON_Z);
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                level.getChunk((at.getX() >> 4) + x, (at.getZ() >> 4) + z);
            }
        }
        return at;
    }

    private static Pig pig(ServerLevel level, Vec3 at) {
        Pig pig = EntityTypes.PIG.create(level, EntitySpawnReason.COMMAND);
        pig.setPos(at);
        pig.setOldPosAndRot();
        pig.removeFreeWill();
        level.addFreshEntity(pig);
        return pig;
    }

    @GameTest
    public void everythingFallsSixTimesAsSlowly(GameTestHelper helper) throws Exception {
        ServerLevel level = helper.getLevel();
        Vec3 at = Vec3.atCenterOf(place(level, 0)).add(0, 60, 0);
        List<Entity> all = List.of(pig(level, at),
                new ItemEntity(level, at.x + 2, at.y, at.z, new ItemStack(Items.DIAMOND), 0, 0, 0),
                new PrimedTnt(level, at.x + 4, at.y, at.z, null),
                new Arrow(level, at.x + 6, at.y, at.z, new ItemStack(Items.ARROW), null));
        try (AutoCloseable universe = UniverseTime.forTest(level)) {
            for (Entity entity : all) {
                double home = entity.getGravity() / SIXTH;
                entity.setDeltaMovement(Vec3.ZERO);
                double y = entity.getY();
                for (int t = 0; t < 10; t++) {
                    level.tickNonPassenger(entity);
                }
                // Ten ticks from rest: 55 times a tick's gain in speed, but for the drag, or 45 for what moves first.
                double fallen = (y - entity.getY()) / (home * SIXTH);
                helper.assertTrue(fallen > 40 && fallen < 56, entity + " fell " + (y - entity.getY()));
            }
            Pig pig = (Pig) all.getFirst();
            helper.assertTrue(Math.abs(pig.getGravity() - 0.08 * SIXTH) < 1e-9, "a sixth: " + pig.getGravity());
            pig.setPos(at.x, at.y, at.z - 100_000 + 32_768);
            helper.assertTrue(pig.getGravity() == 0.08, "as ever off the moon");
            pig.setPos(0.5, 200, 0.5);
            helper.assertTrue(pig.getGravity() == 0.08, "as ever at home");
        } finally {
            all.forEach(Entity::discard);
        }
        FallingBlockEntity sand = FallingBlockEntity.fall(level, BlockPos.containing(at),
                Blocks.SAND.defaultBlockState());
        helper.assertTrue(sand.getGravity() == 0.04, "in a level that isn't the universe, as ever");
        sand.discard();
        helper.succeed();
    }

    @GameTest
    public void oneFallsSoftlyThere(GameTestHelper helper) throws Exception {
        ServerLevel level = helper.getLevel();
        Vec3 at = Vec3.atCenterOf(place(level, 1));
        Pig pig = pig(level, at);
        try (AutoCloseable universe = UniverseTime.forTest(level)) {
            helper.assertTrue(!pig.causeFallDamage(17, 1, level.damageSources().fall()), "17 blocks do no harm");
            helper.assertTrue(pig.getHealth() == pig.getMaxHealth(), "none");
            helper.assertTrue(pig.causeFallDamage(30, 1, level.damageSources().fall()), "30 blocks do");
            float left = pig.getHealth();
            helper.assertTrue(left == pig.getMaxHealth() - 1, "as five at home: " + left);
        } finally {
            pig.discard();
        }
        helper.succeed();
    }

    /**
     * A ladder up to a door, as on the rocket that comes with the mod. The way up mustn't carry whoever climbs over its
     * top against the lintel, back down onto the ladder, and so on.
     */
    @GameTest
    public void aLadderLeadsInAtADoor(GameTestHelper helper) throws Exception {
        ServerLevel level = helper.getLevel();
        BlockPos sill = place(level, 9);
        for (BlockPos pos : BlockPos.betweenClosed(sill.offset(-3, -8, -1), sill.offset(0, 4, 1))) {
            boolean in = pos.getZ() == sill.getZ() && (pos.getY() == sill.getY() + 1 || pos.getY() == sill.getY() + 2);
            level.setBlock(pos, (in ? Blocks.AIR : Blocks.IRON_BLOCK).defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        for (int y = -8; y <= 0; y++) {
            level.setBlock(sill.offset(1, y, 0), Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING,
                    Direction.EAST), Block.UPDATE_CLIENTS);
        }
        ServerPlayer player = RideGameTests.player(helper, Vec3.atCenterOf(sill));
        try (AutoCloseable universe = UniverseTime.forTest(level)) {
            for (int i = 0; i < 20; i++) {
                player.setPos(sill.getX() + 1.5, sill.getY() - 3 + i / 100.0, sill.getZ() + 0.5);
                player.setDeltaMovement(Vec3.ZERO);
                player.setYRot(90);
                player.setSpeed(0.1F);
                double top = 0;
                int t = 0;
                for (; player.getX() > sill.getX() + 0.5; t++) {
                    helper.assertTrue(t < 60, "in at the door, from " + i + ": at " + player.position().subtract(
                            Vec3.atLowerCornerOf(sill)));
                    player.travel(new Vec3(0, 0, 1));
                    top = Math.max(top, player.getY() - sill.getY() - 1);
                }
                helper.assertTrue(top < 0.2, "no higher than the lintel lets one, from " + i + ": " + top);
            }
        } finally {
            FlightGameTests.leave(player);
        }
        helper.succeed();
    }

    /** A closed box of iron with a room of {@code wide}³ in it, whose lowest corner is {@code inside}. */
    private static void box(ServerLevel level, BlockPos inside, int wide) {
        for (BlockPos pos : BlockPos.betweenClosed(inside.offset(-1, -1, -1), inside.offset(wide, wide, wide))) {
            boolean wall = pos.getX() < inside.getX() || pos.getX() >= inside.getX() + wide
                    || pos.getY() < inside.getY() || pos.getY() >= inside.getY() + wide
                    || pos.getZ() < inside.getZ() || pos.getZ() >= inside.getZ() + wide;
            level.setBlock(pos, (wall ? Blocks.IRON_BLOCK : Blocks.AIR).defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static LifeSupportEntity machine(ServerLevel level, BlockPos at, Direction towards) {
        level.setBlock(at, WorldEngineBlocks.lifeSupport().defaultBlockState()
                .setValue(LifeSupportBlock.FACING, towards), Block.UPDATE_CLIENTS);
        return (LifeSupportEntity) level.getBlockEntity(at);
    }

    @GameTest
    public void aRoomHoldsAirUntilSomethingIsOpen(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos in = place(level, 2);
        box(level, in, 4);
        LifeSupportEntity machine = machine(level, in.offset(-1, 1, 1), Direction.EAST);
        Room room = machine.look(level);
        helper.assertTrue(!room.open() && room.blocks().size() == 64, "whole: " + room);
        helper.assertTrue(level.getBlockState(machine.getBlockPos()).getValue(LifeSupportBlock.LIT), "lit");
        helper.assertTrue(room.has(in) && room.has(in.offset(3, 3, 3)) && !room.has(in.offset(4, 0, 0)), "in it");

        // Windows and doors.
        BlockPos hole = in.offset(4, 0, 1);
        level.setBlock(hole, Blocks.GLASS.defaultBlockState(), Block.UPDATE_CLIENTS);
        helper.assertTrue(!machine.look(level).open(), "a window");
        level.setBlock(hole, Blocks.GLASS_PANE.defaultBlockState(), Block.UPDATE_CLIENTS);
        helper.assertTrue(machine.look(level).open(), "a pane leaves gaps");
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            for (boolean open : new boolean[] {false, true}) {
                BlockState door = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing)
                        .setValue(DoorBlock.OPEN, open);
                level.setBlock(hole, door, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                level.setBlock(hole.above(), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER),
                        Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                // Set across the wall it closes the way when shut; set along it, when open.
                boolean shut = facing.getAxis() == Direction.Axis.X != open;
                room = machine.look(level);
                helper.assertTrue(room.open() != shut, "a door to the " + facing + (open ? ", open" : ", shut")
                        + ": " + room.blocks().size());
            }
        }
        helper.assertTrue(room.way().getFirst().equals(in.offset(0, 1, 1)), "the way begins at the machine");
        helper.assertTrue(room.way().contains(hole) || room.way().contains(hole.above()), "and leads out by the door: "
                + room.way());
        helper.assertTrue(!level.getBlockState(machine.getBlockPos()).getValue(LifeSupportBlock.LIT), "dark");
        level.setBlock(hole, Blocks.IRON_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(hole.above(), WorldEngineBlocks.airframeStairs().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST), Block.UPDATE_CLIENTS);
        helper.assertTrue(!machine.look(level).open(), "stairs with their back to the outside");
        level.setBlock(hole.above(), WorldEngineBlocks.airframeStairs().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH), Block.UPDATE_CLIENTS);
        helper.assertTrue(machine.look(level).open(), "stairs on their side");
        level.setBlock(hole.above(), Blocks.IRON_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(in.offset(0, 1, 1), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        room = machine.look(level);
        helper.assertTrue(!room.open() && room.blocks().isEmpty(), "blocked");
        level.removeBlock(machine.getBlockPos(), false);
        helper.succeed();
    }

    /** A hall may be too large for one, and then have two. */
    @GameTest
    public void twoFillMore(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos in = place(level, 3);
        box(level, in, 18);
        LifeSupportEntity one = machine(level, in.offset(-1, 1, 1), Direction.EAST);
        long began = System.nanoTime();
        helper.assertTrue(one.look(level).open(), "5,832 blocks are too many");
        double ms = (System.nanoTime() - began) / 1e6;
        LifeSupportEntity two = machine(level, in.offset(18, 1, 1), Direction.WEST);
        for (int n = 0; n < 20; n++) {
            began = System.nanoTime();
            helper.assertTrue(!one.look(level).open() && one.room().blocks().size() == 5_832, "but not for two");
            ms = Math.min(ms, (System.nanoTime() - began) / 1e6);
        }
        helper.assertTrue(!two.look(level).open(), "nor for the other");
        System.out.printf("a room of 5,832 blocks takes %.2f ms%n", ms);
        helper.assertTrue(ms < 5, "it takes " + ms + " ms");
        level.removeBlock(one.getBlockPos(), false);
        helper.assertTrue(two.look(level).open(), "one alone again");
        level.removeBlock(two.getBlockPos(), false);
        helper.succeed();
    }

    /** {@code entity} breathes for {@code ticks}, as it does each tick, but isn't moved. */
    private static void breathe(ServerLevel level, LivingEntity entity, int ticks) {
        for (int t = 0; t < ticks; t++) {
            entity.baseTick();
        }
    }

    @GameTest
    public void whoIsOutsideRunsOutOfAir(GameTestHelper helper) throws Exception {
        ServerLevel level = helper.getLevel();
        BlockPos in = place(level, 4);
        box(level, in, 4);
        LifeSupportEntity machine = machine(level, in.offset(-1, 1, 1), Direction.EAST);
        machine.look(level);
        Pig outside = pig(level, Vec3.atBottomCenterOf(in.offset(8, 0, 0)));
        Pig inside = pig(level, Vec3.atBottomCenterOf(in.offset(2, 0, 2)));
        LivingEntity zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
        zombie.setPos(Vec3.atBottomCenterOf(in.offset(8, 0, 2)));
        try (AutoCloseable universe = UniverseTime.forTest(level)) {
            helper.assertTrue(!Air.outside(level, outside.position()) && !Air.at(level, outside.getEyePosition())
                    && Air.at(level, inside.getEyePosition()), "where there is air");
            breathe(level, outside, 300);
            helper.assertTrue(outside.getAirSupply() <= 0 && outside.getHealth() == outside.getMaxHealth(),
                    "it holds its breath: " + outside.getAirSupply());
            breathe(level, outside, 30);
            helper.assertTrue(outside.getHealth() == outside.getMaxHealth() - 2, "that hurts: " + outside.getHealth());
            helper.assertTrue(outside.getLastDamageSource().is(Breath.VACUUM), "" + outside.getLastDamageSource());
            helper.assertTrue(outside.getLastDamageSource().getLocalizedDeathMessage(outside) != null, "a message");
            outside.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING, 1_000));
            breathe(level, outside, 25);
            helper.assertTrue(outside.getHealth() == outside.getMaxHealth() - 4, "no potion helps");
            breathe(level, inside, 400);
            helper.assertTrue(inside.getAirSupply() == inside.getMaxAirSupply(), "inside there is air");
            breathe(level, zombie, 400);
            helper.assertTrue(zombie.getHealth() == zombie.getMaxHealth(), "the dead don't breathe");
            outside.setPos(inside.position());
            breathe(level, outside, 100);
            helper.assertTrue(outside.getAirSupply() == outside.getMaxAirSupply(), "it gets its breath back");

            level.setBlock(in.offset(4, 1, 1), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            machine.look(level);
            breathe(level, inside, 50);
            helper.assertTrue(inside.getAirSupply() == inside.getMaxAirSupply() - 50, "a hole lets it all out: "
                    + inside.getAirSupply());
            level.getGameRules().set(ShipRules.VACUUM, false, level.getServer());
            breathe(level, inside, 50);
            helper.assertTrue(inside.getAirSupply() == inside.getMaxAirSupply(), "it can be turned off");
        } finally {
            level.getGameRules().set(ShipRules.VACUUM, true, level.getServer());
            outside.discard();
            inside.discard();
            level.removeBlock(machine.getBlockPos(), false);
        }
        breathe(level, inside, 5);
        helper.assertTrue(Air.outside(level, new Vec3(MOON_X, 100, MOON_Z)), "other levels have air everywhere");
        helper.succeed();
    }

    @GameTest
    public void homeHasAirUpToWhereItIsThin(GameTestHelper helper) throws Exception {
        ServerLevel level = helper.getLevel();
        try (AutoCloseable universe = UniverseTime.forTest(level)) {
            helper.assertTrue(Air.outside(level, new Vec3(0, 63, 0)) && Air.outside(level, new Vec3(0, -300, 0))
                    && Air.outside(level, new Vec3(0, 63 + 890, 0)), "breathable");
            helper.assertTrue(!Air.outside(level, new Vec3(0, 63 + 910, 0)), "too thin");
        }
        helper.succeed();
    }

    private static void dress(ServerPlayer player) {
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(SpaceSuit.piece(ArmorType.HELMET)));
        player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(SpaceSuit.piece(ArmorType.CHESTPLATE)));
        player.setItemSlot(EquipmentSlot.LEGS, new ItemStack(SpaceSuit.piece(ArmorType.LEGGINGS)));
        player.setItemSlot(EquipmentSlot.FEET, new ItemStack(SpaceSuit.piece(ArmorType.BOOTS)));
    }

    @GameTest
    public void aWholeSuitHasAirOfItsOwn(GameTestHelper helper) throws Exception {
        ServerLevel level = helper.getLevel();
        BlockPos in = place(level, 6);
        ServerPlayer player = RideGameTests.player(helper, Vec3.atBottomCenterOf(in));
        try (AutoCloseable universe = UniverseTime.forTest(level)) {
            dress(player);
            helper.assertTrue(SpaceSuit.whole(player), "dressed");
            ItemStack tank = SpaceSuit.tank(player);
            helper.assertTrue(SpaceSuit.air(tank) == SpaceSuit.AIR && !tank.isBarVisible(), "full");
            // Time stands still within a test: its air is counted in this tick if at all.
            int step = step(level, player);
            helper.assertTrue(step == 20, "a second a second: " + step);
            helper.assertTrue(player.getAirSupply() == player.getMaxAirSupply(), "they breathe");
            helper.assertTrue(tank.isBarVisible() && tank.getBarWidth() == 13, "nearly full");
            ItemStack helmet = player.getItemBySlot(EquipmentSlot.HEAD);
            player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            breathe(level, player, 10);
            helper.assertTrue(player.getAirSupply() == player.getMaxAirSupply() - 10, "not without the helmet: "
                    + player.getAirSupply());
            player.setItemSlot(EquipmentSlot.HEAD, helmet);
            for (int n = 0; SpaceSuit.air(tank) > 0 && n < 2_000; n++) {
                step(level, player);
            }
            helper.assertTrue(SpaceSuit.air(tank) == 0, "it runs out");
            player.setAirSupply(player.getMaxAirSupply());
            breathe(level, player, 10);
            helper.assertTrue(player.getAirSupply() == player.getMaxAirSupply() - 10, "and then?");

            // At home it fills up again.
            player.setPos(0.5, 200, 0.5);
            helper.assertTrue(-step(level, player) == 600, "in half a minute");
            helper.assertTrue(SpaceSuit.time(SpaceSuit.AIR).equals("15:00") && SpaceSuit.time(601).equals("0:31")
                    && SpaceSuit.time(0).equals("0:00"), "minutes and seconds");
            player.getAbilities().invulnerable = true;
            player.setPos(Vec3.atBottomCenterOf(in));
            SpaceSuit.fill(tank);
            player.setAirSupply(player.getMaxAirSupply());
            helper.assertTrue(step(level, player) == 0 && player.getAirSupply() == player.getMaxAirSupply(),
                    "who can't be hurt uses none");
        } finally {
            FlightGameTests.leave(player);
        }
        helper.succeed();
    }

    /** {@code player}'s suit's air is counted once; returns how much less it is. */
    private static int step(ServerLevel level, ServerPlayer player) {
        int before = SpaceSuit.air(SpaceSuit.tank(player));
        for (int id = 0; id < 20; id++) {
            Breath.count(player, level, id);
        }
        return before - SpaceSuit.air(SpaceSuit.tank(player));
    }

    /** A cabin on the deck holds air wherever the ship is: about home, far up, about the moon and down there. */
    @GameTest
    public void aCabinHoldsAirAboard(GameTestHelper helper) throws Exception {
        Day day = new Day();
        ServerLevel level = helper.getLevel();
        try (Deck deck = OrbitGameTests.deck(helper, day, false); AutoCloseable universe = UniverseTime.forTest(level)) {
            BlockPos anchor = deck.ship.anchor();
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    level.getChunk((anchor.getX() >> 4) + x, (anchor.getZ() >> 4) + z);
                }
            }
            box(level, anchor.offset(-2, 0, -2), 2);
            LifeSupportEntity machine = machine(level, anchor.offset(-3, 1, -2), Direction.EAST);
            OrbitGameTests.tick(deck, day, 2);
            helper.assertTrue(!machine.look(level).open() && machine.room().blocks().size() == 8, "a cabin");
            Vec3 inside = new Vec3(-1, 0.5, -1);
            Vec3 on = new Vec3(1.5, 0.5, 1.5);
            for (double[] at : new double[][] {{OrbitGameTests.X, 1_000, OrbitGameTests.Z, 0},
                {MOON_X, 300, MOON_Z, 0.4}}) {
                OrbitGameTests.put(deck, at[0], at[1], at[2], RideGameTests.roll(at[3]), Vec3.ZERO, 0);
                helper.assertTrue(Air.at(level, deck.at(inside.x, inside.y, inside.z)), "in the cabin at " + at[1]);
                helper.assertTrue(!Air.at(level, deck.at(on.x, on.y, on.z)), "on the deck at " + at[1]);
            }
            helper.assertTrue(deck.host.putInOrbit(deck.ship.id(), 1,
                    CircularOrbit.of(deck.host, deck.ship, 1, 2_000)), "up");
            OrbitGameTests.tick(deck, day, 2);
            helper.assertTrue(Air.at(level, deck.at(inside.x, inside.y, inside.z)), "in the cabin in space");
            helper.assertTrue(!Air.at(level, deck.at(on.x, on.y, on.z)), "in space");
            // Someone shoots a hole into it.
            level.setBlock(anchor.offset(0, 1, -1), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            machine.look(level);
            helper.assertTrue(!Air.at(level, deck.at(inside.x, inside.y, inside.z)), "not with a hole");
        }
        helper.succeed();
    }

    /** Aboard a ship that stands on the moon one weighs what one does beside it, or what the ship gives one. */
    @GameTest
    public void aShipOnTheMoonGivesNoWeightOfItsOwn(GameTestHelper helper) throws Exception {
        Day day = new Day();
        ServerLevel level = helper.getLevel();
        try (Deck deck = OrbitGameTests.deck(helper, day, false); AutoCloseable universe = UniverseTime.forTest(level)) {
            BlockPos floor = place(level, 8);
            for (BlockPos pos : BlockPos.betweenClosed(floor.offset(-6, 0, -6), floor.offset(6, 0, 6))) {
                level.setBlock(pos, WorldEngineBlocks.moonRock().defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            OrbitGameTests.put(deck, floor.getX(), floor.getY() + 3, floor.getZ(), RideGameTests.roll(0), Vec3.ZERO, 0);
            OrbitGameTests.tick(deck, day, 80);
            helper.assertTrue(Math.abs(deck.ship.motion().vy()) < 0.01 && deck.ship.motion().y() > floor.getY(),
                    "it lies on the moon: " + deck.ship.motion());
            Pig pig = deck.pig(deck.at(-1.5, 0.1, -1.5));
            try {
                OrbitGameTests.tick(deck, day, 30, pig);
                double share = pig.getGravity() / 0.08;
                helper.assertTrue(Math.abs(share - SIXTH) < 1e-6 && pig.onGround(), "a sixth: " + share);
                WeightGameTests.put(deck, 2, -2, 2, WorldEngineBlocks.artificialGravity().defaultBlockState());
                WeightGameTests.put(deck, 2, -3, 2, Blocks.REDSTONE_BLOCK.defaultBlockState());
                OrbitGameTests.tick(deck, day, 40, pig);
                helper.assertTrue(pig.getGravity() == 0.08, "all of it: " + pig.getGravity());
            } finally {
                pig.discard();
            }
        }
        helper.succeed();
    }

    /** Rain stops at every block of ours, water flows round it, and mobs are put on top of it, as with vanilla's. */
    @GameTest
    public void ourBlocksAreInTheWay(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(new BlockPos(3, 3, 3)).atY(300); // with nothing above
        int count = 0;
        for (Block block : BuiltInRegistries.BLOCK) {
            if (!BuiltInRegistries.BLOCK.getKey(block).getNamespace().equals("worldengine")) {
                continue;
            }
            count++;
            level.setBlock(at, block.defaultBlockState(), Block.UPDATE_CLIENTS);
            helper.assertTrue(level.getHeight(Heightmap.Types.MOTION_BLOCKING, at.getX(), at.getZ()) == at.getY() + 1,
                    "rain stops at " + block + ", not at "
                            + level.getHeight(Heightmap.Types.MOTION_BLOCKING, at.getX(), at.getZ()));
            helper.assertTrue(block.defaultBlockState().is(BlockTags.BLOCKS_FLUID_FLOW), "water stops at " + block);
            level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        helper.assertTrue(count >= 28, "all of them: " + count);
        helper.succeed();
    }

    @GameTest
    public void theNewBlocksAreWhatTheySeem(GameTestHelper helper) {
        for (Block block : new Block[] {WorldEngineBlocks.regolith(), WorldEngineBlocks.darkRegolith(),
            WorldEngineBlocks.moonRock(), WorldEngineBlocks.lifeSupport()}) {
            helper.assertTrue(block.asItem() != Items.AIR, block + " can be carried");
            List<ItemStack> drops = Block.getDrops(block.defaultBlockState(), helper.getLevel(), BlockPos.ZERO, null,
                    null, new ItemStack(Items.IRON_PICKAXE));
            helper.assertTrue(drops.size() == 1 && drops.getFirst().is(block.asItem()), block + " drops " + drops);
        }
        helper.assertTrue(new ItemStack(Items.IRON_SHOVEL).getDestroySpeed(
                WorldEngineBlocks.regolith().defaultBlockState()) > 1, "one digs regolith with a shovel");
        helper.succeed();
    }
}
