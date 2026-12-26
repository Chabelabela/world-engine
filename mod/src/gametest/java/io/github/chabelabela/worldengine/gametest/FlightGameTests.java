package io.github.chabelabela.worldengine.gametest;

import com.mojang.serialization.JsonOps;
import io.github.chabelabela.worldengine.content.ControlSeatBlock;
import io.github.chabelabela.worldengine.content.ThrusterBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.gametest.RideGameTests.Deck;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.PilotKeys;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.ride.HostRiders;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.github.chabelabela.worldengine.ship.sync.ShipSync;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Flying ships on a real server (M2e): on {@link RideGameTests}' decks, without gravity. */
public class FlightGameTests {
    private static final double TICK = 1 / 20.0;
    /** The feet of a player who sits on the cushion of the seat at (0, 0, -2). */
    private static final Vec3 SEATED = new Vec3(0.5, ControlSeatBlock.CUSHION - 0.6, -1.5);

    static void set(Deck deck, int x, int y, int z, BlockState state) {
        deck.level.setBlock(deck.ship.anchor().offset(x, y, z), state, Block.UPDATE_ALL);
    }

    static BlockState thruster(Direction nozzle) {
        return WorldEngineBlocks.thruster().defaultBlockState().setValue(ThrusterBlock.FACING, nozzle);
    }

    private static BlockState seat(Direction facing) {
        return WorldEngineBlocks.controlSeat().defaultBlockState().setValue(ControlSeatBlock.FACING, facing);
    }

    /** What {@code count} thrusters push with in a vacuum, in newtons. */
    static double push(int count) {
        return count * ShipParts.Engine.THRUSTER.push;
    }

    /**
     * A thruster under each corner, wheels under the middle, something to burn that never ends, and a seat that faces
     * north at (0, 0, -2).
     */
    static void rocket(Deck deck) {
        for (int[] at : new int[][] {{-3, -3}, {3, -3}, {-3, 3}, {3, 3}}) {
            set(deck, at[0], -2, at[1], thruster(Direction.DOWN));
        }
        for (int x = -1; x <= 1; x++) {
            set(deck, x, -2, 0, WorldEngineBlocks.reactionWheel().defaultBlockState());
        }
        set(deck, 0, -2, 1, WorldEngineBlocks.endlessTank().defaultBlockState());
        set(deck, 0, 0, -2, seat(Direction.NORTH));
        deck.tick(3);
    }

    static ServerPlayer aboard(Deck deck, double x, double y, double z) {
        ServerPlayer player = RideGameTests.player(deck.helper, deck.at(x, y, z));
        RideGameTests.send(player, deck.ship.id(), new Vec3(x, y, z), player.position());
        deck.helper.assertTrue(Riding.ship(player) == deck.ship.id(), "aboard");
        return player;
    }

