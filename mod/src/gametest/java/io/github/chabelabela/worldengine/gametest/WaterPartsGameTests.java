package io.github.chabelabela.worldengine.gametest;

import com.mojang.serialization.JsonOps;
import io.github.chabelabela.worldengine.content.ControlSeatBlock;
import io.github.chabelabela.worldengine.content.PropellerBlock;
import io.github.chabelabela.worldengine.content.RudderBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.Helm;
import io.github.chabelabela.worldengine.ship.fly.PilotKeys;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Propellers, rudders, ballast tanks and pumps, worked by a pilot (M2f). */
public class WaterPartsGameTests {
    private static BlockState plating() {
        return WorldEngineBlocks.hullPlating().defaultBlockState();
    }

    private static BlockState propeller(Direction blades) {
        return WorldEngineBlocks.propeller().defaultBlockState().setValue(PropellerBlock.FACING, blades);
    }

    private static BlockState rudder(Direction.Axis across) {
        return WorldEngineBlocks.rudder().defaultBlockState().setValue(RudderBlock.AXIS, across);
    }

    /** Someone who sits in the seat at (x, y, z) of {@code ship}. */
    private static SeatEntity pilot(FloatGameTests.Pool pool, ShipRecord ship, int x, int y, int z) {
        ServerPlayer player = RideGameTests.player(pool.helper, ship.frame().toWorld(new Vec3(x + 0.5, y, z + 0.5)));
        pool.helper.assertTrue(SeatEntity.sit(player, ship, ship.anchor().offset(x, y, z)), "sits down");
        pool.tick(1);
        return SeatEntity.of(player);
    }

    private static void leave(SeatEntity seat) {
        ServerPlayer player = (ServerPlayer) seat.getFirstPassenger();
        player.level().getServer().getPlayerList().remove(player);
    }

    private static Vec3 velocity(ShipRecord ship) {
        ShipMotion m = ship.motion();
        return new Vec3(m.vx(), m.vy(), m.vz());
    }

