package io.github.chabelabela.worldengine.gametest;

import com.mojang.serialization.JsonOps;
import io.github.chabelabela.worldengine.content.GasJetsBlock;
import io.github.chabelabela.worldengine.content.LandingLegBlock;
import io.github.chabelabela.worldengine.content.LandingWheelBlock;
import io.github.chabelabela.worldengine.content.WingBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.gametest.OrbitGameTests.Day;
import io.github.chabelabela.worldengine.gametest.RideGameTests.Deck;
import io.github.chabelabela.worldengine.nativebridge.Heading;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.Helm;
import io.github.chabelabela.worldengine.ship.fly.Hold;
import io.github.chabelabela.worldengine.ship.fly.PilotKeys;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.fly.StagePlan;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.netty.buffer.Unpooled;
import java.util.Arrays;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** Tanks, engines, gas jets, wings, legs and wheels on a real server (M5b). */
public class RocketGameTests {
    private static final double FULL = ShipParts.FUEL + ShipParts.OXIDIZER;

    private static Vec3 velocity(ShipRecord ship) {
        ShipMotion m = ship.motion();
        return new Vec3(m.vx(), m.vy(), m.vz());
    }

    private static Vec3 spin(ShipRecord ship) {
        ShipMotion m = ship.motion();
        return new Vec3(m.wx(), m.wy(), m.wz());
    }

    /** A tank for fuel at (x, y, z) and one for as much oxidizer as that needs above it. */
    private static void tanks(Deck deck, int x, int y, int z) {
        FlightGameTests.set(deck, x, y, z, WorldEngineBlocks.fuelTank().defaultBlockState());
        FlightGameTests.set(deck, x, y + 1, z, WorldEngineBlocks.oxidizerTank().defaultBlockState());
    }

