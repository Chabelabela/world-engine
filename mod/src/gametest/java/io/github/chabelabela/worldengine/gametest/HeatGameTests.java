package io.github.chabelabela.worldengine.gametest;

import io.github.chabelabela.worldengine.content.ParachuteBlock;
import io.github.chabelabela.worldengine.content.ParachuteBlock.Canopy;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.gametest.OrbitGameTests.Day;
import io.github.chabelabela.worldengine.gametest.RideGameTests.Deck;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.ship.BlockMatter;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.PilotKeys;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.fly.ShipFlight;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Ships that come home (M5d): what hot air does to them and to their crew, and parachutes. */
public class HeatGameTests {
    private static final double[] LEVEL = {0, 0, 0, 1};

    private static Vec3 velocity(ShipRecord ship) {
        ShipMotion m = ship.motion();
        return new Vec3(m.vx(), m.vy(), m.vz());
    }

    /** How many blocks there are of {@code block} in the ship, from {@code x} to 4 and as wide and high as its wall. */
    private static int count(Deck deck, Block block, int x) {
        int count = 0;
        for (int i = x; i <= 4; i++) {
            for (int y = -1; y <= 2; y++) {
                for (int z = -3; z <= 3; z++) {
                    count += deck.level.getBlockState(deck.ship.anchor().offset(i, y, z)).is(block) ? 1 : 0;
                }
            }
        }
        return count;
    }

    /** A wall of heat shield before the deck and its own wall. */
    private static void shield(Deck deck) {
        for (int y = -1; y <= 2; y++) {
            for (int z = -3; z <= 3; z++) {
                FlightGameTests.set(deck, 4, y, z, WorldEngineBlocks.heatShield().defaultBlockState());
            }
        }
    }

    private static void wheels(Deck deck) {
        for (int x = -2; x <= 1; x++) {
            FlightGameTests.set(deck, x, -2, 0, WorldEngineBlocks.reactionWheel().defaultBlockState());
        }
    }

    @GameTest
    public void blocksStandSoMuchHeat(GameTestHelper helper) {
        for (var limit : java.util.Map.of(Blocks.OAK_PLANKS, 620, Blocks.OAK_LEAVES, 500, Blocks.IRON_BLOCK, 1500,
                Blocks.GLASS, 1000, Blocks.STONE, 1400, Blocks.DIRT, 1300, WorldEngineBlocks.heatShield(), 3000,
                WorldEngineBlocks.airframe(), 1100).entrySet()) {
            double is = BlockMatter.limit(limit.getKey().defaultBlockState());
            helper.assertTrue(is == limit.getValue(), limit.getKey() + " stands " + is + " K");
        }
        helper.succeed();
    }

    @GameTest
    public void airBurnsWoodButNotAHeatShield(GameTestHelper helper) {
        Day day = new Day();
        for (boolean shielded : new boolean[] {false, true}) {
            try (Deck deck = OrbitGameTests.deck(helper, day, false)) {
                if (shielded) {
                    shield(deck);
                }
                wheels(deck);
                OrbitGameTests.tick(deck, day, 2);
                int wood = count(deck, Blocks.OAK_PLANKS, 3);
                helper.assertTrue(wood == 28, "the wall and the deck's edge: " + wood);
                OrbitGameTests.put(deck, OrbitGameTests.X, LevelShape.SEA_LEVEL + 700, OrbitGameTests.Z, LEVEL,
                        new Vec3(300, 0, 0), 0);
                double hottest = 0;
                double glow = 0;
                for (int t = 0; t < 110; t++) {
                    OrbitGameTests.tick(deck, day, 1);
                    hottest = Math.max(hottest, deck.ship.skin().hottest());
                    glow = Math.max(glow, ShipPayloads.Slipstream.of(deck.ship).glow());
                }
                int left = count(deck, Blocks.OAK_PLANKS, 3);
                if (shielded) {
                    helper.assertTrue(left == wood && count(deck, WorldEngineBlocks.heatShield(), 4) == 28,
                            "behind the shield nothing burns: " + left);
                    helper.assertTrue(hottest > 900 && hottest < 3000, "though it gets hot: " + hottest);
                    helper.assertTrue(glow > 100, "and the air glows: " + glow);
                } else {
                    helper.assertTrue(left < wood / 2, "the wall burns away: " + left + " of " + wood
                            + ", at " + hottest + " K, air " + deck.ship.air());
                    helper.assertTrue(deck.ship.blockCount() < 80, "and the ship is what is left: "
                            + deck.ship.blockCount());
                }
            }
        }
        helper.succeed();
    }

