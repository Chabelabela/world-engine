package io.github.chabelabela.worldengine.gametest;

import io.github.chabelabela.worldengine.content.ArtificialGravityBlock;
import io.github.chabelabela.worldengine.content.ThrusterBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.gametest.OrbitGameTests.Day;
import io.github.chabelabela.worldengine.gametest.RideGameTests.Deck;
import io.github.chabelabela.worldengine.ship.CircularOrbit;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.Weight;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** What those aboard a ship in orbit weigh, and how they get about without any weight (M3c). */
public class WeightGameTests {
    /** A ship that coasts in orbit, with its plot loaded. */
    static Deck inOrbit(GameTestHelper helper, Day day) {
        Deck deck = OrbitGameTests.deck(helper, day, false);
        BlockPos anchor = deck.ship.anchor();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                deck.level.getChunk((anchor.getX() >> 4) + x, (anchor.getZ() >> 4) + z);
            }
        }
        helper.assertTrue(deck.host.putInOrbit(deck.ship.id(), 0, CircularOrbit.of(deck.host, deck.ship, 0, 3_000)),
                "in orbit");
        OrbitGameTests.tick(deck, day, 2);
        return deck;
    }

    /** Puts a block into the ship where it is now. */
    static void put(Deck deck, int x, int y, int z, BlockState state) {
        deck.level.setBlock(deck.ship.anchor().offset(x, y, z), state, Block.UPDATE_ALL);
    }

    private static ItemEntity item(Deck deck, Vec3 at) {
        ItemEntity item = new ItemEntity(deck.level, at.x, at.y, at.z, new ItemStack(Items.DIAMOND), 0, 0, 0);
        deck.level.addFreshEntity(item);
        return item;
    }

    @GameTest
    public void everythingFloatsUntilThereIsGravity(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = inOrbit(helper, day)) {
            Pig pig = deck.pig(deck.at(-1.5, 1.5, -1.5));
            ItemEntity item = item(deck, deck.at(1.5, 1, 1.5));
            ItemEntity outside = item(deck, deck.at(1.5, -8, 1.5));
            Entity[] all = {pig, item, outside};
            try {
                OrbitGameTests.tick(deck, day, 40, all);
                deck.near(deck.place(pig), new Vec3(-1.5, 1.5, -1.5), 1e-6, "the mob floats");
                deck.near(deck.place(item), new Vec3(1.5, 1, 1.5), 1e-6, "the item floats");
                helper.assertTrue(pig.getGravity() == 0 && item.getGravity() == 0, "they weigh nothing");
                helper.assertTrue(deck.ship.weight() == 0, "nor will they when the ship comes down");

                put(deck, 2, -2, 2, WorldEngineBlocks.artificialGravity().defaultBlockState());
                OrbitGameTests.tick(deck, day, 5, all);
                deck.near(deck.place(pig), new Vec3(-1.5, 1.5, -1.5), 1e-6, "not without a signal");
                put(deck, 2, -3, 2, Blocks.REDSTONE_BLOCK.defaultBlockState());
                OrbitGameTests.tick(deck, day, 25, all);
                helper.assertTrue(deck.ship.parts().gravity(), "the signal turns it on");
                helper.assertTrue(pig.onGround() && item.onGround(), "they have come down: " + deck.place(pig) + ", "
                        + deck.place(item));
                deck.near(deck.place(pig), new Vec3(-1.5, 0, -1.5), 0.05, "straight down");
                deck.near(deck.place(outside), new Vec3(1.5, -8, 1.5), 1e-6, "what is far outside still floats");

                put(deck, 2, -3, 2, Blocks.AIR.defaultBlockState());
                OrbitGameTests.tick(deck, day, 3, all);
                pig.setDeltaMovement(0, 0.1, 0);
                OrbitGameTests.tick(deck, day, 5, all);
                helper.assertTrue(deck.place(pig).y > 0.3, "it floats off again: " + deck.place(pig));
            } finally {
                for (Entity entity : all) {
                    entity.discard();
                }
            }
        }
        helper.succeed();
    }

    /** While the engines push the ship, whoever floats in it falls behind; with gravity on, nobody notices. */
    @GameTest
    public void enginesPullThoseWhoFloat(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = inOrbit(helper, day)) {
            put(deck, 0, -2, 1, WorldEngineBlocks.endlessTank().defaultBlockState());
            put(deck, 0, -2, 0, WorldEngineBlocks.thruster().defaultBlockState().setValue(ThrusterBlock.FACING,
                    Direction.NORTH));
            OrbitGameTests.tick(deck, day, 2);
            Pig pig = deck.pig(deck.at(-1.5, 1, -1.5));
            try {
                put(deck, 1, -2, 0, Blocks.REDSTONE_BLOCK.defaultBlockState());
                OrbitGameTests.tick(deck, day, 1, pig);
                // The ship is pushed south, so they fall north, at so many times their usual weight.
                double pull = FlightGameTests.push(1) / deck.ship.mass().mass() / 9.81;
                deck.near(deck.ship.pull().aft(), new Vec3(0, 0, -pull), 1e-6, "behind the ship");
                Vec3 before = pig.getDeltaMovement();
                OrbitGameTests.tick(deck, day, 1, pig);
                double faster = pig.getDeltaMovement().subtract(before).z;
                helper.assertTrue(Math.abs(faster + 0.08 * pull) < 0.02 * pull, "the mob falls behind: " + faster);

                put(deck, 2, -2, 0, WorldEngineBlocks.artificialGravity().defaultBlockState()
                        .setValue(ArtificialGravityBlock.POWERED, true)); // it is by the redstone
                OrbitGameTests.tick(deck, day, 1, pig);
                pig.setPos(deck.at(-1.5, 0.5, -1.5));
                pig.setDeltaMovement(Vec3.ZERO);
                OrbitGameTests.tick(deck, day, 20, pig);
                helper.assertTrue(pig.onGround(), "it stands");
                deck.near(deck.place(pig), new Vec3(-1.5, 0, -1.5), 0.05, "where it came down");
            } finally {
                pig.discard();
            }
        }
        helper.succeed();
    }

    /** The ship is 900 m up over the home planet, and as fast as {@code v} from now on, with everyone aboard. */
    private static void high(Deck deck, Vec3 v) {
        OrbitGameTests.put(deck, OrbitGameTests.X, 900, OrbitGameTests.Z, new double[] {0, 0, 0, 1}, v, 0);
    }

    /** Everything comes aboard the ship and stands; then it is held up high. */
    private static void board(Deck deck, Day day, Entity... entities) {
        for (int t = 0; t < 40; t++) {
            if (t < 20) {
                deck.motion(null, 0, 0, 0, 0);
            } else {
                high(deck, Vec3.ZERO);
            }
            OrbitGameTests.tick(deck, day, 1, entities);
        }
    }

    /** Below orbits too, whoever is in a ship that falls freely falls with it, and so floats in it. */
    @GameTest
    public void whoFallsWithTheirShipFloats(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = OrbitGameTests.deck(helper, day, false)) {
            FlightGameTests.rocket(deck);
            Pig pig = deck.pig(deck.at(-1.5, 0.2, -1.5));
            ItemEntity item = item(deck, deck.at(1.5, 0.2, 1.5));
            ItemEntity outside = item(deck, deck.at(20, 0, 0));
            ServerPlayer player = FlightGameTests.aboard(deck, -1.5, 0, 1.5);
            Entity[] all = {pig, item, outside};
            try {
                board(deck, day, all);
                helper.assertTrue(deck.ship.weight() == 1 && pig.onGround() && item.onGround(), "held up, all stand: "
                        + deck.ship.weight());
                double usual = 0.08;
                helper.assertTrue(pig.getGravity() == usual && player.getGravity() == usual, "with all their weight");

                // Thrown up, then falling: that is the same to them.
                high(deck, new Vec3(30, 10, 0));
                OrbitGameTests.tick(deck, day, 10, all);
                helper.assertTrue(deck.ship.weight() == 0 && pig.getGravity() == 0 && item.getGravity() == 0
                        && player.getGravity() == 0, "nothing holds the ship up: " + deck.ship.weight());
                helper.assertTrue(outside.getGravity() > 0, "what isn't aboard falls as ever");
                helper.assertTrue(Weight.floats(player) && Weight.floats(pig), "they float");
                Vec3 place = deck.place(pig);
                Vec3 lies = deck.place(item);
                OrbitGameTests.tick(deck, day, 40, all);
                helper.assertTrue(deck.ship.motion().vy() < 0, "it comes down by now");
                deck.near(deck.place(pig), place, 1e-3, "the mob floats where it was");
                deck.near(deck.place(item), lies, 1e-3, "the item, too");
                pig.setDeltaMovement(0, 0.12, 0);
                item.setDeltaMovement(0, 0.02, 0);
                OrbitGameTests.tick(deck, day, 10, all);
                Vec3 up = deck.place(pig);
                helper.assertTrue(up.y > 0.4, "it floats off: " + up);
                helper.assertTrue(Riding.ship(pig) == deck.ship.id(), "but goes along with the ship");
                OrbitGameTests.tick(deck, day, 10, all);
                helper.assertTrue(deck.place(pig).y >= up.y && deck.place(item).y > 0.1, "and doesn't come down: "
                        + deck.place(pig) + ", " + deck.place(item));

                // Players push themselves along what is near them, and drift where nothing is.
                Vec3 pushed = move(player, 20, new Vec3(0, 0, 1), false);
                helper.assertTrue(pushed.length() > 0.18 && pushed.length() < 0.26, "as fast as walking: " + pushed);
                player.setPos(deck.at(-1.5, 2.5, -1.5));
                player.setDeltaMovement(0, -0.05, 0);
                Vec3 drift = move(player, 10, Vec3.ZERO, false);
                deck.near(drift, new Vec3(0, -0.05, 0), 1e-6, "they drift");
                helper.assertTrue(player.fallDistance == 0, "that isn't falling");

                // The engines hold the ship up again.
                deck.ship.setControls(1, true);
                OrbitGameTests.tick(deck, day, 40, all);
                double before = deck.ship.motion().vy();
                OrbitGameTests.tick(deck, day, 1, all);
                helper.assertTrue(deck.ship.motion().vy() - before > 0.2, "they push hard");
                helper.assertTrue(deck.ship.weight() == 1, "they never weigh more than usual: " + deck.ship.weight());
                helper.assertTrue(pig.onGround() && item.onGround(), "they have come down: " + deck.place(pig) + ", "
                        + deck.place(item));
                deck.near(deck.place(pig), new Vec3(up.x, 0, up.z), 0.05, "straight down");
            } finally {
                for (Entity entity : all) {
                    entity.discard();
                }
                FlightGameTests.leave(player);
            }
        }
        helper.succeed();
    }

    /** What holds the ship up only partly gives them as much of their weight; artificial gravity gives all of it. */
    @GameTest
    public void aShipThatIsHeldUpPartlyGivesPartOfTheirWeight(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = OrbitGameTests.deck(helper, day, false)) {
            FlightGameTests.rocket(deck);
            Pig pig = deck.pig(deck.at(-1.5, 0.2, 1.5));
            try {
                board(deck, day, pig);
                double most = deck.ship.parts().thrust(1, deck.ship.air().pressure()).y / deck.ship.mass().mass() / deck.ship.gravity();
                deck.ship.setControls((float) (0.5 / most), true);
                OrbitGameTests.tick(deck, day, 20, pig);
                double half = deck.ship.weight();
                helper.assertTrue(Math.abs(half - 0.5) < 0.06, "half of it: " + half);
                helper.assertTrue(Math.abs(pig.getGravity() - 0.08 * half) < 1e-9 && pig.onGround(), "it stands: "
                        + pig.getGravity() + ", " + deck.place(pig) + ", " + pig.getDeltaMovement());
                pig.setDeltaMovement(0, 0.42, 0);
                double top = 0;
                for (int t = 0; t < 60; t++) {
                    OrbitGameTests.tick(deck, day, 1, pig);
                    top = Math.max(top, deck.place(pig).y);
                }
                helper.assertTrue(top > 1.6 && top < 2.6, "it jumps twice as high: " + top);
                helper.assertTrue(pig.onGround(), "and comes down again");

                deck.ship.setControls(0, true);
                OrbitGameTests.tick(deck, day, 10, pig);
                helper.assertTrue(deck.ship.weight() == 0, "nothing: " + deck.ship.weight());
                put(deck, 2, -2, 2, WorldEngineBlocks.artificialGravity().defaultBlockState());
                put(deck, 2, -3, 2, Blocks.REDSTONE_BLOCK.defaultBlockState());
                OrbitGameTests.tick(deck, day, 10, pig);
                helper.assertTrue(deck.ship.parts().gravity() && deck.ship.weight() == 1, "all of it: "
                        + deck.ship.weight());
            } finally {
                pig.discard();
            }
        }
        helper.succeed();
    }

    /** Players' own clients move them; this is what those do. */
    @GameTest
    public void playersPushThemselvesAlong(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = inOrbit(helper, day)) {
            ServerPlayer player = RideGameTests.player(helper, deck.at(-2, 0.01, 0));
            try {
                Vec3 ahead = new Vec3(0, 0, 1);
                // Along the deck, south, about as fast as they walk; then they hold on and stop.
                Vec3 pushed = move(player, 20, ahead, false);
                helper.assertTrue(pushed.z > 0.18 && pushed.z < 0.26, "as fast as walking: " + pushed);
                player.setPos(deck.at(-2, 0.01, 0));
                move(player, 40, Vec3.ZERO, false);
                helper.assertTrue(player.getDeltaMovement().length() < 0.01, "they hold on");

                // Far from the ship there is nothing to hold on to: only little jets, and no way to stop but by those.
                player.setPos(deck.at(0, 20, 0));
                player.setDeltaMovement(Vec3.ZERO);
                Vec3 jets = move(player, 20, Vec3.ZERO, true);
                deck.near(jets, new Vec3(0, 0.2, 0), 0.01, "their jets push a little");
                Vec3 on = move(player, 40, Vec3.ZERO, false);
                deck.near(on, jets, 1e-6, "they drift on");
                helper.assertTrue(player.fallDistance == 0, "that isn't falling");
                Vec3 most = move(player, 60, Vec3.ZERO, true);
                helper.assertTrue(most.y < 0.41, "not too fast: " + most);

                // The line holds.
                for (int t = 0; t < 400; t++) {
                    move(player, 1, Vec3.ZERO, true);
                }
                double far = deck.place(player).y - deck.ship.box().maxY;
                helper.assertTrue(far > 55 && far < 63, "the line holds them: " + far);
                player.getAbilities().flying = true;
                player.setDeltaMovement(0, 2, 0);
                for (int t = 0; t < 40; t++) {
                    Weight.travel(player, Vec3.ZERO, false);
                    player.setPos(player.position().add(player.getDeltaMovement()));
                }
                far = deck.place(player).y - deck.ship.box().maxY;
                helper.assertTrue(far < 64, "also those who fly by themselves: " + far);
            } finally {
                FlightGameTests.leave(player);
            }
        }
        helper.succeed();
    }

    private static Vec3 move(ServerPlayer player, int ticks, Vec3 input, boolean jumping) {
        Vec3 fastest = Vec3.ZERO;
        for (int t = 0; t < ticks; t++) {
            Vec3 before = player.position();
            Weight.travel(player, input, jumping);
            fastest = player.position().subtract(before);
        }
        return fastest;
    }
}