    /** {@code player} uses block (x, y, z) of the ship with an empty hand, from above. */
    private static void use(Deck deck, ServerPlayer player, int x, int y, int z) {
        BlockPos pos = deck.ship.anchor().offset(x, y, z);
        player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false), 1));
    }

    static SeatEntity sit(Deck deck, ServerPlayer player) {
        use(deck, player, 0, 0, -2);
        SeatEntity seat = SeatEntity.of(player);
        deck.helper.assertTrue(seat != null, "sits");
        return seat;
    }

    static void leave(ServerPlayer player) {
        player.level().getServer().getPlayerList().remove(player);
    }

    private static Vec3 velocity(Deck deck) {
        ShipMotion m = deck.ship.motion();
        return new Vec3(m.vx(), m.vy(), m.vz());
    }

    private static double spin(Deck deck) {
        ShipMotion m = deck.ship.motion();
        return new Vec3(m.wx(), m.wy(), m.wz()).length();
    }

    @GameTest
    public void aThrusterPointsWhereItIsPutAndTakesASignal(GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 2));
        var level = helper.getLevel();
        level.setBlock(pos, thruster(Direction.EAST), Block.UPDATE_ALL);
        helper.assertTrue(level.getBlockState(pos).getValue(ThrusterBlock.POWER) == 0, "no signal");
        level.setBlock(pos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
        helper.assertTrue(level.getBlockState(pos).getValue(ThrusterBlock.POWER) == 15, "a full signal");
        level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        helper.assertTrue(level.getBlockState(pos).getValue(ThrusterBlock.POWER) == 0, "none again");
        helper.assertTrue(level.getBlockState(pos).getValue(ThrusterBlock.FACING) == Direction.EAST, "still east");
        helper.succeed();
    }

    @GameTest
    public void thrustersAddUp(GameTestHelper helper) {
        ShipParts parts = new ShipParts();
        parts.set(0, 0, 0, thruster(Direction.DOWN));
        parts.set(4, 0, 0, thruster(Direction.DOWN).setValue(ThrusterBlock.POWER, 15));
        parts.set(9, 2, 0, thruster(Direction.WEST));
        int version = parts.version();
        parts.set(9, 2, 0, thruster(Direction.WEST));
        helper.assertTrue(parts.version() == version, "nothing changed");
        helper.assertTrue(parts.burns(0, ShipParts.ALL_FED) && parts.thrust(0, 0).equals(new Vec3(0, push(1), 0)),
                "only the one with a signal: " + parts.thrust(0, 0));
        helper.assertTrue(parts.flight(0, 0).size() == 1, "and nothing else to fly with");
        helper.assertTrue(parts.thrust(0.5, 0).equals(new Vec3(0.5 * push(1), 1.5 * push(1), 0)),
                "one each way: " + parts.thrust(0.5, 0));
        helper.assertTrue(Math.abs(parts.thrust(0, ShipParts.SEA_PRESSURE).y - 1.0e6) < 1, "less in thick air: "
                + parts.thrust(0, ShipParts.SEA_PRESSURE));
        parts.set(4, 0, 0, Blocks.AIR.defaultBlockState());
        helper.assertTrue(!parts.burns(0, ShipParts.ALL_FED) && parts.thrusters().size() == 2, "gone");
        helper.succeed();
    }

    @GameTest
    public void aPilotFliesAShip(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            rocket(deck);
            helper.assertTrue(deck.ship.parts().thrusters().size() == 4 && deck.ship.parts().wheels() == 3, "parts");
            ServerPlayer player = aboard(deck, 1.5, 0, -1.5);
            SeatEntity seat = sit(deck, player);
            helper.assertTrue(Riding.ship(player) == deck.ship.id() && Riding.of(player).seated(), "still aboard");
            deck.near(deck.place(player), SEATED, 1.0E-6, "on the cushion");

            // Full throttle takes a second, and then the push is four thrusters'.
            seat.press(new PilotKeys(PilotKeys.MORE_THROTTLE));
            deck.tick(10);
            helper.assertTrue(Math.abs(deck.ship.throttle() - 0.5) < 1.0E-6, "half open: " + deck.ship.throttle());
            deck.tick(10);
            helper.assertTrue(deck.ship.throttle() == 1, "wide open: " + deck.ship.throttle());
            seat.press(PilotKeys.NONE);
            deck.tick(3);
            double before = velocity(deck).y;
            deck.tick(20);
            double gained = velocity(deck).y - before;
            double wanted = push(4) / deck.ship.mass().mass() * 20 * TICK;
            helper.assertTrue(Math.abs(gained - wanted) < 0.06 * wanted, "gained " + gained + ", wanted " + wanted);
            helper.assertTrue(spin(deck) < 0.01, "without turning: " + spin(deck));
            deck.near(deck.place(player), SEATED, 1.0E-6, "still on the cushion");

            // Cut, then lean forward: the nose, which is north, goes down.
            seat.press(new PilotKeys(PilotKeys.CUT | PilotKeys.LEAN_FORWARD));
            deck.tick(1);
            helper.assertTrue(deck.ship.throttle() == 0, "cut");
            deck.tick(10);
            double wx = deck.ship.motion().wx();
            helper.assertTrue(wx < -0.3, "it leans forward: " + wx);
            helper.assertTrue(deck.at(0, 0, -3).y < deck.at(0, 0, 3).y, "nose down");
            deck.near(deck.place(player), SEATED, 1.0E-6, "leaning along");
            seat.press(PilotKeys.NONE);
            deck.tick(60);
            helper.assertTrue(spin(deck) < 0.005, "it stops by itself: " + spin(deck));

            // Whoever gets up stands beside the seat, and what they held no longer counts.
            seat.press(new PilotKeys(PilotKeys.TURN_LEFT));
            player.stopRiding();
            Vec3 place = deck.place(player);
            helper.assertTrue(Math.abs(place.x - 1.5) < 1.0E-3 || Math.abs(place.x + 0.5) < 1.0E-3, "beside: " + place);
            helper.assertTrue(Math.abs(place.z + 1.5) < 1.0E-3, "beside: " + place);
            seat.tick();
            helper.assertTrue(seat.isRemoved(), "nobody's seat");
            deck.tick(20);
            helper.assertTrue(spin(deck) < 0.005, "nobody turns it: " + spin(deck));
            leave(player);
        }
        helper.succeed();
    }

    /** Over a bad connection, a key may be pressed and let go again before the server's next tick. */
    @GameTest
    public void aTapCountsHoweverShort(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            rocket(deck);
            ServerPlayer player = aboard(deck, 1.5, 0, -1.5);
            SeatEntity seat = sit(deck, player);
            seat.press(new PilotKeys(PilotKeys.MORE_THROTTLE));
            seat.press(PilotKeys.NONE);
            deck.tick(5);
            helper.assertTrue(Math.abs(deck.ship.throttle() - 0.05) < 1.0E-6, "a little: " + deck.ship.throttle());
            seat.press(new PilotKeys(PilotKeys.ASSIST));
            seat.press(new PilotKeys(PilotKeys.ASSIST));
            deck.tick(1);
            helper.assertTrue(deck.ship.assist(), "off and on again");
            seat.press(new PilotKeys(PilotKeys.GET_UP));
            seat.press(PilotKeys.NONE);
            helper.assertTrue(!player.isPassenger(), "gets up");
            deck.near(deck.place(player), new Vec3(1.5, 0, -1.5), 0.01, "beside the seat");
            leave(player);
        }
        helper.succeed();
    }

    @GameTest
    public void wheelsHoldAThrusterOffTheMiddle(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            // One block off the middle, so 1 MN m or so: three wheels hold that.
            for (int x = -1; x <= 1; x++) {
                set(deck, x, -2, 0, WorldEngineBlocks.reactionWheel().defaultBlockState());
            }
            set(deck, 0, -2, 1, WorldEngineBlocks.endlessTank().defaultBlockState());
            set(deck, 2, -2, 0, thruster(Direction.DOWN));
            set(deck, 2, -3, 0, Blocks.REDSTONE_BLOCK.defaultBlockState());
            deck.tick(60);
            helper.assertTrue(velocity(deck).y > 5, "it flies with redstone alone: " + velocity(deck));
            helper.assertTrue(spin(deck) < 0.02 && deck.ship.frame().up(Direction.UP) == Direction.UP
                    && deck.at(0, 1, 0).subtract(deck.at(0, 0, 0)).y > 0.999, "upright: " + spin(deck));
            // Without its wheels it tumbles.
            for (int x = -1; x <= 1; x++) {
                set(deck, x, -2, 0, Blocks.AIR.defaultBlockState());
            }
            deck.tick(20);
            helper.assertTrue(spin(deck) > 0.5, "it tumbles: " + spin(deck));
        }
        helper.succeed();
    }

    /** Building rebuilds a ship in the physics world, which then has to be told of its thrusters again. */
    @GameTest
    public void itFliesOnWhileItIsBuiltOn(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            rocket(deck);
            deck.ship.setControls(1, true);
            deck.tick(10);
            for (int y = 1; y <= 3; y++) {
                set(deck, -3, y - 1, 0, Blocks.OAK_PLANKS.defaultBlockState());
                double before = velocity(deck).y;
                deck.tick(10);
                double wanted = push(4) / deck.ship.mass().mass() * 10 * TICK;
                double gained = velocity(deck).y - before;
                helper.assertTrue(gained > 0.6 * wanted, "it flies on: " + gained + " of " + wanted);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void aSeatIsForOneAndOnlyInAShip(GameTestHelper helper) {
        BlockPos ground = helper.absolutePos(new BlockPos(2, 2, 2));
        helper.getLevel().setBlock(ground, seat(Direction.NORTH), Block.UPDATE_ALL);
        try (Deck deck = new Deck(helper)) {
            rocket(deck);
            ServerPlayer walker = RideGameTests.player(helper, Vec3.atCenterOf(ground).add(1.5, 0, 0));
            walker.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(ground), Direction.UP, ground, false), 1));
            helper.assertTrue(!walker.isPassenger(), "no ship, no seat");
            ServerPlayer first = aboard(deck, 1.5, 0, -1.5);
            ServerPlayer second = aboard(deck, -0.5, 0, -1.5);
            SeatEntity seat = sit(deck, first);
            use(deck, second, 0, 0, -2);
            helper.assertTrue(!second.isPassenger() && seat.getPassengers().size() == 1, "taken");

            // The seat goes: so does whoever sits, but they stay aboard.
            set(deck, 0, 0, -2, Blocks.AIR.defaultBlockState());
            seat.tick();
            helper.assertTrue(seat.isRemoved() && !first.isPassenger(), "up");
            deck.near(deck.place(first), new Vec3(1.5, 0, -1.5), 1.1, "beside where it was");
            leave(walker);
            leave(first);
            leave(second);
        }
        helper.getLevel().setBlock(ground, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        helper.succeed();
    }

    @GameTest
    public void aShipThatGoesLeavesItsPilotFalling(GameTestHelper helper) {
        ServerPlayer player;
        try (Deck deck = new Deck(helper)) {
            rocket(deck);
            player = aboard(deck, 1.5, 0, -1.5);
            sit(deck, player);
            deck.tick(1);
        }
        helper.assertTrue(!player.isPassenger() && Riding.ship(player) == 0, "neither seat nor ship");
        leave(player);
        helper.succeed();
    }

    @GameTest
    public void throttleAssistAndPlaceAreSaved(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            rocket(deck);
            ServerPlayer player = aboard(deck, 1.5, 0, -1.5);
            SeatEntity seat = sit(deck, player);
            seat.press(new PilotKeys(PilotKeys.MORE_THROTTLE | PilotKeys.ASSIST));
            deck.tick(5);
            helper.assertTrue(!deck.ship.assist(), "assist is off, once");
            var json = ShipRecord.CODEC.encodeStart(JsonOps.INSTANCE, deck.ship).getOrThrow();
            ShipRecord loaded = ShipRecord.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
            helper.assertTrue(loaded.throttle() == 0.25F && !loaded.assist(), "as saved: " + loaded.throttle());
            json.getAsJsonObject().remove("throttle");
            json.getAsJsonObject().remove("assist");
            loaded = ShipRecord.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
            helper.assertTrue(loaded.throttle() == 0 && loaded.assist(), "ships from before there was any");
            HostRiders.Berth berth = HostRiders.berth(player);
            helper.assertTrue(berth != null && berth.ship() == deck.ship.id()
                    && berth.place().distanceTo(new Vec3(1.5, 0, -1.5)) < 1.0E-3, "beside the seat: " + berth);
            helper.assertTrue(deck.ship.anchor().offset(0, 0, -2).equals(berth.seat()), "and which one: " + berth);
            json = HostRiders.Berth.CODEC.encodeStart(JsonOps.INSTANCE, berth).getOrThrow();
            helper.assertTrue(HostRiders.Berth.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow().equals(berth), "saved");
            json.getAsJsonObject().remove("seat");
            HostRiders.Berth old = HostRiders.Berth.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
            helper.assertTrue(old.seat() == null && old.place().equals(berth.place()), "from before seats were saved");
            player.stopRiding();
            RideGameTests.send(player, deck.ship.id(), new Vec3(1.5, 0, -1.5), player.position());
            berth = HostRiders.berth(player);
            helper.assertTrue(berth != null && berth.seat() == null, "whoever stands comes back standing: " + berth);
            leave(player);
        }
        helper.succeed();
    }

    /** They are put beside it until their client has the ship; then they sit, if the seat is still there and free. */
    @GameTest
    public void whoComesBackSitsDownAgain(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            rocket(deck);
            int id = deck.ship.id();
            BlockPos seat = deck.ship.anchor().offset(0, 0, -2);
            Vec3 beside = new Vec3(1.5, 0, -1.5);
            HostRiders.Berth berth = new HostRiders.Berth(id, beside, Direction.UP, seat);

            ServerPlayer first = RideGameTests.player(helper, deck.at(0, 20, 0));
            HostRiders.comeBack(first, deck.ship, berth);
            deck.tick(3);
            deck.near(deck.place(first), beside, 1.0E-3, "beside the seat at first");
            helper.assertTrue(!first.isPassenger(), "their client hasn't got the ship yet");
            helper.assertTrue(berth.equals(HostRiders.berth(first)), "leaving now loses nothing: "
                    + HostRiders.berth(first));
            // Their client may still say that they are aboard nothing before it hears that they are.
            RideGameTests.send(first, 0, Vec3.ZERO, first.position());
            helper.assertTrue(!first.isPassenger(), "not yet");
            RideGameTests.send(first, id, beside, first.position());
            helper.assertTrue(SeatEntity.of(first) != null && SeatEntity.of(first).seat().equals(seat), "in the seat");
            deck.tick(2);
            deck.near(deck.place(first), SEATED, 1.0E-6, "on it");

            ServerPlayer second = RideGameTests.player(helper, deck.at(0, 20, 0));
            HostRiders.comeBack(second, deck.ship, berth);
            RideGameTests.send(second, id, beside, second.position());
            helper.assertTrue(!second.isPassenger() && SeatEntity.of(first) != null, "it is taken");
            deck.near(deck.place(second), beside, 1.0E-3, "so they stay beside it");
            first.stopRiding();
            SeatEntity.at(deck.ship, deck.level, seat).discard();
            RideGameTests.send(second, id, beside, second.position());
            helper.assertTrue(!second.isPassenger(), "nobody is made to sit later");
            leave(first);

            set(deck, 0, 0, -2, Blocks.OAK_PLANKS.defaultBlockState());
            HostRiders.comeBack(second, deck.ship, berth);
            RideGameTests.send(second, id, beside, second.position());
            helper.assertTrue(!second.isPassenger() && Riding.ship(second) == id, "the seat is gone, the ship isn't");
            leave(second);
        }
        helper.succeed();
    }

    /** A server that stops lets go of its ships before it saves its players. */
    @GameTest
    public void whoSitsWhenTheServerStopsComesBackToTheSeat(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            rocket(deck);
            ServerPlayer player = aboard(deck, 1.5, 0, -1.5);
            sit(deck, player);
            deck.tick(2);
            deck.stop();
            HostRiders.Berth berth = HostRiders.berth(player);
            helper.assertTrue(berth != null && berth.ship() == deck.ship.id()
                    && berth.place().distanceTo(new Vec3(1.5, 0, -1.5)) < 1.0E-3, "beside the seat: " + berth);
            helper.assertTrue(deck.ship.anchor().offset(0, 0, -2).equals(berth.seat()), "and which one: " + berth);
            leave(player);
        }
        helper.succeed();
    }

    /** Everyone who sees a ship knows its throttle: those who come later too. */
    @GameTest
    public void whoSeesItIsToldItsThrottle(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            rocket(deck);
            var first = new Listener(deck);
            deck.viewers.add(first);
            deck.tick(ShipSync.TRACK_TICKS + 1);
            helper.assertTrue(first.controls.size() == 1 && first.controls.get(0).throttle() == 0, "at first");
            helper.assertTrue(Math.abs(first.controls.get(0).mass() - deck.ship.mass().mass()) <= 50, "and its mass");
            deck.ship.setControls(0.5F, true);
            deck.tick(3);
            helper.assertTrue(first.controls.size() == 2 && first.controls.get(1).throttle() == 0.5F, "once more: "
                    + first.controls);
            var late = new Listener(deck);
            deck.viewers.add(late);
            deck.tick(ShipSync.TRACK_TICKS + 1);
            helper.assertTrue(late.controls.size() == 1 && late.controls.get(0).throttle() == 0.5F, "one who came later");
        }
        helper.succeed();
    }

    private static final class Listener implements ShipSync.Viewer {
        final UUID id = UUID.randomUUID();
        final Deck deck;
        final List<ShipPayloads.Controls> controls = new ArrayList<>();

        Listener(Deck deck) {
            this.deck = deck;
        }

        @Override
        public UUID id() {
            return id;
        }

        @Override
        public Vec3 position() {
            return deck.at(0, 0, 0);
        }

        @Override
        public double viewDistance() {
            return 64;
        }

        @Override
        public void send(CustomPacketPayload payload) {
            if (payload instanceof ShipPayloads.Controls c) {
                controls.add(c);
            }
        }
    }
}
