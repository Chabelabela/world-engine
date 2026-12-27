package io.github.chabelabela.worldengine.gametest;

import com.mojang.authlib.GameProfile;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.ShipAssembly;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.Shipyard;
import io.github.chabelabela.worldengine.ship.ride.AheadOfLand;
import io.github.chabelabela.worldengine.ship.ride.HostRiders;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.github.chabelabela.worldengine.ship.sync.ShipSync;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

/**
 * Entities aboard ships on a real server (M2d). Each test builds a ship high above its area, where there is nothing
 * else, in a host of its own without gravity, and ticks the host and the entities itself, all within one server tick.
 */
public class RideGameTests {
    /** Each test's plots, apart from every other test's. */
    static final AtomicInteger PLOTS = new AtomicInteger(300_000);
    /** Blocks above the test's area. */
    private static final int HIGH = 60;

    /** A 7x7 deck of planks with its Ship Core in the middle, a wall along its east edge and a roof beside it. */
    static final class Deck implements AutoCloseable {
        final GameTestHelper helper;
        final ServerLevel level;
        final ShipHost host;
        private boolean stopped;
        final ShipRecord ship;

        /** Those who are sent the ship, and who is aboard. */
        final List<ShipSync.Viewer> viewers = new ArrayList<>();

        Deck(GameTestHelper helper) {
            this(helper, false, false);
        }