    @GameTest
    public void aRocketBurnsWhatIsInItsTanksUntilTheyAreEmpty(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            FlightGameTests.rocket(deck);
            FlightGameTests.set(deck, 0, -2, 1, Blocks.AIR.defaultBlockState()); // no more of what never ends
            deck.ship.setControls(1, true);
            deck.tick(5);
            helper.assertTrue(deck.ship.fed() == 0 && !deck.ship.burns() && velocity(deck.ship).length() < 1e-6,
                    "nothing to burn: " + velocity(deck.ship));
            deck.ship.setControls(0, true);
            deck.tick(3);
            double dry = deck.ship.mass().mass();
            double side = deck.ship.mass().cx(); // there is a wall

            tanks(deck, -1, 0, 0);
            tanks(deck, 1, 0, 0);
            deck.tick(4);
            double empty = 2 * 150;
            helper.assertTrue(Math.abs(deck.ship.mass().mass() - dry - empty * 2 - 2 * FULL) < 1, "they come full: "
                    + dry + " kg, then " + deck.ship.mass());
            double full = deck.ship.mass().mass();
            deck.ship.setControls(1, true);
            deck.tick(12);
            double left = deck.ship.propellant().usable();
            helper.assertTrue(left > 0.4 * FULL && left < 1.6 * FULL, "some is burnt: " + left);
            helper.assertTrue(Math.abs(full - deck.ship.mass().mass() - (2 * FULL - left)) < 1, "the ship is lighter");
            double middle = deck.ship.mass().cx();
            helper.assertTrue(middle > 0.5 && middle < side, "both sides alike: " + middle + ", " + side);

            // It is saved with what is left.
            var json = ShipRecord.CODEC.encodeStart(JsonOps.INSTANCE, deck.ship).getOrThrow();
            ShipRecord loaded = ShipRecord.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
            for (ShipParts.Tank tank : deck.ship.parts().tanks()) {
                helper.assertTrue(loaded.propellant().in(tank) == deck.ship.propellant().in(tank)
                        && loaded.propellant().in(tank) < tank.capacity(), "saved: " + loaded.propellant().in(tank));
            }

            deck.tick(30);
            helper.assertTrue(deck.ship.propellant().usable() < 1 && deck.ship.fed() == 0 && !deck.ship.burns(), "empty: "
                    + deck.ship.propellant().usable());
            double wanted = ShipParts.Engine.THRUSTER.gas * Math.log(full / (full - 2 * FULL));
            Vec3 fast = velocity(deck.ship);
            helper.assertTrue(Math.abs(fast.y - wanted) < 0.02 * wanted, "as fast as that makes it: " + fast.y
                    + " m/s, wanted " + wanted);
            deck.tick(10);
            helper.assertTrue(velocity(deck.ship).distanceTo(fast) < 1e-3, "and no faster");

            // A new tank is full, those it had stay empty; without one of the two, nothing burns.
            FlightGameTests.set(deck, 0, 0, 1, WorldEngineBlocks.fuelTank().defaultBlockState());
            deck.tick(5);
            helper.assertTrue(deck.ship.fed() == 0 && velocity(deck.ship).distanceTo(fast) < 1e-3, "nothing to burn it with");
            FlightGameTests.set(deck, 0, 1, 1, WorldEngineBlocks.oxidizerTank().defaultBlockState());
            deck.tick(5);
            helper.assertTrue(velocity(deck.ship).y > fast.y + 5, "it burns again: " + velocity(deck.ship));
            helper.assertTrue(deck.ship.propellant().usable() < FULL, "only what the new ones held");
            helper.assertTrue(deck.host.failure() == null, "physics runs: " + deck.host.failure());
        }
        helper.succeed();
    }

    /** What a pilot's panel shows of it. */
    @GameTest
    public void theGaugesShowPropellantAndAir(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = OrbitGameTests.deck(helper, day, false)) {
            tanks(deck, 0, 0, 1);
            OrbitGameTests.put(deck, OrbitGameTests.X, LevelShape.SEA_LEVEL + 300, OrbitGameTests.Z,
                    RideGameTests.roll(0), Vec3.ZERO, 0);
            OrbitGameTests.tick(deck, day, 3);
            ShipPayloads.Gauges low = ShipPayloads.Gauges.of(deck.ship);
            helper.assertTrue(Math.abs(low.propellant() - FULL) < 2, "full: " + low);
            helper.assertTrue(low.pressure() > 80_000 && low.pressure() < 150_000, "a third of that at sea: " + low);
            OrbitGameTests.put(deck, OrbitGameTests.X, LevelShape.SEA_LEVEL + 1_000, OrbitGameTests.Z,
                    RideGameTests.roll(0), Vec3.ZERO, 0);
            OrbitGameTests.tick(deck, day, 3);
            helper.assertTrue(ShipPayloads.Gauges.of(deck.ship).pressure() < 0.2 * low.pressure(), "thin air: "
                    + ShipPayloads.Gauges.of(deck.ship));
        }
        helper.succeed();
    }

    /** Players in the same game get these as they are, others over the wire. */
    @GameTest
    public void whatClientsAreToldFitsTheWire(GameTestHelper helper) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        for (int way = 0; way < 27; way++) {
            Vec3i turn = new Vec3i(way / 9 - 1, way / 3 % 3 - 1, way % 3 - 1);
            ShipPayloads.Controls told = new ShipPayloads.Controls(7, 0.5F, true, Heading.NORMAL,
                    new Vector3f(0, 1, 0), Helm.MIDSHIPS, 12_300, 9.8F, 0.5F,
                    way % 3 == 0 ? ShipParts.ALL_FED : way, 5 * way, turn, new Vec3i(-turn.getZ(), turn.getX(), -turn.getY()));
            ShipPayloads.Controls.CODEC.encode(buf, told);
            ShipPayloads.Controls read = ShipPayloads.Controls.CODEC.decode(buf);
            helper.assertTrue(read.equals(told), "told " + told + ", read " + read);
        }
        ShipPayloads.Gauges gauges = new ShipPayloads.Gauges(7, Float.NaN, 1, 2, 3, 4, 5, 6_000, List.of(
                new StagePlan.Stage(412, 48, 100), new StagePlan.Stage(1_900, 130, 7)));
        ShipPayloads.Gauges.CODEC.encode(buf, gauges);
        helper.assertTrue(ShipPayloads.Gauges.CODEC.decode(buf).equals(gauges) && !buf.isReadable(), "the gauges too");
        for (Heading heading : Heading.values()) {
            ShipPayloads.HoldNow hold = new ShipPayloads.HoldNow(heading, new Vec3(0, 0.5, -1));
            ShipPayloads.HoldNow.CODEC.encode(buf, hold);
            helper.assertTrue(ShipPayloads.HoldNow.CODEC.decode(buf).equals(hold) && !buf.isReadable(), "and " + hold);
        }
        // What nobody means: no such direction, and one that is none.
        for (Vec3 none : new Vec3[] {Vec3.ZERO, new Vec3(Double.NaN, 0, 1), new Vec3(1e30, 0, 0)}) {
            helper.assertTrue(Hold.of(Heading.FIXED, none).steady(), none + " holds nothing");
        }
        buf.writeByte(9).writeFloat(0).writeFloat(1).writeFloat(0);
        try {
            ShipPayloads.HoldNow.CODEC.decode(buf);
            helper.fail("there is no such heading");
        } catch (IllegalArgumentException e) {
            buf.clear();
        }
        ShipPayloads.Parted.CODEC.encode(buf, new ShipPayloads.Parted(7, 300, new int[] {1, 70_000}));
        ShipPayloads.Parted parted = ShipPayloads.Parted.CODEC.decode(buf);
        helper.assertTrue(parted.ship() == 7 && parted.piece() == 300 && !buf.isReadable()
                && Arrays.equals(parted.riders(), new int[] {1, 70_000}), "and who goes with a piece");
        helper.succeed();
    }

    @GameTest
    public void gasJetsPushAndTurnAShip(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                FlightGameTests.set(deck, 4 * side.getStepX(), -1, 4 * side.getStepZ(), WorldEngineBlocks.gasJets()
                        .defaultBlockState().setValue(GasJetsBlock.FACING, side));
            }
            tanks(deck, 0, -3, 0);
            FlightGameTests.set(deck, 0, 0, -2, WorldEngineBlocks.controlSeat().defaultBlockState());
            deck.tick(3);
            ServerPlayer player = FlightGameTests.aboard(deck, 1.5, 0, -1.5);
            SeatEntity seat = FlightGameTests.sit(deck, player);
            Direction ahead = seat.facing();
            double full = deck.ship.propellant().usable();
            Vec3[] ways = {Vec3.atLowerCornerOf(ahead.getUnitVec3i()), Vec3.atLowerCornerOf(ahead.getClockWise()
                    .getUnitVec3i()), new Vec3(0, 1, 0)};
            int[] keys = {PilotKeys.PUSH_FORWARD, PilotKeys.PUSH_RIGHT, PilotKeys.RISE};
            for (int i = 0; i < 3; i++) {
                Vec3 before = velocity(deck.ship);
                seat.press(new PilotKeys(keys[i]));
                deck.tick(30);
                seat.press(PilotKeys.NONE);
                deck.tick(3);
                Vec3 gained = velocity(deck.ship).subtract(before);
                helper.assertTrue(gained.dot(ways[i]) > 0.5 && gained.subtract(ways[i].scale(gained.dot(ways[i])))
                        .length() < 0.2 * gained.length(), "pushed " + ways[i] + ": " + gained);
            }
            helper.assertTrue(deck.ship.propellant().usable() < full - 1, "that takes propellant");

            // No wheels: the jets turn it, and stop it.
            seat.press(new PilotKeys(PilotKeys.TURN_LEFT));
            deck.tick(20);
            double turning = spin(deck.ship).y;
            helper.assertTrue(turning > 0.05, "it turns left: " + spin(deck.ship));
            seat.press(PilotKeys.NONE);
            deck.tick(80);
            helper.assertTrue(spin(deck.ship).length() < 0.02, "it stops by itself: " + spin(deck.ship));
            FlightGameTests.leave(player);
        }
        helper.succeed();
    }

    /** A ship over a stone floor, whose top is as high as the ship's (0, -8, 0), with gravity. */
    static Deck overGround(GameTestHelper helper) {
        Deck deck = new Deck(helper, viewers -> ShipHost.forTest(helper.getLevel(),
                RideGameTests.PLOTS.getAndAdd(16), () -> viewers));
        BlockPos under = BlockPos.containing(deck.at(0.5, -8.5, 0.5));
        for (BlockPos pos : BlockPos.betweenClosed(under.offset(-7, 0, -7), under.offset(7, 0, 7))) {
            deck.level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        return deck;
    }

    /** Puts the ship so much lower: it would break if it fell all the way. */
    static void lower(Deck deck, double by) {
        ShipMotion m = deck.ship.motion();
        deck.host.setMotion(deck.ship.id(), new ShipMotion(m.x(), m.y() - by, m.z(), m.qx(), m.qy(), m.qz(), m.qw(), 0,
                0, 0, 0, 0, 0));
    }

    static void clear(Deck deck, BlockPos under) {
        for (BlockPos pos : BlockPos.betweenClosed(under.offset(-7, 0, -7), under.offset(7, 0, 7))) {
            deck.level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @GameTest
    public void aShipStandsOnItsLegsWhileTheyAreOut(GameTestHelper helper) {
        try (Deck deck = overGround(helper)) {
            BlockPos under = BlockPos.containing(deck.at(0.5, -8.5, 0.5));
            for (int x = -1; x <= 1; x += 2) {
                for (int z = -2; z <= 2; z += 4) {
                    FlightGameTests.set(deck, 3 * x, -2, z, WorldEngineBlocks.landingLeg().defaultBlockState()
                            .setValue(LandingLegBlock.FACING, x < 0 ? Direction.WEST : Direction.EAST));
                }
            }
            FlightGameTests.set(deck, 0, 0, -2, WorldEngineBlocks.controlSeat().defaultBlockState());
            deck.tick(2);
            ServerPlayer player = FlightGameTests.aboard(deck, 1.5, 0, -1.5);
            SeatEntity seat = FlightGameTests.sit(deck, player);
            seat.press(new PilotKeys(PilotKeys.GEAR));
            deck.tick(1);
            seat.press(PilotKeys.NONE);
            helper.assertTrue(deck.ship.parts().legs().stream().allMatch(ShipParts.Leg::out), "all out");
            lower(deck, 3.5);
            helper.assertTrue(deck.level.getBlockState(deck.ship.anchor().offset(3, -2, 2)).getValue(
                    LandingLegBlock.OPEN), "the blocks too");
            deck.tick(200);
            double floor = under.getY() + 1;
            double foot = 2 - ShipParts.HINGE_UP + ShipParts.Leg.reach();
            double high = deck.at(0, 0, 0).y - floor;
            helper.assertTrue(high < foot && high > foot - 0.4, "on its legs: " + high + " m, unloaded " + foot);
            helper.assertTrue(velocity(deck.ship).length() < 0.01 && deck.ship.frame().axis(Direction.UP).y > 0.999,
                    "it stands still: " + deck.ship.motion());

            seat.press(new PilotKeys(PilotKeys.GEAR));
            deck.tick(1);
            seat.press(PilotKeys.NONE);
            deck.tick(100);
            high = deck.at(0, 0, 0).y - floor;
            helper.assertTrue(Math.abs(high - 2) < 0.02, "legs in, it lies on its belly: " + high);
            helper.assertTrue(deck.host.failure() == null, "physics runs: " + deck.host.failure());
            FlightGameTests.leave(player);
            clear(deck, under);
        }
        helper.succeed();
    }

    @GameTest
    public void aShipRollsOnItsWheelsUntilItBrakes(GameTestHelper helper) {
        try (Deck deck = overGround(helper)) {
            BlockPos under = BlockPos.containing(deck.at(0.5, -8.5, 0.5));
            for (int x = -2; x <= 2; x += 4) {
                for (int z = -2; z <= 2; z += 4) {
                    FlightGameTests.set(deck, x, -2, z, WorldEngineBlocks.landingWheel().defaultBlockState()
                            .setValue(LandingWheelBlock.AXIS, Direction.Axis.Z));
                }
            }
            FlightGameTests.set(deck, 0, 0, -2, WorldEngineBlocks.controlSeat().defaultBlockState());
            deck.tick(2);
            ServerPlayer player = FlightGameTests.aboard(deck, 1.5, 0, -1.5);
            SeatEntity seat = FlightGameTests.sit(deck, player);
            lower(deck, 5);
            deck.tick(100);
            double high = deck.at(0, 0, 0).y - under.getY() - 1;
            helper.assertTrue(high > 1.65 && high < 2, "on its wheels: " + high);

            ShipMotion m = deck.ship.motion();
            deck.host.setMotion(deck.ship.id(), new ShipMotion(m.x(), m.y(), m.z(), m.qx(), m.qy(), m.qz(), m.qw(), 1,
                    0, 1.5, 0, 0, 0));
            deck.tick(30);
            Vec3 v = velocity(deck.ship);
            helper.assertTrue(v.z > 1.2 && Math.abs(v.x) < 0.05, "it rolls, but not sideways: " + v);
            seat.press(new PilotKeys(PilotKeys.LESS_THROTTLE));
            deck.tick(20);
            v = velocity(deck.ship);
            helper.assertTrue(v.length() < 0.05, "it brakes: " + v);
            helper.assertTrue(deck.ship.frame().axis(Direction.UP).y > 0.99, "upright");
            FlightGameTests.leave(player);
            clear(deck, under);
        }
        helper.succeed();
    }

    /** At speed, wings carry a ship that would fall without them. */
    @GameTest
    public void wingsCarryAShipThatIsFast(GameTestHelper helper) {
        Day day = new Day();
        double[] fallen = new double[2];
        for (int wings = 0; wings <= 1; wings++) {
            try (Deck deck = OrbitGameTests.deck(helper, day, false)) {
                for (int x = 0; x < 6 * wings; x++) {
                    for (int z = -2; z <= 2; z++) {
                        for (int side = -1; side <= 1; side += 2) {
                            FlightGameTests.set(deck, side * (4 + x), -1, z, WorldEngineBlocks.wing()
                                    .defaultBlockState().setValue(WingBlock.AXIS, Direction.Axis.Y));
                        }
                    }
                }
                FlightGameTests.set(deck, 0, -2, 0, WorldEngineBlocks.reactionWheel().defaultBlockState());
                FlightGameTests.set(deck, 1, -2, 0, WorldEngineBlocks.reactionWheel().defaultBlockState());
                OrbitGameTests.tick(deck, day, 2);
                helper.assertTrue(deck.ship.parts().wings() == 60 * wings, "wings: " + deck.ship.parts().wings());
                double from = LevelShape.SEA_LEVEL + 100;
                // To the north, its nose up by 8 degrees.
                double[] pitched = {Math.sin(Math.toRadians(4)), 0, 0, Math.cos(Math.toRadians(4))};
                OrbitGameTests.put(deck, OrbitGameTests.X, from, OrbitGameTests.Z, pitched, new Vec3(0, 0, -100), 0);
                OrbitGameTests.tick(deck, day, 40);
                fallen[wings] = from - deck.ship.motion().y();
                helper.assertTrue(deck.ship.air().speed() > 20, "through the air: " + deck.ship.air());
            }
        }
        helper.assertTrue(fallen[0] > 12, "without wings it falls: " + fallen[0]);
        helper.assertTrue(fallen[1] < 0.4 * fallen[0], "with them it glides: " + fallen[1] + " m, not " + fallen[0]);
        helper.succeed();
    }
}
