package io.github.chabelabela.worldengine.gametest;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.nativebridge.OverGround;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetLayout;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.planet.SeamBand;
import io.github.chabelabela.worldengine.planet.SeamBands;
import io.github.chabelabela.worldengine.ship.ride.HostRiders;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.SeamJump;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.github.chabelabela.worldengine.ship.sync.ShipSync;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

/**
 * Ships crossing the home planet's seams on a real server (M2e): each is put near a seam, in the flat GameTest level,
 * and flies over it without gravity.
 */
public class ShipSeamGameTests {
    private static final PlanetLayout HOME = Planets.HOME.layout();
    private static final int N = Planets.HOME.cells();
    private static final double Y = 200;

    /** Keeps the chunks within three of some places loaded, as a ship's own tickets do in time. */
    record Ground(ServerLevel level, List<ChunkPos> chunks) implements AutoCloseable {
        static Ground at(ServerLevel level, double... places) {
            List<ChunkPos> chunks = new ArrayList<>();
            for (int i = 0; i < places.length; i += 2) {
                ChunkPos pos = new ChunkPos(Mth.floor(places[i]) >> 4, Mth.floor(places[i + 1]) >> 4);
                level.getChunkSource().addTicketWithRadius(TicketType.FORCED, pos, 4);
                for (int dx = -3; dx <= 3; dx++) {
                    for (int dz = -3; dz <= 3; dz++) {
                        level.getChunk(pos.x() + dx, pos.z() + dz);
                    }
                }
                chunks.add(pos);
            }
            return new Ground(level, chunks);
        }

        @Override
        public void close() {
            chunks.forEach(pos -> level.getChunkSource().removeTicketWithRadius(TicketType.FORCED, pos, 4));
        }
    }

    /** The middle of the ship's mass: what crosses. */
    private static Vec3 middle(RideGameTests.Deck deck) {
        return deck.at(deck.ship.mass().cx(), deck.ship.mass().cy(), deck.ship.mass().cz());
    }

    /** Puts the ship's middle at (x, z), turned by {@code q}, moving and turning about the world's up. */
    private static void put(RideGameTests.Deck deck, double x, double z, double[] q, Vec3 v, double wy) {
        ShipMotion m = deck.ship.motion();
        deck.host.setMotion(deck.ship.id(), new ShipMotion(m.x(), Y, m.z(), q[0], q[1], q[2], q[3], v.x, v.y, v.z, 0,
                wy, 0));
        Vec3 off = new Vec3(x, 0, z).subtract(middle(deck));
        m = deck.ship.motion();
        deck.host.setMotion(deck.ship.id(), new ShipMotion(m.x() + off.x, Y, m.z() + off.z, q[0], q[1], q[2], q[3],
                v.x, v.y, v.z, 0, wy, 0));
    }

    /** Someone who sees the ship from wherever they are, and has {@code player}'s name. */
    private static ShipSyncGameTests.Viewer viewer(RideGameTests.Deck deck, UUID player) {
        ShipSyncGameTests.Viewer viewer = new ShipSyncGameTests.Viewer(deck.level, Vec3.ZERO) {
            @Override
            public UUID id() {
                return player;
            }

            @Override
            public Vec3 position() {
                return middle(deck);
            }
        };
        deck.viewers.add(viewer);
        return viewer;
    }