    /** A boat of hull plating, 5 wide, 11 long and 4 high, that floats 2 deep and looks north; its seat is at (0, 1, 0). */
    private static ShipRecord boat(FloatGameTests.Pool pool, int z) {
        for (BlockPos pos : BlockPos.betweenClosed(pool.at(-2, -2, z - 5), pool.at(2, 1, z + 5))) {
            BlockPos from = pos.subtract(pool.at(0, 0, z));
            boolean wall = Math.abs(from.getX()) == 2 || Math.abs(from.getZ()) == 5 || from.getY() == -2;
            pool.level.setBlock(pos, wall ? plating() : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        pool.set(0, -1, z, WorldEngineBlocks.controlSeat().defaultBlockState());
        for (int x = -1; x <= 1; x += 2) {
            pool.set(x, -2, z + 6, propeller(Direction.SOUTH));
        }
        pool.set(0, -2, z + 6, plating());
        pool.set(0, -2, z + 7, rudder(Direction.Axis.X));
        pool.set(0, -1, z + 6, rudder(Direction.Axis.X));
        return pool.assemble(pool.at(0, -2, z));
    }

    @GameTest
    public void aRudderTurnsTheWayTheShipShouldGo(GameTestHelper helper) {
        ShipParts.Rudder aft = new ShipParts.Rudder(0, 0, 9, Direction.Axis.X);
        ShipParts.Rudder bow = new ShipParts.Rudder(0, 0, -9, Direction.Axis.X);
        ShipParts.Rudder flat = new ShipParts.Rudder(3, 0, 9, Direction.Axis.Y);
        Vec3 middle = new Vec3(0.5, 0.5, 0.5);
        Helm left = new Helm(1, 0, Direction.NORTH);
        double hard = ShipParts.RUDDER_ANGLE;
        // One behind the middle and one before it work against each other, and so together.
        helper.assertTrue(aft.angle(left, middle) == -bow.angle(left, middle)
                && Math.abs(aft.angle(left, middle)) == hard, "bow and stern: " + aft.angle(left, middle));
        helper.assertTrue(flat.angle(left, middle) == 0, "a flat one doesn't steer");
        Helm up = new Helm(0, 0.5F, Direction.NORTH);
        helper.assertTrue(aft.angle(up, middle) == 0 && Math.abs(flat.angle(up, middle)) == hard / 2, "but lifts");
        helper.assertTrue(aft.angle(new Helm(1, 1, Direction.EAST), middle) == 0, "one across the ship does nothing");
        helper.assertTrue(aft.angle(left, new Vec3(0.5, 0.5, 9.5)) == 0, "nor does one in the very middle");
        helper.succeed();
    }

    @GameTest
    public void aBoatGoesAheadAndAsternAndSteers(GameTestHelper helper) {
        try (FloatGameTests.Pool pool = new FloatGameTests.Pool(helper, 26, 5)) {
            ShipRecord ship = boat(pool, 18);
            pool.tick(200);
            pool.near(ship.motion().y(), pool.surface() - 1.85, 0.1, "it floats nearly 2 deep");
            SeatEntity seat = pilot(pool, ship, 0, 1, 0);
            double z = ship.motion().z();
            seat.press(new PilotKeys(PilotKeys.MORE_THROTTLE));
            pool.tick(60);
            helper.assertTrue(ship.throttle() == 1 && velocity(ship).z < -1, "ahead: " + velocity(ship));
            seat.press(new PilotKeys(PilotKeys.TURN_LEFT));
            pool.tick(30);
            helper.assertTrue(ship.motion().wy() > 0.05, "to the left: " + ship.motion().wy());

            // Back to zero, where the throttle stops until the key is pressed again.
            seat.press(new PilotKeys(PilotKeys.LESS_THROTTLE));
            pool.tick(40);
            helper.assertTrue(ship.throttle() == 0, "it stops at zero: " + ship.throttle());
            seat.press(PilotKeys.NONE);
            pool.tick(1);
            seat.press(new PilotKeys(PilotKeys.LESS_THROTTLE));
            pool.tick(20);
            helper.assertTrue(ship.throttle() == -1, "astern: " + ship.throttle());
            Vec3 bow = ship.frame().turnToWorld(new Vec3(0, 0, -1));
            pool.tick(100);
            helper.assertTrue(velocity(ship).dot(bow) < -0.3, "it goes backwards: " + velocity(ship));
            leave(seat);
        }
        helper.succeed();
    }

    @GameTest
    public void aPropellerTakesASignalAndOnlyDrivesInTheWater(GameTestHelper helper) {
        try (FloatGameTests.Pool pool = new FloatGameTests.Pool(helper)) {
            ShipRecord ship = pool.hull(-1, plating(), Blocks.AIR.defaultBlockState());
            BlockPos stern = ship.anchor().offset(0, 0, 3);
            pool.level.setBlock(stern, propeller(Direction.SOUTH), Block.UPDATE_ALL);
            pool.level.setBlock(stern.above(), Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
            helper.assertTrue(pool.level.getBlockState(stern).getValue(PropellerBlock.POWER) == 15, "a full signal");
            pool.tick(20);
            ShipParts.Propeller part = ship.parts().propellers().iterator().next();
            helper.assertTrue(part.power(0.5) == 1 && part.power(-1) == -1 && part.power(1) == 1, "whichever is more");
            helper.assertTrue(velocity(ship).z < -0.5, "it drives the ship away from its blades: " + velocity(ship));
            helper.assertTrue(ship.parts().fittings(0, ship.helm(), Vec3.ZERO, 0).size() == 1, "one part at work");

            // The same boat in the air, which falls, but goes nowhere.
            pool.host.setMotion(ship.id(), ShipMotion.at(ship.motion().x(), pool.surface() + 20, ship.motion().z()));
            pool.tick(20);
            helper.assertTrue(Math.abs(velocity(ship).z) < 0.01, "not in the air: " + velocity(ship));
        }
        helper.succeed();
    }

    @GameTest
    public void aPumpKeepsUpWithALeak(GameTestHelper helper) {
        try (FloatGameTests.Pool pool = new FloatGameTests.Pool(helper)) {
            ShipRecord ship = pool.hull(-3, plating(), Blocks.AIR.defaultBlockState());
            pool.tick(100);
            BlockPos wall = ship.anchor().offset(2, 1, 0);
            pool.level.setBlock(wall, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            pool.tick(40);
            double leaked = ship.afloat().aboard();
            helper.assertTrue(leaked > 2, "it leaks: " + ship.afloat());
            pool.level.setBlock(wall, plating(), Block.UPDATE_ALL);
            pool.tick(20);
            helper.assertTrue(ship.afloat().aboard() > 2, "what came in stays: " + ship.afloat());
            // Four of them, in place of blocks of the wall, throw out 2 m³ a second.
            for (int z = -1; z <= 1; z += 2) {
                for (int x = -2; x <= 2; x += 4) {
                    pool.level.setBlock(ship.anchor().offset(x, 1, z),
                            WorldEngineBlocks.pump().defaultBlockState(), Block.UPDATE_ALL);
                }
            }
            pool.tick(4);
            double before = ship.afloat().aboard();
            pool.tick(20);
            pool.near(before - ship.afloat().aboard(), 2, 0.05, "2 m³ a second");
            pool.tick(400);
            helper.assertTrue(ship.holds().isDry(), "it is dry: " + ship.afloat());
        }
        helper.succeed();
    }

    @GameTest
    public void aRudderIsTurnedOverByHand(GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 2));
        helper.getLevel().setBlock(pos, rudder(Direction.Axis.X), Block.UPDATE_ALL);
        ServerPlayer player = RideGameTests.player(helper, Vec3.atCenterOf(pos).add(0, 0, -2));
        for (Direction.Axis axis : new Direction.Axis[] {Direction.Axis.Y, Direction.Axis.Z, Direction.Axis.X}) {
            player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false), 1));
            helper.assertTrue(helper.getLevel().getBlockState(pos).getValue(RudderBlock.AXIS) == axis, "to " + axis);
        }
        player.level().getServer().getPlayerList().remove(player);
        helper.succeed();
    }

    private static void fill(FloatGameTests.Pool pool, int x0, int y0, int z0, int x1, int y1, int z1, BlockState state) {
        for (BlockPos pos : BlockPos.betweenClosed(pool.at(x0, y0, z0), pool.at(x1, y1, z1))) {
            pool.level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    /** The boat and the submarine that M2f's design record tells players to build, their floors in the sea's surface. */
    @GameTest
    public void whatTheGuideTellsToBuildFloatsLevel(GameTestHelper helper) {
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState propeller = WorldEngineBlocks.propeller().defaultBlockState()
                .setValue(PropellerBlock.FACING, Direction.SOUTH);
        BlockState rudder = WorldEngineBlocks.rudder().defaultBlockState();
        BlockState seat = WorldEngineBlocks.controlSeat().defaultBlockState();
        BlockState pump = WorldEngineBlocks.pump().defaultBlockState();
        BlockState core = WorldEngineBlocks.shipCore().defaultBlockState();
        try (FloatGameTests.Pool pool = new FloatGameTests.Pool(helper, 9, 14)) {
            fill(pool, -2, 0, -5, 2, 3, 5, plating());
            fill(pool, -1, 1, -4, 1, 3, 4, air);
            pool.set(0, 0, -4, pump);
            fill(pool, -1, 0, 6, 1, 0, 6, propeller);
            fill(pool, 0, 0, 6, 0, 1, 6, plating());
            fill(pool, 0, 0, 7, 0, 1, 7, rudder.setValue(RudderBlock.AXIS, Direction.Axis.X));
            pool.set(0, 1, 0, seat);
            pool.set(0, 0, 1, core);
            ShipRecord boat = pool.assemble(pool.at(0, 0, 1));
            pool.tick(800);
            pool.near(boat.frame().turnToWorld(new Vec3(0, 1, 0)).y, 1, 0.0005, "the boat floats level");
            helper.assertTrue(boat.holds().isDry() && boat.afloat().displaced() < 0.7 * boat.afloat().capacity(),
                    "high and dry: " + boat.afloat());
            pool.host.remove(boat.id());

            fill(pool, -2, 0, -3, 2, 4, 3, plating());
            fill(pool, -1, 1, -2, 1, 3, 2, air);
            fill(pool, -1, 1, -2, 1, 1, 2, WorldEngineBlocks.ballastTank().defaultBlockState());
            fill(pool, -1, 0, 0, 1, 0, 0, Blocks.IRON_BLOCK.defaultBlockState());
            fill(pool, 0, 0, -1, 0, 0, 1, Blocks.IRON_BLOCK.defaultBlockState());
            fill(pool, -1, 2, -3, 1, 3, -3, Blocks.GLASS.defaultBlockState());
            fill(pool, -1, 2, 2, 1, 2, 2, pump);
            pool.set(0, 2, 0, seat);
            pool.set(0, 2, 4, propeller);
            pool.set(-3, 2, 3, rudder.setValue(RudderBlock.AXIS, Direction.Axis.Y));
            pool.set(3, 2, 3, rudder.setValue(RudderBlock.AXIS, Direction.Axis.Y));
            pool.set(2, 3, 0, core);
            ShipRecord submarine = pool.assemble(pool.at(2, 3, 0));
            pool.tick(1200);
            pool.near(submarine.frame().turnToWorld(new Vec3(0, 1, 0)).y, 1, 0.005, "the submarine floats level");
            double lifts = submarine.afloat().capacity() * 1000 - submarine.mass().mass();
            helper.assertTrue(submarine.ballast() == 0 && submarine.holds().isDry() && lifts > 2000
                    && lifts < 0.9 * 15 * ShipParts.TANK, "its tanks can take it down: " + lifts);
            SeatEntity pilot = pilot(pool, submarine, 0, 2, 0);
            pilot.press(new PilotKeys(PilotKeys.DIVE));
            for (int i = 0; i < 40 && submarine.frame().toWorld(submarine.box().getCenter()).y > pool.surface() - 4;
                    i++) {
                pool.tick(20);
            }
            pilot.press(PilotKeys.NONE);
            pool.tick(600);
            helper.assertTrue(submarine.frame().toWorld(submarine.box().getCenter()).y < pool.surface() - 3.5
                    && Math.abs(submarine.motion().vy()) < 0.05, "it holds its depth: " + submarine.motion());
            pilot.press(new PilotKeys(PilotKeys.RISE));
            pool.tick(600);
            helper.assertTrue(submarine.afloat().displaced() < 0.97 * submarine.afloat().capacity(), "it comes up: "
                    + submarine.afloat());
            leave(pilot);
        }
        helper.succeed();
    }

    /** 5x5x5, with a room of 3x3x3: 9 tanks and a pump on its floor, and 5 blocks of iron in its keel. */
    private static ShipRecord submarine(FloatGameTests.Pool pool, int y) {
        for (BlockPos pos : BlockPos.betweenClosed(pool.at(-2, y, -2), pool.at(2, y + 4, 2))) {
            BlockPos from = pos.subtract(pool.at(0, y, 0));
            boolean wall = Math.abs(from.getX()) == 2 || Math.abs(from.getZ()) == 2 || from.getY() == 0
                    || from.getY() == 4;
            boolean keel = from.getY() == 0 && Math.abs(from.getX()) + Math.abs(from.getZ()) <= 1;
            pool.level.setBlock(pos, keel ? Blocks.IRON_BLOCK.defaultBlockState() : wall ? plating()
                    : from.getY() == 1 ? WorldEngineBlocks.ballastTank().defaultBlockState()
                    : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        pool.set(1, y + 2, 1, WorldEngineBlocks.pump().defaultBlockState());
        pool.set(0, y + 2, 0, WorldEngineBlocks.controlSeat().defaultBlockState());
        return pool.assemble(pool.at(0, y, 0));
    }

    @GameTest
    public void aSubmarineDivesHoldsItsDepthAndSurfaces(GameTestHelper helper) {
        try (FloatGameTests.Pool pool = new FloatGameTests.Pool(helper, 6, 22)) {
            ShipRecord ship = submarine(pool, -4);
            pool.tick(300);
            double floats = ship.motion().y();
            helper.assertTrue(floats > pool.surface() - 5 && ship.ballast() == 0, "it floats: " + ship.afloat());
            SeatEntity seat = pilot(pool, ship, 0, 2, 0);
            ShipSyncGameTests.Viewer viewer = new ShipSyncGameTests.Viewer(pool.level, ship.frame().toWorld(Vec3.ZERO),
                    seat.getFirstPassenger().getUUID());
            ShipSyncGameTests.Viewer other = new ShipSyncGameTests.Viewer(pool.level, viewer.position);
            pool.viewers.add(viewer);
            pool.viewers.add(other);
            seat.press(new PilotKeys(PilotKeys.DIVE));
            for (int i = 0; i < 40 && ship.motion().y() > pool.surface() - 9; i++) {
                pool.tick(20);
            }
            helper.assertTrue(ship.motion().y() < pool.surface() - 8, "it dives: " + ship.motion().y());
            seat.press(PilotKeys.NONE);
            pool.tick(800);
            double held = ship.motion().y();
            pool.tick(600);
            pool.near(ship.motion().y(), held, 0.1, "it holds its depth");
            ShipPayloads.Gauges read = viewer.received(ShipPayloads.Gauges.class).getLast();
            pool.near(read.ballast(), ship.ballast(), 1, "the pilot reads what is in the tanks");
            pool.near(read.surface(), pool.surface(), 0.01, "and where the surface is");
            pool.near(read.displaced(), read.capacity(), 0.01, "it is wholly under water");
            helper.assertTrue(other.received(ShipPayloads.Gauges.class).isEmpty(), "nobody else needs to know");
            var saved = ShipRecord.CODEC.encodeStart(JsonOps.INSTANCE, ship).getOrThrow();
            pool.near(ShipRecord.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow().ballast(), ship.ballast(), 1.0E-6,
                    "the tanks are saved");
            seat.press(new PilotKeys(PilotKeys.RISE));
            pool.tick(1200);
            helper.assertTrue(ship.ballast() == 0, "the tanks are empty: " + ship.ballast());
            pool.near(ship.motion().y(), floats, 0.1, "it floats as it did");

            // Pushed under without being made to dive, it comes up again by itself.
            seat.press(PilotKeys.NONE);
            ShipMotion m = ship.motion();
            pool.host.setMotion(ship.id(), new ShipMotion(m.x(), m.y() - 3, m.z(), m.qx(), m.qy(), m.qz(),
                    m.qw(), 0, -3, 0, 0, 0, 0));
            for (int i = 0; i < 1200; i++) {
                pool.tick(1);
                helper.assertTrue(ship.ballast() == 0, "it takes on no water: " + ship.ballast());
            }
            pool.near(ship.motion().y(), m.y(), 0.15, "it is up again");
            leave(seat);
        }
        helper.succeed();
    }
}