        /** With {@code seams}, the ship crosses planets' seams; {@code threaded}, its physics has its own thread. */
        Deck(GameTestHelper helper, boolean seams, boolean threaded) {
            this(helper, viewers -> seams ? ShipHost.forSeamTest(helper.getLevel(), PLOTS.getAndAdd(16),
                    () -> viewers, (x, y, z) -> 0, threaded) : ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16),
                    () -> viewers, (x, y, z) -> 0));
        }

        /** With a host of the test's own, made for those who will be sent the ship. */
        Deck(GameTestHelper helper, Function<List<ShipSync.Viewer>, ShipHost> made) {
            this.helper = helper;
            this.level = helper.getLevel();
            this.host = made.apply(viewers);
            BlockPos core = helper.absolutePos(new BlockPos(3, 0, 3)).above(HIGH);
            for (BlockPos pos : BlockPos.betweenClosed(core.offset(-3, -1, -3), core.offset(3, -1, 3))) {
                level.setBlock(pos, Blocks.OAK_PLANKS.defaultBlockState(), Block.UPDATE_ALL);
            }
            for (BlockPos pos : BlockPos.betweenClosed(core.offset(3, 0, -3), core.offset(3, 2, 3))) {
                level.setBlock(pos, Blocks.OAK_PLANKS.defaultBlockState(), Block.UPDATE_ALL);
            }
            level.setBlock(core, WorldEngineBlocks.shipCore().defaultBlockState(), Block.UPDATE_ALL);
            ShipAssembly.Result result = ShipAssembly.assemble(host, core);
            helper.assertTrue(result.ok(), "assembled: " + result.error());
            ship = result.ship();
            host.tick();
            for (int t = 0; ship.mass() == null && t < 20; t++) { // physics on a thread of its own weighs it
                host.settle();
                host.tick();
            }
        }

        /** The world place of (x, y, z) in the ship, whose deck's top is y = 0 and its core at (0, 0, 0). */
        Vec3 at(double x, double y, double z) {
            return ship.frame().toWorld(new Vec3(x, y, z));
        }

        Vec3 place(Entity entity) {
            return ship.frame().toShip(entity.position());
        }

        void motion(double[] turn, double vx, double vy, double vz, double wy) {
            ShipMotion m = ship.motion();
            double[] q = turn == null ? new double[] {m.qx(), m.qy(), m.qz(), m.qw()} : turn;
            host.setMotion(ship.id(), new ShipMotion(m.x(), m.y(), m.z(), q[0], q[1], q[2], q[3], vx, vy, vz, 0, wy,
                    0));
        }

        /** {@code count} ticks as a server has them: the entities move, then the ship. */
        void tick(int count, Entity... entities) {
            for (int t = 0; t < count; t++) {
                for (Entity entity : entities) {
                    level.tickNonPassenger(entity);
                }
                host.tick();
            }
        }

        Pig pig(Vec3 at) {
            level.getChunk(BlockPos.containing(at)); // mobs don't move where nothing is loaded
            Pig pig = EntityTypes.PIG.create(level, EntitySpawnReason.COMMAND);
            pig.setPos(at);
            pig.setOldPosAndRot();
            pig.removeFreeWill();
            level.addFreshEntity(pig);
            // Ships find it only once the level has been told that its chunk is there.
            for (int n = 0; level.getEntity(pig.getUUID()) == null && n < 10_000; n++) {
                level.getChunkSource().pollTask();
            }
            helper.assertTrue(level.getEntity(pig.getUUID()) == pig, "the pig is there");
            return pig;
        }

        void near(Vec3 is, Vec3 wanted, double tolerance, String what) {
            helper.assertTrue(is.distanceTo(wanted) <= tolerance, what + ": " + is + ", wanted " + wanted);
        }

        @Override
        public void close() {
            helper.assertTrue(host.failure() == null, "physics runs: " + host.failure());
            if (!stopped) {
                host.ships().all().forEach(one -> host.remove(one.id())); // also what came off it
                host.close();
            }
        }

        /** As when the server stops: the ship is let go of, but stays saved. */
        void stop() {
            host.close();
            stopped = true;
        }
    }

    static double[] roll(double degrees) {
        double half = Math.toRadians(degrees) / 2;
        return new double[] {0, 0, Math.sin(half), Math.cos(half)};
    }

    @GameTest
    public void anItemLandsOnAMovingDeckAndStaysThere(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            deck.motion(null, 3, 1, -2, 0);
            Vec3 above = deck.at(-1.5, 1.5, 1.5);
            ItemEntity item = new ItemEntity(deck.level, above.x, above.y, above.z, new ItemStack(Items.DIAMOND), 0, 0,
                    0);
            deck.level.addFreshEntity(item);
            deck.tick(30, item);
            helper.assertTrue(Riding.ship(item) == deck.ship.id(), "it is aboard");
            helper.assertTrue(item.onGround(), "it lies on the deck");
            Vec3 place = deck.place(item);
            helper.assertTrue(Math.abs(place.y) < 1.0E-4, "on top of the deck: " + place);
            deck.tick(60, item);
            deck.near(deck.place(item), place, 0.02, "it stays where it lies");
            helper.assertTrue(deck.at(0, 0, 0).distanceTo(above) > 10, "the ship did move");
            item.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void aMobTurnsWithTheShip(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            Pig pig = deck.pig(deck.at(-2, 0, -1));
            deck.tick(5, pig);
            Vec3 place = deck.place(pig);
            float yaw = pig.getYRot();
            ShipFrame before = deck.ship.frame();
            deck.motion(null, 2, 0, 0, Math.toRadians(45));
            deck.tick(40, pig);
            deck.near(deck.place(pig), place, 0.02, "it keeps its place");
            float turned = pig.getYRot() - yaw;
            float ship = before.yawTo(deck.ship.frame());
            helper.assertTrue(Math.abs(ship + 90) < 10, "the ship turned anticlockwise: " + ship);
            helper.assertTrue(Math.abs(turned - ship) < 0.2, "it turned with the ship by " + ship + ": " + turned);
            helper.assertTrue(Riding.ship(pig) == deck.ship.id() && pig.onGround(), "it stands aboard");
            pig.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void everyoneStaysAboardAShipThatIsPutElsewhere(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            Pig pig = deck.pig(deck.at(-2, 0, -1));
            deck.tick(5, pig);
            Vec3 place = deck.place(pig);
            for (Vec3 way : new Vec3[] {new Vec3(0, 12, 0), new Vec3(7, -9, 30), new Vec3(300_000, 0, -200_000)}) {
                ShipMotion m = deck.ship.motion();
                // As a command does: after the ships' tick, before the entities'.
                deck.host.setMotion(deck.ship.id(), new ShipMotion(m.x() + way.x, m.y() + way.y, m.z() + way.z, m.qx(),
                        m.qy(), m.qz(), m.qw(), 0, 0, 0, 0, 0, 0));
                for (int t = 0; t < 10; t++) {
                    deck.tick(1, pig);
                    deck.near(deck.place(pig), place, 1.0E-3, "it keeps its place, moved by " + way + ", tick " + t);
                    helper.assertTrue(Riding.ship(pig) == deck.ship.id() && pig.onGround(), "it stands aboard");
                }
            }
            pig.discard();
        }
        helper.succeed();
    }

    /** A fast ship may be where no chunk is ready yet. Vanilla hides everyone there but players. */
    @GameTest(maxTicks = 100_000) // chunks take their time, and a GameTest server's ticks don't
    public void whoeverIsAboardIsThereEvenWhereNoChunkIs(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            Pig pig = deck.pig(deck.at(-2, 0, -1));
            deck.tick(5, pig);
            ShipMotion m = deck.ship.motion();
            for (double x : new double[] {600_000, 0, 650_000}) {
                deck.host.setMotion(deck.ship.id(), new ShipMotion(m.x() + x, m.y(), m.z(), m.qx(), m.qy(), m.qz(),
                        m.qw(), 0, 0, 0, 0, 0, 0));
                deck.tick(3, pig);
                helper.assertTrue(deck.level.getEntity(pig.getId()) == pig, "it is in the level, moved by " + x);
            }
            // Out there it falls off, and is as any other: hidden until its chunk is there, and then not shown twice.
            pig.setPos(deck.at(300, 5, 0));
            deck.tick(2);
            helper.assertTrue(Riding.ship(pig) == 0, "it has left the ship");
            helper.assertTrue(deck.level.getEntity(pig.getId()) == null, "it is hidden, as no chunk is there");
            ChunkPos chunk = pig.chunkPosition();
            deck.level.getChunkSource().addTicketWithRadius(TicketType.FORCED, chunk, 1);
            deck.level.getChunk(chunk.x(), chunk.z());
            helper.startSequence()
                    // By then it may have been saved and loaded again: as another entity, but the same pig.
                    .thenWaitUntil(() -> helper.assertTrue(deck.level.getEntity(pig.getUUID()) != null,
                            "it is shown again with its chunk"))
                    .thenExecute(() -> {
                        deck.level.getChunkSource().removeTicketWithRadius(TicketType.FORCED, chunk, 1);
                        deck.level.getEntity(pig.getUUID()).discard();
                    })
                    .thenSucceed();
        }
    }

    @GameTest
    public void aMobStandsAndWalksOnATiltedDeck(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            deck.motion(roll(25), 0, 0, 0, 0);
            deck.tick(1);
            Pig pig = deck.pig(deck.at(-1.5, 0.3, 0.5));
            deck.tick(20, pig);
            Vec3 place = deck.place(pig);
            helper.assertTrue(pig.onGround() && Math.abs(place.y) < 1.0E-4, "it stands on the deck: " + place);
            deck.tick(60, pig);
            deck.near(deck.place(pig), place, 1.0E-3, "it doesn't slide");
            for (int t = 0; t < 10; t++) {
                pig.setDeltaMovement(new Vec3(0.1, pig.getDeltaMovement().y, 0));
                deck.tick(1, pig);
            }
            Vec3 walked = deck.place(pig).subtract(place);
            helper.assertTrue(walked.x > 0.8 && walked.x < 1.6 && Math.abs(walked.y) < 1.0E-3
                    && Math.abs(walked.z) < 1.0E-3, "it walks along the deck: " + walked);
            helper.assertTrue(pig.onGround(), "on it all the while");
            pig.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void everythingStaysAboardAShipThatIsThrownAbout(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            Pig pig = deck.pig(deck.at(-1.5, 0, 1.5));
            ArmorStand stand = new ArmorStand(deck.level, 0, 0, 0);
            stand.setPos(deck.at(-2, 0, -2));
            deck.level.addFreshEntity(stand);
            Vec3 at = deck.at(1.5, 0.5, -1.5);
            ItemEntity item = new ItemEntity(deck.level, at.x, at.y, at.z, new ItemStack(Items.DIAMOND), 0, 0, 0);
            deck.level.addFreshEntity(item);
            Entity[] all = {pig, stand, item};
            deck.tick(30, all);
            Vec3[] places = {deck.place(pig), deck.place(stand), deck.place(item)};
            double[][] motions = {{0, 20, 0, 5, 40}, {0, 100, 0, 0, 0}, {20, 10, 0, 0, 30}, {-30, 0, 10, 0, -60},
                {0, 0, 0, 0, 0}};
            for (double[] m : motions) {
                deck.motion(roll(m[0]), m[1], m[2], m[3], Math.toRadians(m[4]));
                for (int t = 0; t < 40; t++) {
                    deck.tick(1, all);
                    for (int i = 0; i < all.length; i++) {
                        String what = all[i].getType().toShortString() + ", " + t + " ticks after rolling to " + m[0];
                        helper.assertTrue(Riding.ship(all[i]) == deck.ship.id() && all[i].onGround(), what
                                + ": aboard, at " + deck.place(all[i]) + ", was at " + places[i]);
                        deck.near(deck.place(all[i]), places[i], 0.05, what);
                    }
                }
            }
            for (Entity entity : all) {
                entity.discard();
            }
        }
        helper.succeed();
    }

    @GameTest
    public void aWallStopsAMob(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            deck.motion(null, 4, 0, 3, Math.toRadians(30));
            Pig pig = deck.pig(deck.at(1.5, 0, 1.5));
            deck.tick(3, pig);
            boolean stopped = false;
            for (int t = 0; t < 30; t++) {
                Vec3 east = deck.ship.frame().turnToWorld(new Vec3(0.2, 0, 0));
                pig.setDeltaMovement(new Vec3(east.x, pig.getDeltaMovement().y, east.z));
                deck.tick(1, pig);
                stopped |= pig.horizontalCollision;
            }
            Vec3 place = deck.place(pig);
            // The wall's face is at x = 3; a pig is 0.9 wide.
            helper.assertTrue(Math.abs(place.x - 2.55) < 1.0E-3, "it stands against the wall: " + place);
            helper.assertTrue(stopped, "and it knows");
            pig.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void aShipPushesAndLiftsWhatItRunsInto(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            // A pig that hovers beside the ship's wall, and one above its deck.
            Pig aside = deck.pig(deck.at(5, 1, 0));
            aside.setNoGravity(true);
            Pig above = deck.pig(deck.at(-1, 2, 0));
            above.setNoGravity(true);
            deck.motion(null, 4, 0, 0, 0);
            deck.tick(15, aside);
            Vec3 place = deck.place(aside);
            helper.assertTrue(place.x > 4.44 && place.x < 4.75, "the wall pushes it along: " + place);
            helper.assertTrue(Riding.ship(aside) == 0, "without it being aboard");
            deck.motion(null, 0, 8, 0, 0);
            above.setPos(deck.at(-1, 2, 0));
            deck.tick(10, above);
            helper.assertTrue(Math.abs(deck.place(above).y) < 0.01, "the deck lifts it: " + deck.place(above));
            helper.assertTrue(Riding.ship(above) == deck.ship.id(), "it is aboard");
            aside.discard();
            above.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void aFastShipDoesNotPassThrough(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            // The ship rises at 60 m/s (3 blocks a tick) against a pig that falls at 3 blocks a tick.
            Pig pig = deck.pig(deck.at(-1, 25, 1));
            pig.setDeltaMovement(0, -3, 0);
            deck.motion(null, 0, 60, 0, 0);
            deck.tick(20, pig);
            Vec3 place = deck.place(pig);
            helper.assertTrue(Math.abs(place.y) < 0.01, "it is on the deck: " + place);
            helper.assertTrue(Riding.ship(pig) == deck.ship.id(), "aboard");
            pig.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void aMobALittleInsideTheDeckLandsOnIt(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            deck.motion(roll(10), 0, 0, 0, 0);
            deck.tick(1);
            // Vanilla does the movement that gets the first out of the deck, but not one as small as the second's.
            for (double depth : new double[] {0.02, 0.00001}) {
                Pig pig = deck.pig(deck.at(-2, -depth, 1));
                deck.tick(5, pig);
                Vec3 place = deck.place(pig);
                helper.assertTrue(Riding.ship(pig) == deck.ship.id() && pig.onGround() && Math.abs(place.y) < 1.0E-4,
                        "it stands on the deck: " + place);
                for (int t = 0; t < 10; t++) {
                    pig.setDeltaMovement(new Vec3(0.1, pig.getDeltaMovement().y, 0));
                    deck.tick(1, pig);
                }
                Vec3 walked = deck.place(pig).subtract(place);
                helper.assertTrue(walked.x > 0.8 && Math.abs(walked.y) < 1.0E-4 && pig.onGround(),
                        "and walks on it: " + walked);
                pig.discard();
            }
        }
        helper.succeed();
    }

    /** Its feet stay where they are, and it lies down: beside a wall there is no room for that. */
    @GameTest
    public void whoStandsByAWallIsNotInItOnceTheShipTipsOver(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            for (double x : new double[] {2.7, 2.2, 1.5}) {
                deck.motion(roll(0), 0, 0, 0, 0);
                deck.tick(1);
                ArmorStand stand = new ArmorStand(deck.level, 0, 0, 0);
                stand.setPos(deck.at(x, 0, 2));
                deck.level.addFreshEntity(stand);
                deck.tick(5, stand);
                helper.assertTrue(stand.onGround() && Riding.ship(stand) == deck.ship.id(), "it stands on the deck");
                for (int degrees = 0; degrees <= 85; degrees += 5) {
                    deck.motion(roll(degrees), 0, 0, 0, 0);
                    deck.tick(1, stand);
                    helper.assertTrue(Riding.ship(stand) == deck.ship.id()
                            && ShipRides.fits(stand, stand.getBbWidth(), stand.getBbHeight()), "from " + x + ", at "
                            + degrees + " degrees, it is clear of the ship: " + deck.place(stand) + " along "
                            + Riding.of(stand).up());
                    if (Riding.of(stand).up() == Direction.EAST) {
                        break; // from here on it falls along the deck
                    }
                }
                helper.assertTrue(Riding.of(stand).up() == Direction.EAST, "the wall is above it now");
                stand.discard();
            }
        }
        helper.succeed();
    }

    /** With walls all around there is no room to lie down in any way: it stays as it stood until there is. */
    @GameTest
    public void whoHasNoRoomToLieDownStaysClearOfTheWalls(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            BlockPos middle = BlockPos.containing(deck.ship.toPlot(new Vec3(0.5, 0.5, 2.5)));
            for (BlockPos pos : BlockPos.betweenClosed(middle.offset(-1, 0, -1), middle.offset(1, 2, 1))) {
                if (pos.getX() != middle.getX() || pos.getZ() != middle.getZ()) {
                    deck.level.setBlock(pos, Blocks.OAK_PLANKS.defaultBlockState(), Block.UPDATE_ALL);
                }
            }
            deck.tick(2);
            ArmorStand stand = new ArmorStand(deck.level, 0, 0, 0);
            stand.setPos(deck.at(0.5, 0, 2.5));
            deck.level.addFreshEntity(stand);
            deck.tick(5, stand);
            helper.assertTrue(stand.onGround() && Riding.ship(stand) == deck.ship.id(), "it stands on the deck");
            for (int t = 0; t <= 36; t++) {
                int degrees = 5 * Math.min(t, 36 - t); // over to one side, and back
                deck.motion(roll(degrees), 0, 0, 0, 0);
                deck.tick(1, stand);
                helper.assertTrue(Riding.ship(stand) == deck.ship.id()
                        && ShipRides.fits(stand, stand.getBbWidth(), stand.getBbHeight()), "at " + degrees
                        + " degrees it is clear of the walls: " + deck.place(stand) + " along "
                        + Riding.of(stand).up());
            }
            helper.assertTrue(Riding.of(stand).up() == Direction.UP, "it stands: " + Riding.of(stand).up());
            deck.near(deck.place(stand), new Vec3(0.5, 0, 2.5), 0.3, "where it stood");
        }
        helper.succeed();
    }

    @GameTest
    public void aMobInsideTheHullGetsOut(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            // In the lowest block of the wall, over the deck.
            Pig pig = deck.pig(deck.at(2.6, 0.4, 0));
            deck.tick(10, pig);
            Vec3 place = deck.place(pig);
            helper.assertTrue(Riding.ship(pig) == deck.ship.id() && pig.onGround()
                    && ShipRides.standsAt(pig, deck.ship, place, Direction.UP), "it stands on the ship: " + place);
        }
        helper.succeed();
    }

    @GameTest
    public void aMobLeavesWithTheShipsSpeed(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            Pig pig = deck.pig(deck.at(-3, 0, 0.5));
            deck.motion(null, 0, 0, 5, 0);
            deck.tick(30, pig); // it lands, and slides to a stop
            pig.setNoGravity(true);
            helper.assertTrue(Riding.ship(pig) == deck.ship.id(), "aboard");
            // Off the west edge: it stays aboard until it is out of reach, and then keeps the ship's speed.
            Vec3 before = pig.position();
            for (int t = 0; t < 60 && Riding.ship(pig) != 0; t++) {
                pig.setDeltaMovement(new Vec3(-0.3, 0, pig.getDeltaMovement().z));
                before = pig.position();
                deck.tick(1, pig);
            }
            helper.assertTrue(Riding.ship(pig) == 0, "it left at " + deck.place(pig));
            helper.assertTrue(pig.position().z - before.z > 0.2, "carried to the last");
            Vec3 speed = pig.getDeltaMovement();
            Vec3 ship = deck.ship.velocityAt(pig.position());
            helper.assertTrue(ship.z > 0.2 && Math.abs(speed.z - ship.z) < 1.0E-3, "it flies on with the ship's speed, "
                    + ship + ": " + speed);
            pig.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void playersNearbyAreToldWhoIsAboard(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            int id = deck.ship.id();
            ShipSyncGameTests.Viewer first = new ShipSyncGameTests.Viewer(deck.level, deck.at(0, 3, 0));
            deck.viewers.add(first);
            deck.motion(null, 5, 0, 0, 0.5);
            Pig pig = deck.pig(deck.at(-1, 0.5, 1));
            deck.tick(20, pig);
            ShipPayloads.Rider rider = first.riders.get(id).get(pig.getId());
            helper.assertTrue(rider != null && rider.standing() && rider.up() == Direction.UP, "the pig: " + rider);
            deck.near(rider.place(), deck.place(pig), 1.0E-3, "at its place");
            int told = first.received(ShipPayloads.Riders.class).size();
            deck.tick(20, pig);
            helper.assertTrue(first.received(ShipPayloads.Riders.class).size() == told,
                    "nothing more while it stands still, however the ship moves");
            // One who comes later is told who is there already.
            ShipSyncGameTests.Viewer late = new ShipSyncGameTests.Viewer(deck.level, deck.at(0, 3, 0));
            deck.viewers.add(late);
            deck.tick(ShipSync.TRACK_TICKS, pig);
            helper.assertTrue(late.riders.containsKey(id) && late.riders.get(id).containsKey(pig.getId()),
                    "a later viewer knows it too");
            pig.discard();
            deck.tick(1);
            helper.assertTrue(first.riders.get(id).isEmpty() && late.riders.get(id).isEmpty(), "it is gone for both");
        }
        helper.succeed();
    }

    // ------------------------------------------------------------------------------------------------ players

    static ServerPlayer player(GameTestHelper helper, Vec3 at) {
        ServerLevel level = helper.getLevel();
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(
                new GameProfile(UUID.randomUUID(), "rider"), false);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(),
                cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        player.setGameMode(GameType.SURVIVAL);
        player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        teleport(player, at);
        return player;
    }

    /** Teleports {@code player} as a command would, and confirms it as their client would. */
    private static void teleport(ServerPlayer player, Vec3 at) {
        player.connection.teleport(at.x, at.y, at.z, 0, 0);
        player.connection.resetPosition(); // as at the start of every tick
        // The teleport's number isn't public; those it isn't are ignored.
        for (int id = 1; id <= 8; id++) {
            player.connection.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(id, at.x, at.y, at.z,
                    0, 0));
        }
    }

    /** What a client sends each tick its player is aboard: where in the ship, then the move. */
    static void send(ServerPlayer player, int ship, Vec3 place, Vec3 world) {
        send(player, ship, place, Direction.UP, world);
    }

    /** As {@link #send(ServerPlayer, int, Vec3, Vec3)}, for one who stands along {@code up}. */
    private static void send(ServerPlayer player, int ship, Vec3 place, Direction up, Vec3 world) {
        HostRiders.told(player, ship == 0 ? ShipPayloads.Aboard.NONE
                : new ShipPayloads.Aboard(ship, place, up, true));
        player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Pos(world, true, false));
        player.connection.handleClientTickEnd(new ServerboundClientTickEndPacket());
        player.connection.tick();
    }

    @GameTest
    public void aPlayerIsWhereTheyAreInTheShip(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            int id = deck.ship.id();
            ServerPlayer player = player(helper, deck.at(-1, 0, -1));
            try {
                deck.motion(null, 6, 0, 0, Math.toRadians(20));
                Vec3 late = deck.at(-1, 0, -1);
                Vec3 place = new Vec3(-1, 0, -1);
                for (int t = 0; t < 40; t++) {
                    // The client's ship is a few ticks behind, so the move is to where the ship was.
                    place = place.add(0, 0, 0.05);
                    send(player, id, place, late);
                    late = deck.at(place.x, place.y, place.z);
                    deck.host.tick();
                    deck.near(player.position(), deck.at(place.x, place.y, place.z), 1.0E-6, "tick " + t);
                }
                helper.assertTrue(Riding.ship(player) == id, "aboard");
                // With nothing sent, they are carried on.
                deck.tick(20);
                deck.near(player.position(), deck.at(place.x, place.y, place.z), 1.0E-6, "carried");

                // Into the wall, or the core: refused, and they stay where they were.
                send(player, id, new Vec3(3.5, 1, 1), late);
                deck.near(deck.place(player), place, 1.0E-6, "not into the wall");
                helper.assertTrue(player.getInventory() != null && !player.isRemoved(), "still in the game");
            } finally {
                helper.getLevel().getServer().getPlayerList().remove(player);
            }
        }
        helper.succeed();
    }

    /** Their client turns them about their middle and out of the wall: no way leads there that the server could check. */
    @GameTest
    public void aPlayerTurnsOverAsTheirClientSays(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            int id = deck.ship.id();
            ServerPlayer player = player(helper, deck.at(2.2, 0, 2));
            try {
                Vec3 place = new Vec3(2.2, 0, 2);
                send(player, id, place, player.position());
                deck.motion(roll(60), 0, 0, 0, 0);
                deck.host.tick();
                deck.near(deck.place(player), place, 1.0E-6, "they are by the wall");
                Vec3 over = new Vec3(1.2, 0.9, 2);
                send(player, id, over, Direction.EAST, player.position());
                deck.near(deck.place(player), over, 1.0E-6, "they turned over");
                Vec3 on = over.subtract(0.1, 0, 0);
                send(player, id, on, Direction.EAST, player.position());
                deck.near(deck.place(player), on, 1.0E-6, "and go on from there");
                helper.assertTrue(Riding.of(player).up() == Direction.EAST, "along " + Riding.of(player).up());
                // Behind the wall there is room, too, but nobody gets there by saying that they turn over.
                deck.motion(roll(0), 0, 0, 0, 0);
                deck.host.tick();
                send(player, id, place, player.position());
                deck.near(deck.place(player), place, 1.0E-6, "they stand by the wall again");
                deck.motion(roll(60), 0, 0, 0, 0);
                deck.host.tick();
                send(player, id, new Vec3(4.4, 0.9, 2), Direction.EAST, player.position());
                helper.assertTrue(deck.place(player).x < 3, "not through the wall: " + deck.place(player));
            } finally {
                FlightGameTests.leave(player);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void aPlayerBoardsAndLeavesOnlyFromNearby(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            int id = deck.ship.id();
            ServerPlayer player = player(helper, deck.at(-1, 0, 40));
            try {
                Vec3 far = player.position();
                send(player, id, new Vec3(0, 0, -1), far);
                helper.assertTrue(Riding.ship(player) == 0, "40 blocks away is too far to board");
                send(player, 12_345, new Vec3(0, 0, -1), far);
                send(player, id, new Vec3(Double.NaN, 0, -1), far);
                send(player, id, new Vec3(200, 0, -1), far);
                helper.assertTrue(Riding.ship(player) == 0 && player.position().distanceTo(far) < 1.0E-6,
                        "nor is there any ship 12345, or a place 200 blocks from the ship");
                teleport(player, deck.at(-1, 0, 5));
                send(player, id, new Vec3(-1, 0, 3), player.position());
                helper.assertTrue(Riding.ship(player) == id, "5 blocks is near enough");
                deck.near(deck.place(player), new Vec3(-1, 0, 3), 1.0E-6, "aboard");
                Vec3 beside = deck.at(-1, 0, 6);
                send(player, 0, Vec3.ZERO, beside);
                helper.assertTrue(Riding.ship(player) == 0, "left");
                deck.near(player.position(), beside, 1.0E-6, "beside the ship");
                deck.motion(null, 0, 0, -5, 0);
                deck.tick(10);
                deck.near(player.position(), beside, 1.0E-6, "the ship goes on without them");
            } finally {
                helper.getLevel().getServer().getPlayerList().remove(player);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void aTeleportTakesAPlayerOffTheShip(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            ServerPlayer player = player(helper, deck.at(-1, 0, -1));
            try {
                send(player, deck.ship.id(), new Vec3(-1, 0, -1), player.position());
                helper.assertTrue(HostRiders.berth(player) != null, "aboard");
                Vec3 away = deck.at(0, 30, 0);
                teleport(player, away);
                helper.assertTrue(Riding.ship(player) == 0 && HostRiders.berth(player) == null, "off the ship");
                deck.motion(null, 0, 0, 5, 0);
                deck.tick(5);
                deck.near(player.position(), away, 1.0E-6, "and left there");
            } finally {
                helper.getLevel().getServer().getPlayerList().remove(player);
            }
        }
        helper.succeed();
    }

    /** Down the side of a ship that hangs in the air, from its wall to the ground, or to {@code lowest}. */
    private static void ladder(Deck deck, int lowest) {
        for (int y = lowest; y <= 2; y++) {
            if (y < 0) {
                WeightGameTests.put(deck, 3, y, 0, Blocks.OAK_PLANKS.defaultBlockState());
            }
            WeightGameTests.put(deck, 4, y, 0, Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING,
                    Direction.EAST));
        }
        BlockPos under = BlockPos.containing(deck.at(4.5, -7.5, 0.5));
        for (BlockPos pos : BlockPos.betweenClosed(under.offset(-3, 0, -2), under.offset(3, 0, 2))) {
            deck.level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
        }
        deck.tick(2);
    }

    /** Whoever walks into a ship's ladder from the ground gets up on it, and is aboard from the first rung on. */
    @GameTest
    public void aLadderLeadsAboardFromTheGround(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            ladder(deck, -7);
            Pig pig = deck.pig(deck.at(5.6, -7, 0.5));
            int t = 0;
            for (; deck.place(pig).y < -3 && t < 100; t++) {
                pig.setDeltaMovement(-0.1, pig.getDeltaMovement().y, 0);
                deck.tick(1, pig);
                helper.assertTrue(deck.place(pig).y < -6.99 || Riding.ship(pig) == deck.ship.id(),
                        "aboard as soon as they climb: " + deck.place(pig));
            }
            helper.assertTrue(deck.place(pig).y >= -3, "they climb: " + deck.place(pig));
            // The ship goes sideways, and they with it.
            deck.motion(null, 0, 0, 2, 0);
            for (; deck.place(pig).y < 2.9 && t < 200; t++) {
                pig.setDeltaMovement(-0.1, pig.getDeltaMovement().y, 0);
                deck.tick(1, pig);
                helper.assertTrue(Math.abs(deck.place(pig).z - 0.5) < 0.05, "it takes them along: " + deck.place(pig));
            }
            for (int n = 0; n < 20; n++) {
                pig.setDeltaMovement(-0.05, pig.getDeltaMovement().y, 0);
                deck.tick(1, pig);
            }
            helper.assertTrue(pig.onGround() && Math.abs(deck.place(pig).y - 3) < 0.01, "on top of the wall: "
                    + deck.place(pig));
            pig.discard();
        }
        helper.succeed();
    }

    /** One that ends over the ground is caught by jumping up to it, and lets nobody fall past. */
    @GameTest
    public void aLadderIsCaughtInTheAir(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            ladder(deck, -5);
            Pig pig = deck.pig(deck.at(4.7, -7, 0.5));
            deck.tick(5, pig);
            helper.assertTrue(Riding.ship(pig) == 0 && pig.onGround(), "on the ground: " + deck.place(pig));
            pig.setDeltaMovement(0, 0.65, 0);
            for (int t = 0; Riding.ship(pig) == 0 && t < 20; t++) {
                deck.tick(1, pig);
            }
            helper.assertTrue(Riding.ship(pig) == deck.ship.id(), "caught: " + deck.place(pig));
            for (int t = 0; t < 30; t++) {
                pig.setDeltaMovement(-0.1, pig.getDeltaMovement().y, 0);
                deck.tick(1, pig);
            }
            helper.assertTrue(deck.place(pig).y > -3, "and climbed: " + deck.place(pig));
            pig.discard();
        }
        helper.succeed();
    }

    /** A ship is faster than land is generated, and the server doesn't wait for that because someone is aboard. */
    @GameTest
    public void nobodyAboardWaitsForLand(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            Pig pig = deck.pig(deck.at(0.5, 0, 0.5));
            ServerPlayer player = FlightGameTests.aboard(deck, 1.5, 0, 0.5);
            deck.tick(5, pig);
            ShipMotion m = deck.ship.motion();
            deck.host.setMotion(deck.ship.id(), new ShipMotion(m.x() + 3_000, m.y(), m.z() + 3_000, m.qx(), m.qy(),
                    m.qz(), m.qw(), 300, 0, 0, 0, 0, 0));
            deck.tick(1);
            Vec3 there = player.position();
            helper.assertTrue(there.distanceTo(deck.at(1.5, 0, 0.5)) < 0.1 && deck.place(pig).y > -0.1,
                    "they are aboard still: " + deck.place(player) + ", " + deck.place(pig));
            ChunkPos chunk = ChunkPos.containing(player.blockPosition());
            helper.assertTrue(deck.level.getChunkSource().getChunkNow(chunk.x(), chunk.z()) == null, "no land yet");
            player.doTick();
            send(player, deck.ship.id(), new Vec3(1.7, 0, 0.5), there);
            deck.level.tickNonPassenger(pig);
            helper.assertTrue(deck.level.getChunkSource().getChunkNow(chunk.x(), chunk.z()) == null,
                    "nor did anyone wait for it");
            // Once a second vanilla looks for structures around players, for which it needs less than the whole land.
            AheadOfLand.during(player, () -> helper.assertTrue(deck.level.structureManager()
                    .getAllStructuresAt(player.blockPosition()).isEmpty(), "no structures"));
            helper.assertTrue(!AheadOfLand.isThere(deck.level.getChunkSource(), chunk.x(), chunk.z(),
                    ChunkStatus.STRUCTURE_REFERENCES), "nor for where structures are");
            ChunkAccess part = deck.level.getChunk(chunk.x() + 40, chunk.z(), ChunkStatus.STRUCTURE_STARTS);
            AheadOfLand.during(player, () -> helper.assertTrue(deck.level.getChunk(chunk.x() + 40, chunk.z(),
                    ChunkStatus.STRUCTURE_STARTS) == part, "what is there of the land counts"));
            // Their ship's plot they do wait for. What the server does meanwhile is not about them.
            ChunkPos plot = new ChunkPos((Shipyard.ORIGIN_X >> 4) + 90_000, 7);
            List<Boolean> asAboard = new ArrayList<>();
            ServerChunkEvents.CHUNK_LOAD.register((level, loaded, isNew) -> {
                if (loaded.getPos().equals(plot)) {
                    asAboard.add(AheadOfLand.isAboard());
                }
            });
            AheadOfLand.during(player, () -> {
                helper.assertTrue(deck.level.getChunk(plot.x(), plot.z()).getPos().equals(plot), "the plot is there");
                helper.assertTrue(AheadOfLand.isAboard(), "and they are aboard still");
            });
            helper.assertTrue(asAboard.equals(List.of(false)), "others load it: " + asAboard);
            deck.tick(1);
            helper.assertTrue(Riding.ship(player) == deck.ship.id() && Riding.ship(pig) == deck.ship.id()
                    && deck.place(player).distanceTo(new Vec3(1.7, 0, 0.5)) < 0.1 && player.getHealth() == 20,
                    "they walk about: " + deck.place(player));
            helper.assertTrue(!deck.level.getBlockState(BlockPos.containing(there)).is(Blocks.VOID_AIR)
                    && deck.level.getChunkSource().getChunkNow(chunk.x(), chunk.z()) != null, "others get it as ever");
            pig.discard();
            FlightGameTests.leave(player);
        }
        helper.succeed();
    }

    /** No one is near a stage that was let go, so its blocks aren't loaded: they are, before it loses any. */
    @GameTest(maxTicks = 40_000) // a test server's ticks take next to no time, but loading does
    public void aShipNoOneSeesIsLoadedBeforeItBurns(GameTestHelper helper) {
        Deck deck = new Deck(helper);
        BlockPos anchor = deck.ship.anchor();
        int[] asked = {0};
        helper.onEachTick(() -> {
            boolean there = deck.level.getChunkSource().getChunkNow(anchor.getX() >> 4, anchor.getZ() >> 4) != null;
            if (asked[0] == 0 && !there) {
                asked[0]++;
                helper.assertTrue(!deck.host.sync().isPlotReady(deck.ship), "it isn't ready");
                helper.assertTrue(deck.level.getChunkSource().getChunkNow(anchor.getX() >> 4, anchor.getZ() >> 4)
                        == null, "and no one waits for it");
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(asked[0] > 0, "its blocks are put away");
            helper.assertTrue(deck.host.sync().isPlotReady(deck.ship), "they come back");
            helper.assertTrue(deck.level.getBlockState(anchor).is(WorldEngineBlocks.shipCore()), "all of them");
            deck.close();
        });
    }
}