    @GameTest
    public void whoStandsOutInHotAirIsBurnt(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = OrbitGameTests.deck(helper, day, false)) {
            shield(deck);
            wheels(deck);
            OrbitGameTests.tick(deck, day, 2);
            Pig behind = deck.pig(deck.at(0.5, 0, 0.5));
            Pig onTop = deck.pig(deck.at(4.5, 3, 0.5));
            OrbitGameTests.tick(deck, day, 10, behind, onTop);
            helper.assertTrue(Riding.ship(behind) == deck.ship.id() && Riding.ship(onTop) == deck.ship.id(),
                    "both are aboard");
            float whole = behind.getHealth();
            // Fast, but not so fast that air burns.
            OrbitGameTests.put(deck, OrbitGameTests.X, LevelShape.SEA_LEVEL + 700, OrbitGameTests.Z, LEVEL,
                    new Vec3(80, 0, 0), 0);
            OrbitGameTests.tick(deck, day, 25, behind, onTop);
            helper.assertTrue(onTop.getHealth() == whole, "80 m/s is only windy: " + onTop.getHealth());
            OrbitGameTests.put(deck, OrbitGameTests.X, LevelShape.SEA_LEVEL + 700, OrbitGameTests.Z, LEVEL,
                    new Vec3(250, 0, 0), 0);
            OrbitGameTests.tick(deck, day, 25, behind, onTop);
            helper.assertTrue(onTop.getHealth() < whole, "250 m/s burns: " + onTop.getHealth());
            helper.assertTrue(behind.getHealth() == whole, "but not behind a wall: " + behind.getHealth());
            behind.discard();
            onTop.discard();
        }
        helper.succeed();
    }

    private static Canopy canopy(Deck deck, int x, int y, int z) {
        BlockState state = deck.level.getBlockState(deck.ship.anchor().offset(x, y, z));
        return state.getValue(ParachuteBlock.CANOPY);
    }

    @GameTest
    public void parachutesOpenOnceTheShipIsSlowEnough(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = OrbitGameTests.deck(helper, day, false)) {
            FlightGameTests.set(deck, 0, 0, -2, WorldEngineBlocks.controlSeat().defaultBlockState());
            FlightGameTests.set(deck, -2, 0, 0, WorldEngineBlocks.parachute().defaultBlockState());
            FlightGameTests.set(deck, 2, 0, 0, WorldEngineBlocks.parachute().defaultBlockState());
            for (int x = -3; x <= 3; x++) {
                for (int z = -3; z <= 3; z++) { // below, for the way down
                    FlightGameTests.set(deck, x, -2, z, WorldEngineBlocks.heatShield().defaultBlockState());
                }
            }
            OrbitGameTests.tick(deck, day, 2);
            ServerPlayer player = FlightGameTests.aboard(deck, 1.5, 0, -1.5);
            try {
                SeatEntity seat = FlightGameTests.sit(deck, player);
                OrbitGameTests.tick(deck, day, 1);
                helper.assertTrue(deck.ship.parts().parachutes(Canopy.PACKED) == 2, "two are aboard");
                OrbitGameTests.put(deck, OrbitGameTests.X, LevelShape.SEA_LEVEL + 1100, OrbitGameTests.Z, LEVEL,
                        new Vec3(0, -290, 0), 0);
                OrbitGameTests.tick(deck, day, 2);
                helper.assertTrue(canopy(deck, 2, 0, 0) == Canopy.PACKED, "they stay packed until they are wanted");
                seat.press(new PilotKeys(PilotKeys.STAGE));
                OrbitGameTests.tick(deck, day, 2);
                helper.assertTrue(canopy(deck, 2, 0, 0) == Canopy.READY && canopy(deck, -2, 0, 0) == Canopy.READY
                        && deck.ship.air().speed() > ShipFlight.OPENS_AT, "then they wait: " + canopy(deck, 2, 0, 0)
                        + " at " + deck.ship.air().speed());
                OrbitGameTests.tick(deck, day, 10);
                helper.assertTrue(canopy(deck, 2, 0, 0) == Canopy.READY, "for as long as it is too fast");
                OrbitGameTests.put(deck, OrbitGameTests.X, LevelShape.SEA_LEVEL + 1000, OrbitGameTests.Z, LEVEL,
                        new Vec3(0, -ShipFlight.OPENS_AT + 5, 0), 0);
                OrbitGameTests.tick(deck, day, 3);
                helper.assertTrue(canopy(deck, 2, 0, 0) == Canopy.OPEN && canopy(deck, -2, 0, 0) == Canopy.OPEN,
                        "they open once it is slow enough: " + deck.ship.air());
                OrbitGameTests.tick(deck, day, 150);
                double slow = -velocity(deck.ship).y;
                double mass = deck.ship.mass().mass();
                double fall = Math.sqrt(2 * mass * 9.81 / (2_000 * deck.ship.air().density()));
                helper.assertTrue(slow > 0.75 * fall && slow < 1.1 * fall, "and let it down: " + slow + " m/s, not "
                        + fall);
                // Its middle is right under them: the wall on one side makes it lean.
                Vec3 up = deck.ship.frame().turnToWorld(new Vec3(0, 1, 0));
                Vec3 hangs = deck.ship.frame().turnToWorld(new Vec3(0.5, 0.5, 0.5).subtract(new Vec3(
                        deck.ship.mass().cx(), deck.ship.mass().cy(), deck.ship.mass().cz())));
                helper.assertTrue(up.y > 0.7 && hangs.y > 0.9 * hangs.length(), "upright: " + up + ", " + hangs);
                ShipPayloads.Slipstream told = ShipPayloads.Slipstream.of(deck.ship);
                helper.assertTrue(told.speed() >= (int) slow && deck.ship.frame().turnToWorld(
                        Vec3.atLowerCornerOf(told.way())).y < -95, "all are told: " + told);
            } finally {
                FlightGameTests.leave(player);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void aSignalOpensAParachuteAndAHandPacksIt(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            FlightGameTests.set(deck, 1, 0, 0, WorldEngineBlocks.parachute().defaultBlockState());
            deck.tick(2);
            FlightGameTests.set(deck, 2, 0, 0, Blocks.REDSTONE_BLOCK.defaultBlockState());
            helper.assertTrue(canopy(deck, 1, 0, 0) == Canopy.READY, "it waits to open");
            deck.tick(20);
            helper.assertTrue(canopy(deck, 1, 0, 0) == Canopy.READY, "it needs air for that");
            ServerPlayer player = FlightGameTests.aboard(deck, 1.5, 0, 1.5);
            try {
                FlightGameTests.use(deck, player, 1, 0, 0);
                deck.tick(2);
                helper.assertTrue(canopy(deck, 1, 0, 0) == Canopy.PACKED
                        && deck.ship.parts().parachutes(Canopy.PACKED) == 1, "it is packed again, signal or not");
            } finally {
                FlightGameTests.leave(player);
            }
        }
        // On the ground there is nothing for it to hold.
        var pos = helper.absolutePos(new net.minecraft.core.BlockPos(2, 1, 2));
        helper.getLevel().setBlock(pos, WorldEngineBlocks.parachute().defaultBlockState(), Block.UPDATE_ALL);
        helper.getLevel().setBlock(pos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
        helper.assertTrue(helper.getLevel().getBlockState(pos).getValue(ParachuteBlock.CANOPY) == Canopy.PACKED,
                "not off a ship");
        helper.succeed();
    }
}
