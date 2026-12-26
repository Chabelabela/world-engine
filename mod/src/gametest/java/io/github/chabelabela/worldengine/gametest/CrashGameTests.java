package io.github.chabelabela.worldengine.gametest;

import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.gametest.FloatGameTests.Pool;
import io.github.chabelabela.worldengine.gametest.RideGameTests.Deck;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.BlockMatter;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.ShipRules;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Ships that break: in crashes, when they are pulled at too hard, and deep under water (M5e). */
public final class CrashGameTests {
    private static final int PLACE = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    /** Has the deck hit the stone below it at {@code speed}, flat, from just above it. */
    private static void crash(Deck deck, double speed) {
        RocketGameTests.lower(deck, 6);
        deck.tick(1);
        deck.motion(null, 0, -speed, 0, 0);
    }

    private static Vec3 velocity(ShipRecord ship) {
        ShipMotion m = ship.motion();
        return new Vec3(m.vx(), m.vy(), m.vz());
    }

    /** How many blocks of the deck itself are left, of its 49. */
    private static int floor(Deck deck) {
        int count = 0;
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                count += deck.level.getBlockState(deck.ship.anchor().offset(x, -1, z)).isAir() ? 0 : 1;
            }
        }
        return count;
    }

    private static int blocks(Deck deck) {
        return deck.host.ships().all().stream().mapToInt(ShipRecord::blockCount).sum();
    }

    @GameTest
    public void blocksHoldSoMuch(GameTestHelper helper) {
        for (var holds : Map.of(Blocks.OAK_PLANKS, 3.0, Blocks.OAK_LOG, 5.0, Blocks.IRON_BLOCK, 40.0, Blocks.STONE, 8.0,
                Blocks.GLASS, 4.0, Blocks.GOLD_BLOCK, 15.0, WorldEngineBlocks.shipCore(), 20.0, Blocks.DIRT, 0.5,
                Blocks.SNOW_BLOCK, 0.3).entrySet()) {
            double is = BlockMatter.strength(holds.getKey().defaultBlockState());
            helper.assertTrue(Math.abs(is - 1e6 * holds.getValue()) < 1, holds.getKey() + " holds " + is + " Pa");
        }
        helper.succeed();
    }

    /** A hard landing hurts nobody and breaks nothing; a crash takes the floor, and whoever isn't sat down feels it. */
    @GameTest
    public void crashesBreakShipsAndHurtThoseAboard(GameTestHelper helper) {
        for (double speed : new double[] {4, 18}) {
            try (Deck deck = RocketGameTests.overGround(helper)) {
                BlockPos under = BlockPos.containing(deck.at(0.5, -8.5, 0.5));
                FlightGameTests.set(deck, 0, 0, -2, WorldEngineBlocks.controlSeat().defaultBlockState());
                deck.tick(2);
                ServerPlayer pilot = FlightGameTests.aboard(deck, 1.5, 0, -1.5);
                try {
                    FlightGameTests.sit(deck, pilot);
                    Pig pig = deck.pig(deck.at(-1.5, 0, 1.5));
                    deck.tick(5, pig);
                    int count = blocks(deck);
                    float healthy = pig.getHealth();
                    crash(deck, speed);
                    deck.tick(40, pig);
                    float hurt = healthy - pig.getHealth();
                    float sat = pilot.getMaxHealth() - pilot.getHealth();
                    int left = blocks(deck);
                    String what = speed + " m/s: " + left + " of " + count + " blocks, " + floor(deck)
                            + " of the floor, " + hurt + " and " + sat + " half hearts";
                    if (speed < 6) {
                        helper.assertTrue(left == count && hurt == 0 && sat == 0, what);
                    } else {
                        helper.assertTrue(left < count - 5 && floor(deck) < 45 && left > count / 4, what);
                        helper.assertTrue(hurt >= 4 && sat > 0 && sat < hurt, what);
                        helper.assertTrue(deck.level.getEntitiesOfClass(ItemEntity.class, new AABB(under).inflate(12))
                                .size() < 8, "what is crushed is gone");
                    }
                    helper.assertTrue(velocity(deck.ship).length() < 1, "it lies still: " + deck.ship.motion());
                    pig.discard();
                } finally {
                    FlightGameTests.leave(pilot);
                }
                RocketGameTests.clear(deck, under);
                helper.assertTrue(deck.host.failure() == null, "physics runs: " + deck.host.failure());
            }
        }
        helper.succeed();
    }

    @GameTest
    public void nothingBreaksIfItNeedNot(GameTestHelper helper) {
        GameRules rules = helper.getLevel().getGameRules();
        rules.set(ShipRules.DAMAGE, false, null);
        try (Deck deck = RocketGameTests.overGround(helper)) {
            BlockPos under = BlockPos.containing(deck.at(0.5, -8.5, 0.5));
            Pig pig = deck.pig(deck.at(-1.5, 0, 1.5));
            deck.tick(3, pig);
            int count = blocks(deck);
            float healthy = pig.getHealth();
            crash(deck, 30);
            deck.tick(40, pig);
            helper.assertTrue(blocks(deck) == count && pig.getHealth() == healthy, "as it was: " + blocks(deck) + " of "
                    + count + ", " + pig.getHealth());
            pig.discard();
            RocketGameTests.clear(deck, under);
        } finally {
            rules.set(ShipRules.DAMAGE, true, null);
        }
        helper.succeed();
    }

    /** Two lumps of iron on one long beam, spun faster and faster: it tells, then it tears, and both fly on. */
    @GameTest
    public void aShipThatSpinsTooFastTears(GameTestHelper helper) {
        for (boolean threaded : new boolean[] {false, true}) {
            try (Deck deck = new Deck(helper, false, threaded)) {
                for (int x = -9; x <= 9; x++) {
                    if (Math.abs(x) > 3) {
                        FlightGameTests.set(deck, x, -1, 0, Blocks.OAK_PLANKS.defaultBlockState());
                    }
                    if (Math.abs(x) >= 8) {
                        for (int z = -1; z <= 1; z++) {
                            for (int y = -2; y <= 0; y++) {
                                if (y != -1 || z != 0) {
                                    FlightGameTests.set(deck, x, y, z, Blocks.IRON_BLOCK.defaultBlockState());
                                }
                            }
                        }
                    }
                }
                ShipSyncGameTests.Viewer viewer = new ShipSyncGameTests.Viewer(deck.level, deck.at(0, 1, 0));
                deck.viewers.add(viewer);
                wait(deck, threaded, 25);
                int count = blocks(deck);
                helper.assertTrue(told(viewer) == 0, "nothing pulls at it yet: " + told(viewer) + " %");
                // Some 130 t at 8.5 m from the middle, on a beam that holds 3 MN.
                deck.motion(null, 0, 0, 0, 1.35);
                wait(deck, threaded, 6);
                int strain = told(viewer);
                helper.assertTrue(strain >= 50 && strain < 100 && deck.host.ships().all().size() == 1,
                        "it creaks: " + strain + " %, " + deck.host.ships().all().size());
                deck.motion(null, 0, 0, 0, 2.2);
                wait(deck, threaded, 6);
                helper.assertTrue(deck.host.ships().all().size() >= 2, "it tears");
                int left = blocks(deck);
                helper.assertTrue(left > count - 14, "with hardly any loss: " + left + " of " + count);
                ShipRecord lump = deck.host.ships().all().stream().filter(s -> s != deck.ship).findFirst().orElseThrow();
                helper.assertTrue(velocity(lump).length() > 6, "it flies off: " + lump.motion());
                helper.assertTrue(deck.host.failure() == null, "physics runs: " + deck.host.failure());
            }
        }
        helper.succeed();
    }

    private static void wait(Deck deck, boolean threaded, int ticks) {
        for (int t = 0; t < ticks; t++) {
            deck.tick(1);
            if (threaded) {
                deck.host.settle();
            }
        }
    }

    /** What {@code viewer} was last told of the ship's strain, in percent. */
    private static int told(ShipSyncGameTests.Viewer viewer) {
        var told = viewer.received(ShipPayloads.Controls.class);
        return told.isEmpty() ? 0 : told.getLast().strain();
    }

    /** A box of planks and one of iron, 40 m down. */
    @GameTest
    public void theDeepCrushesHullsThatAreTooWeak(GameTestHelper helper) {
        try (Pool pool = new Pool(helper)) {
            int half = pool.half;
            for (BlockPos pos : BlockPos.betweenClosed(pool.at(-half - 1, 1, -half - 1), pool.at(half + 1, 40, half + 1))) {
                BlockPos from = pos.subtract(pool.middle);
                boolean inside = Math.abs(from.getX()) <= half && Math.abs(from.getZ()) <= half;
                pool.level.setBlock(pos, inside ? Blocks.WATER.defaultBlockState() : Blocks.GLASS.defaultBlockState(),
                        PLACE);
            }
            int floor = 2 - pool.deep; // the ground is glass, which must not become part of it
            for (Block walls : new Block[] {Blocks.IRON_BLOCK, Blocks.OAK_PLANKS}) {
                ShipRecord box = box(pool, floor, walls.defaultBlockState());
                pool.tick(10);
                int left = box.blockCount();
                if (walls == Blocks.IRON_BLOCK) {
                    helper.assertTrue(left == 98 && box.holds().isDry(), "iron holds: " + left + ", " + box.holds());
                    helper.assertTrue(box.strain() < 0.6, "easily: " + box.strain());
                } else {
                    helper.assertTrue(left < 98 && left > 60, "wood gives in: " + left);
                    helper.assertTrue(!box.holds().isDry(), "and the sea comes in: " + box.holds());
                }
                pool.host.remove(box.id());
                for (BlockPos pos : BlockPos.betweenClosed(pool.at(-2, floor, -2), pool.at(2, floor + 4, 2))) {
                    pool.level.setBlock(pos, Blocks.WATER.defaultBlockState(), PLACE);
                }
            }
            for (BlockPos pos : BlockPos.betweenClosed(pool.at(-half - 1, 1, -half - 1), pool.at(half + 1, 40, half + 1))) {
                pool.level.setBlock(pos, Blocks.AIR.defaultBlockState(), PLACE);
            }
        }
        helper.succeed();
    }

    /** A closed box, 5 wide, with 98 blocks of {@code walls} around 27 of air. */
    private static ShipRecord box(Pool pool, int floor, BlockState walls) {
        for (BlockPos pos : BlockPos.betweenClosed(pool.at(-2, floor, -2), pool.at(2, floor + 4, 2))) {
            BlockPos from = pos.subtract(pool.at(0, floor + 2, 0));
            boolean wall = Math.abs(from.getX()) == 2 || Math.abs(from.getY()) == 2 || Math.abs(from.getZ()) == 2;
            pool.level.setBlock(pos, wall ? walls : Blocks.AIR.defaultBlockState(), PLACE);
        }
        return pool.assemble(pool.at(0, floor, 0));
    }
}