    @GameTest
    public void aShipCrossesARotatedSeamWithEveryoneAboard(GameTestHelper helper) {
        // North's west edge meets E0 three quarter turns round: flying west carries on flying south.
        double edge = HOME.faceOriginX(PlanetFace.NORTH);
        double z = HOME.faceOriginZ(PlanetFace.NORTH) + 500;
        SeamBand band = PlanetTerrain.bands().at(Mth.floor(edge - 10), Mth.floor(z));
        SeamJump jump = SeamJump.across(band);
        helper.assertTrue(jump.turns() == 3, "the seam turns by three quarters: " + jump);
        Vec3 far = jump.move(new Vec3(edge - SeamBands.TELEPORT_DEPTH - 15, Y, z));
        try (Ground ground = Ground.at(helper.getLevel(), edge - SeamBands.TELEPORT_DEPTH + 10, z, far.x, far.z);
                RideGameTests.Deck deck = new RideGameTests.Deck(helper, true, false)) {
            int id = deck.ship.id();
            put(deck, edge - SeamBands.TELEPORT_DEPTH + 22, z, RideGameTests.roll(8), Vec3.ZERO, 0);
            ServerPlayer player = RideGameTests.player(helper, deck.at(-2, 0, 2));
            Pig pig = deck.pig(deck.at(-1, 0, -2));
            try {
                Vec3 place = new Vec3(-2, 0, 2);
                RideGameTests.send(player, id, place, deck.at(-2, 0, 2));
                ShipSyncGameTests.Viewer viewer = viewer(deck, player.getUUID());
                deck.tick(ShipSync.TRACK_TICKS, pig);
                helper.assertTrue(Riding.ship(player) == id && Riding.ship(pig) == id, "both are aboard");
                // 100 m/s, turning, 22 blocks short of where it crosses.
                Vec3 v = new Vec3(-100, 1, 7);
                put(deck, edge - SeamBands.TELEPORT_DEPTH + 22, z, RideGameTests.roll(8), v, 0.4);
                deck.tick(2, pig);
                Vec3 standing = deck.place(pig);
                Vec3 at = middle(deck);
                int crossed = -1;
                for (int t = 0; t < 12; t++) {
                    float yaw = player.getYRot();
                    float pigYaw = pig.getYRot();
                    deck.tick(1, pig);
                    Vec3 expected = at.add(v.scale(0.05));
                    if (crossed < 0 && middle(deck).distanceTo(at) > 1_000) {
                        crossed = t;
                        expected = jump.move(expected);
                        // The same way over the blocks, and as fast as before on the real planet.
                        double was = really(at, v);
                        v = jump.turn(v);
                        double by = was / really(expected, v);
                        helper.assertTrue(by > 1.05 && by < 1.1, "the grid is another there: " + by);
                        v = new Vec3(v.x * by, v.y, v.z * by);
                        helper.assertTrue(Math.abs(Mth.wrapDegrees(player.getYRot() - yaw - 270)) < 1e-3,
                                "the player's look turns: " + yaw + " to " + player.getYRot());
                        double turned = Mth.wrapDegrees(pig.getYRot() - pigYaw - 270);
                        helper.assertTrue(Math.abs(turned) < 3, "the mob's look turns: " + turned);
                    }
                    at = middle(deck);
                    deck.near(at, expected, 1e-6, "the ship flies on, tick " + t);
                    // The grid differs a little between the ship's middle and where it is taken to be.
                    deck.near(motion(deck), v, crossed == t ? 0.1 : 1e-6, "as fast");
                    v = motion(deck);
                    deck.near(deck.place(player), place, 1e-6, "the player keeps their place, tick " + t);
                    deck.near(deck.place(pig), standing, 0.01, "the mob keeps its place, tick " + t);
                    helper.assertTrue(pig.onGround() && Riding.ship(pig) == id && Riding.ship(player) == id,
                            "both stay aboard, tick " + t);
                }
                helper.assertTrue(crossed > 0, "it crossed");
                helper.assertTrue(Planets.at(Mth.floor(at.x), Mth.floor(at.z)).cell().face() == PlanetFace.E0,
                        "it is over E0 now: " + at);
                List<ShipPayloads.Jump> jumps = viewer.received(ShipPayloads.Jump.class);
                helper.assertTrue(jumps.size() == 1 && jumps.getFirst().equals(new ShipPayloads.Jump(id, jump)),
                        "one jump is told: " + jumps);
                helper.assertTrue(viewer.received(ShipPayloads.Start.class).size() == 1,
                        "and the ship isn't sent again");
                // Poses from before the jump are on this side, those from after it on the other.
                boolean over = false;
                for (CustomPacketPayload payload : viewer.received) {
                    if (payload instanceof ShipPayloads.Jump) {
                        over = true;
                    } else if (payload instanceof ShipPayloads.Poses poses) {
                        helper.assertTrue(Math.abs(poses.positions()[0] - at.x) < 200 == over, "poses in order");
                    }
                }
            } finally {
                pig.discard();
                player.connection.disconnect(Component.empty());
                player.discard();
            }
        }
        helper.succeed();
    }

    /** How fast something at {@code at} that moves by {@code v} over the blocks really is along the ground. */
    private static double really(Vec3 at, Vec3 v) {
        int x = Mth.floor(at.x);
        int z = Mth.floor(at.z);
        SeamBand band = PlanetTerrain.bands().at(x, z);
        PlanetFace face = band != null ? band.face() : Planets.at(x, z).cell().face();
        SpaceState there = WorldEngineMod.core().orbits().toSpace(0, new OverGround(face.id(),
                at.x - HOME.faceOriginX(face), at.y - LevelShape.SEA_LEVEL, at.z - HOME.faceOriginZ(face), v.x, 0, v.z),
                new SpaceClock(0, 0, 0)).state();
        return new Vec3(there.vx(), there.vy(), there.vz()).length();
    }

    /**
     * Off the middle of an edge, the grid's lines bend at the seam. A fast ship that crosses at a slant keeps its real
     * speed, or its orbit would be another; a slow one its speed over the blocks.
     */
    @GameTest
    public void aShipIsAsFastBeyondASeam(GameTestHelper helper) {
        double edge = HOME.faceOriginX(PlanetFace.NORTH);
        for (double offset : new double[] {1_500, N - 1_500}) {
            double z = HOME.faceOriginZ(PlanetFace.NORTH) + offset;
            SeamJump jump = SeamJump.across(PlanetTerrain.bands().at(Mth.floor(edge - 10), Mth.floor(z)));
            for (double speed : new double[] {200, 20, 3}) {
                Vec3 v = new Vec3(-speed, 0, speed);
                double x = edge - SeamBands.TELEPORT_DEPTH + speed / 20 * 2.5;
                Vec3 far = jump.move(new Vec3(edge - SeamBands.TELEPORT_DEPTH, Y, z));
                try (Ground ground = Ground.at(helper.getLevel(), x, z, far.x, far.z);
                        RideGameTests.Deck deck = new RideGameTests.Deck(helper, true, false)) {
                    put(deck, x, z, RideGameTests.roll(0), v, 0);
                    deck.tick(1);
                    double was = really(middle(deck), motion(deck));
                    deck.near(motion(deck), v, 1e-6, "it flies");
                    for (int t = 0; middle(deck).distanceTo(new Vec3(x, Y, z)) < 1_000; t++) {
                        helper.assertTrue(t < 10, "it crosses");
                        deck.tick(1);
                    }
                    for (int t = 0; t < 3; t++) {
                        Vec3 now = motion(deck);
                        String what = offset + ", " + speed + " m/s, tick " + t + ": " + now;
                        helper.assertTrue(now.normalize().distanceTo(jump.turn(v).normalize()) < 1e-6,
                                "straight on over the blocks, " + what);
                        double is = really(middle(deck), now);
                        if (speed > 3) {
                            helper.assertTrue(Math.abs(is / was - 1) < 0.01, was + " m/s, then " + is + ", " + what);
                            helper.assertTrue(Math.abs(now.length() / v.length() - 1) > 0.2, "which differs, " + what);
                        } else {
                            helper.assertTrue(Math.abs(now.length() - v.length()) < 1e-6, "as over the blocks, " + what);
                        }
                        deck.tick(1);
                    }
                }
            }
        }
        helper.succeed();
    }

    private static Vec3 motion(RideGameTests.Deck deck) {
        ShipMotion m = deck.ship.motion();
        return new Vec3(m.vx(), m.vy(), m.vz());
    }

    /** What the client says of its player's look before it has heard of the jump is from before it. */
    @GameTest
    public void aLookFromBeforeTheJumpIsTurned(GameTestHelper helper) {
        double edge = HOME.faceOriginX(PlanetFace.NORTH);
        double z = HOME.faceOriginZ(PlanetFace.NORTH) + 700;
        try (RideGameTests.Deck deck = new RideGameTests.Deck(helper, true, false)) {
            put(deck, edge - SeamBands.TELEPORT_DEPTH + 1, z, RideGameTests.roll(0), Vec3.ZERO, 0);
            ServerPlayer player = RideGameTests.player(helper, deck.at(-2, 0, 2));
            try {
                RideGameTests.send(player, deck.ship.id(), new Vec3(-2, 0, 2), deck.at(-2, 0, 2));
                viewer(deck, player.getUUID());
                deck.tick(ShipSync.TRACK_TICKS);
                put(deck, edge - SeamBands.TELEPORT_DEPTH + 1, z, RideGameTests.roll(0), new Vec3(-100, 0, 0), 0);
                deck.tick(2);
                helper.assertTrue(deck.place(player).distanceTo(new Vec3(-2, 0, 2)) < 1e-6
                        && player.getZ() - z < -500 || player.getZ() - z > 500, "across: " + player.position());
                look(player, 30);
                helper.assertTrue(Math.abs(Mth.wrapDegrees(player.getYRot() - 300)) < 1e-3,
                        "30 degrees there are 300 here: " + player.getYRot());
                HostRiders.followed(player);
                look(player, 300);
                helper.assertTrue(Math.abs(Mth.wrapDegrees(player.getYRot() - 300)) < 1e-3,
                        "once it has followed, its looks are right: " + player.getYRot());
                HostRiders.followed(player);
                look(player, 10);
                helper.assertTrue(Math.abs(Mth.wrapDegrees(player.getYRot() - 10)) < 1e-3,
                        "whatever else it says: " + player.getYRot());
            } finally {
                player.connection.disconnect(Component.empty());
                player.discard();
            }
        }
        helper.succeed();
    }

    private static void look(ServerPlayer player, float yaw) {
        player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Rot(yaw, 0, true, false));
    }

    /** With physics some ticks behind on its own thread, the ship must neither jump back nor cross twice. */
    @GameTest
    public void aShipCrossesOnceHoweverLatePhysicsIs(GameTestHelper helper) throws InterruptedException {
        double edge = HOME.faceOriginX(PlanetFace.NORTH);
        double z = HOME.faceOriginZ(PlanetFace.NORTH) + 900;
        SeamJump jump = SeamJump.across(PlanetTerrain.bands().at(Mth.floor(edge - 10), Mth.floor(z)));
        try (RideGameTests.Deck deck = new RideGameTests.Deck(helper, true, true)) {
            for (int wait = 0; deck.ship.mass() == null && wait < 1_000; wait++) {
                Thread.sleep(1);
            }
            put(deck, edge - SeamBands.TELEPORT_DEPTH + 40, z, RideGameTests.roll(0), new Vec3(-60, 0, 0), 0);
            for (int t = 0; t < 10; t++) {
                Thread.sleep(2);
                deck.tick(1); // until no motion from before it was put here is left
            }
            int crossed = 0;
            Vec3 at = middle(deck);
            for (int t = 0; t < 80; t++) {
                if (t % 7 == 0) {
                    Thread.sleep(3); // it catches up now and then
                }
                deck.tick(1);
                Vec3 now = middle(deck);
                if (now.distanceTo(at) > 1_000) {
                    crossed++;
                    at = jump.move(at);
                }
                // At most a few ticks of travel at a time, and never backwards.
                Vec3 way = now.subtract(at);
                Vec3 ahead = crossed == 0 ? new Vec3(-1, 0, 0) : jump.turn(new Vec3(-1, 0, 0));
                helper.assertTrue(way.dot(ahead) >= -1e-6 && way.length() < 20, "tick " + t + ": on by " + way);
                at = now;
            }
            helper.assertTrue(crossed == 1, "it crossed once: " + crossed);
        }
        helper.succeed();
    }

    @GameTest
    public void aShipGoesBackWhereTwoBandsMeet(GameTestHelper helper) {
        // E0's north band and North's west band meet in a square by the cube corner of E0, E1 and North.
        double side = HOME.faceOriginX(PlanetFace.NORTH) - SeamBands.WIDTH;
        double z = HOME.faceOriginZ(PlanetFace.E0) - 30;
        try (Ground ground = Ground.at(helper.getLevel(), side - 7, z);
                RideGameTests.Deck deck = new RideGameTests.Deck(helper, true, false)) {
            put(deck, side - 7, z, RideGameTests.roll(0), Vec3.ZERO, 0);
            Pig pig = deck.pig(deck.at(-1, 0, -2));
            try {
                deck.tick(5, pig);
                Vec3 place = deck.place(pig);
                put(deck, side - 7, z, RideGameTests.roll(0), new Vec3(60, 2, 0), 0);
                for (int t = 0; t < 10; t++) {
                    deck.tick(1, pig);
                    Vec3 at = middle(deck);
                    helper.assertTrue(at.x < side && Math.abs(at.z - z) < 1e-6, "it stays out: " + at);
                    deck.near(deck.place(pig), place, 0.01, "with the mob");
                }
                ShipMotion m = deck.ship.motion();
                deck.near(new Vec3(m.vx(), m.vy(), m.vz()), new Vec3(0, 2, 0), 1e-6, "it only climbs on");
            } finally {
                pig.discard();
            }
        }
        helper.succeed();
    }

    @GameTest
    public void theGroundIsThereBeforeTheShip(GameTestHelper helper) {
        double edge = HOME.faceOriginX(PlanetFace.E3) + N; // the equator's wrap: E0's west strip lies beyond it
        double west = HOME.faceOriginX(PlanetFace.E0);
        double z = HOME.faceOriginZ(PlanetFace.E3) + 500;
        try (RideGameTests.Deck deck = new RideGameTests.Deck(helper, true, false)) {
            helper.getLevel().getChunk(Mth.floor(west + 40) >> 4, Mth.floor(z) >> 4);
            put(deck, edge - 200, z, RideGameTests.roll(0), Vec3.ZERO, 0);
            deck.tick(2);
            helper.assertTrue(!deck.host.hasTerrain(west + 40, Y, z), "far from the seam, no");
            put(deck, edge + 40, z, RideGameTests.roll(0), Vec3.ZERO, 0);
            deck.tick(2);
            helper.assertTrue(middle(deck).x > edge, "it hasn't crossed: " + middle(deck));
            helper.assertTrue(deck.host.hasTerrain(west + 40, Y, z), "in the band, what is around its twin");
        }
        helper.succeed();
    }
}
