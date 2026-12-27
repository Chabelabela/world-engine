package io.github.chabelabela.worldengine.gametest;

import com.mojang.serialization.Codec;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.gametest.RideGameTests.Deck;
import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.nativebridge.Body;
import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.OverGround;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.nativebridge.TerrainColumns;
import io.github.chabelabela.worldengine.physics.PhysicsThread;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetLayout;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.CircularOrbit;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.ShipRules;
import io.github.chabelabela.worldengine.ship.Ships;
import io.github.chabelabela.worldengine.ship.Shipyard;
import io.github.chabelabela.worldengine.ship.SpaceTime;
import io.github.chabelabela.worldengine.ship.fly.PilotKeys;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.HostRiders;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.github.chabelabela.worldengine.ship.sync.ShipSync;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Ships that go into orbit and come back on a real server (M3b), over the planets as the universe has them. */
public class OrbitGameTests {
    private static final PlanetLayout HOME = Planets.HOME.layout();
    /** Somewhere over the middle of a face, far from any seam. */
    static final double X = HOME.faceOriginX(PlanetFace.E1) + 6_000;
    static final double Z = HOME.faceOriginZ(PlanetFace.E1) + 5_000;
    private static final double TICK = 0.05;

    /** A day clock that goes on when the test says so. */
    static final class Day implements SpaceTime.DayClock {
        double seconds = 300;
        boolean runs = true;
        float rate = 1;

        @Override
        public double seconds() {
            return seconds;
        }

        @Override
        public boolean runs() {
            return runs;
        }

        @Override
        public float rate() {
            return rate;
        }

        @Override
        public void setRate(float rate) {
            this.rate = rate;
        }
    }

    private static NativeOrbits orbits() {
        return WorldEngineMod.core().orbits();
    }

    static Deck deck(GameTestHelper helper, Day day, boolean threaded) {
        return deck(helper, day, threaded ? PhysicsThread::start : PhysicsThread::inline);
    }

    private static Deck deck(GameTestHelper helper, Day day, Function<NativeCore, PhysicsThread> physics) {
        return new Deck(helper, viewers -> ShipHost.forOrbitTest(helper.getLevel(),
                Ships.startingAt(RideGameTests.PLOTS.getAndAdd(16)), () -> viewers, day, physics));
    }

    static void tick(Deck deck, Day day, int count, net.minecraft.world.entity.Entity... entities) {
        for (int t = 0; t < count; t++) {
            if (day.runs) {
                day.seconds += day.rate * TICK;
            }
            deck.tick(1, entities);
        }
    }

    /** The middle of the ship's mass in the level. */
    private static Vec3 middle(ShipRecord ship, ShipFrame frame) {
        return frame.toWorld(new Vec3(ship.mass().cx(), ship.mass().cy(), ship.mass().cz()));
    }

    /** Puts the ship's middle at (x, y, z) in the level. */
    static void put(Deck deck, double x, double y, double z, double[] q, Vec3 v, double wy) {
        ShipMotion there = new ShipMotion(x, y, z, q[0], q[1], q[2], q[3], v.x, v.y, v.z, 0, wy, 0);
        deck.host.setMotion(deck.ship.id(), there);
        Vec3 off = new Vec3(x, y, z).subtract(middle(deck.ship, deck.ship.frame()));
        deck.host.setMotion(deck.ship.id(), new ShipMotion(x + off.x, y + off.y, z + off.z, q[0], q[1], q[2], q[3],
                v.x, v.y, v.z, 0, wy, 0));
    }

    private static SpaceState state(ShipMotion m) {
        return new SpaceState(m.x(), m.y(), m.z(), m.vx(), m.vy(), m.vz());
    }

    private static Vec3 place(SpaceState s) {
        return new Vec3(s.x(), s.y(), s.z());
    }

    private static Vec3 velocity(SpaceState s) {
        return new Vec3(s.vx(), s.vy(), s.vz());
    }

    /** Someone who sees the ship from wherever {@code player} is, and has their name. */
    static ShipSyncGameTests.Viewer viewer(Deck deck, ServerPlayer player) {
        ShipSyncGameTests.Viewer viewer = new ShipSyncGameTests.Viewer(deck.level, Vec3.ZERO, player.getUUID()) {
            @Override
            public Vec3 position() {
                return player.position();
            }
        };
        deck.viewers.add(viewer);
        return viewer;
    }

    private static Vec3 lookAboard(Deck deck, float pitch, float yaw) {
        return deck.ship.frame().turnToShip(Vec3.directionFromRotation(pitch, yaw));
    }

    /** A ship in orbit is gone while others are there: at its plot there is nothing left but the void to fall into. */
    @GameTest
    public void whoseShipIsGoneInOrbitGoesHome(GameTestHelper helper) throws Exception {
        Day day = new Day();
        try (AutoCloseable universe = UniverseTime.forTest(helper.getLevel()); Deck deck = deck(helper, day, true)) {
            deck.host.putInOrbit(deck.ship.id(), 0, new ShipMotion(Planets.HOME.radius() + 5_000, 0, 0, 0, 0, 0, 1,
                    0, 0, -250, 0, 0, 0));
            tick(deck, day, 3);
            Vec3 place = new Vec3(-2, 0, 2);
            ServerPlayer aboard = RideGameTests.player(helper, deck.at(place.x, place.y, place.z));
            ServerPlayer beside = RideGameTests.player(helper, deck.at(1, 3, 0));
            ServerPlayer watches = RideGameTests.player(helper, deck.at(0, 5, 0));
            try {
                watches.setGameMode(GameType.SPECTATOR);
                RideGameTests.send(aboard, deck.ship.id(), place, aboard.position());
                aboard.getInventory().add(new ItemStack(Items.DIAMOND));
                tick(deck, day, 3);
                helper.assertTrue(Riding.ship(aboard) == deck.ship.id() && beside.getX() > Shipyard.ORIGIN_X,
                        "one aboard, one beside it");
                deck.host.remove(deck.ship.id());
                tick(deck, day, 1);
                for (ServerPlayer player : List.of(aboard, beside)) {
                    helper.assertTrue(player.getX() < Shipyard.ORIGIN_X && player.isAlive(), "home, alive: "
                            + player.position());
                    helper.assertTrue(Riding.ship(player) == 0 && player.getDeltaMovement().length() < 0.1,
                            "standing there: " + player.getDeltaMovement());
                }
                helper.assertTrue(aboard.getInventory().contains(new ItemStack(Items.DIAMOND)), "with their things");
                helper.assertTrue(watches.getX() > Shipyard.ORIGIN_X, "who only watches can look after themselves");
            } finally {
                List.of(aboard, beside, watches).forEach(FlightGameTests::leave);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void aShipGoesIntoOrbitAndBackWithEveryoneAboard(GameTestHelper helper) {
        Day day = new Day();
        try (ShipSeamGameTests.Ground loaded = ShipSeamGameTests.Ground.at(helper.getLevel(), X, Z);
                Deck deck = deck(helper, day, false)) {
            int id = deck.ship.id();
            put(deck, X, LevelShape.SEA_LEVEL + 1_450, Z, RideGameTests.roll(20), Vec3.ZERO, 0);
            ServerPlayer player = RideGameTests.player(helper, deck.at(-2, 0, 2));
            Pig pig = deck.pig(deck.at(-1, 0, -2));
            ShipSyncGameTests.Viewer below = new ShipSyncGameTests.Viewer(deck.level,
                    new Vec3(X, LevelShape.SEA_LEVEL + 1_450, Z));
            below.viewDistance = 512;
            deck.viewers.add(below);
            ArmorStand floating = null;
            try {
                Vec3 place = new Vec3(-2, 0, 2);
                RideGameTests.send(player, id, place, deck.at(-2, 0, 2));
                ShipSyncGameTests.Viewer viewer = viewer(deck, player);
                tick(deck, day, ShipSync.TRACK_TICKS, pig);
                put(deck, X, LevelShape.SEA_LEVEL + 1_450, Z, RideGameTests.roll(20), new Vec3(40, 120, -30), 0.2);
                tick(deck, day, 3, pig);
                player.setYRot(70);
                player.setXRot(-25);
                helper.assertTrue(Riding.ship(player) == id && Riding.ship(pig) == id, "both are aboard");
                helper.assertTrue(below.copies.containsKey(id), "seen from below");

                // Up: the tick it goes, it is where it would have been.
                int t = 0;
                ShipMotion m = null;
                SpaceClock then = null;
                Vec3 middle = null;
                Vec3 look = null;
                Vec3 standing = null;
                for (; deck.ship.orbit() == null; t++) {
                    helper.assertTrue(t < 60, "it goes into orbit: " + deck.ship.motion());
                    m = deck.ship.motion();
                    then = deck.host.clock().after(-TICK); // the ship's record is of the tick before the last
                    middle = middle(deck.ship, deck.ship.frame());
                    look = lookAboard(deck, player.getXRot(), player.getYRot());
                    standing = deck.place(pig);
                    tick(deck, day, 1, pig);
                }
                helper.assertTrue(middle.y - LevelShape.SEA_LEVEL > ShipHost.ORBIT_FROM - 20, "not before: " + middle);
                SpaceState from = orbits().toSpace(0, new OverGround(PlanetFace.E1.id(),
                        middle.x - HOME.faceOriginX(PlanetFace.E1), middle.y - LevelShape.SEA_LEVEL,
                        middle.z - HOME.faceOriginZ(PlanetFace.E1), m.vx(), m.vy(), m.vz()), then).state();
                SpaceState wanted = orbits().propagate(0, from, TICK);
                SpaceState is = state(deck.ship.inOrbit());
                helper.assertTrue(deck.ship.orbit().body() == 0, "about home");
                deck.near(place(is), place(wanted), 0.01, "on the path it was on");
                deck.near(velocity(is), velocity(wanted), 0.01, "as fast");
                helper.assertTrue(Shipyard.plotAt(player.getBlockX(), player.getBlockZ()) == deck.ship.plot(),
                        "the player is in its plot: " + player.position());
                deck.near(deck.place(player), place, 1e-6, "where they were in the ship");
                deck.near(deck.place(pig), standing, 0.02, "the mob too");
                deck.near(lookAboard(deck, player.getXRot(), player.getYRot()), look, 0.02, "looking the same way");
                helper.assertTrue(Riding.ship(player) == id && Riding.ship(pig) == id, "both still aboard");
                helper.assertTrue(viewer.received(ShipPayloads.Handoff.class).size() == 1
                        && viewer.received(ShipPayloads.Start.class).size() == 1, "the client is told once");
                // What the client says before it has heard is of the ship as it lay before.
                player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Rot(70, -25, true, false));
                deck.near(lookAboard(deck, player.getXRot(), player.getYRot()), look, 0.02, "an old look is turned");
                HostRiders.followed(player);

                tick(deck, day, 40, pig);
                deck.near(deck.ship.frame().origin(), Vec3.atLowerCornerOf(deck.ship.anchor()), 0, "its plot stays");
                deck.near(deck.place(player), place, 1e-6, "the player stays");
                deck.near(deck.place(pig), standing, 0.02, "the mob stays");
                helper.assertTrue(below.copies.containsKey(id), "still seen from below, as near as it is");
                below.viewDistance = 64;
                tick(deck, day, ShipSync.TRACK_TICKS, pig);
                helper.assertTrue(!below.copies.containsKey(id), "out of sight from below");
                SpaceState later = state(deck.ship.inOrbit());
                SpaceState coasted = orbits().propagate(0, is, (40 + ShipSync.TRACK_TICKS) * TICK);
                // The last of the air slows it a little.
                deck.near(place(later), place(coasted), 0.2, "it coasts");

                // Down, with something that floats over it.
                floating = EntityTypes.ARMOR_STAND.create(deck.level, EntitySpawnReason.COMMAND);
                floating.setNoGravity(true);
                floating.setPos(deck.at(6, 11, 6));
                deck.level.addFreshEntity(floating);
                Vec3 beside = deck.place(floating);
                SpaceState up = state(deck.ship.inOrbit());
                Vec3 out = place(up).normalize();
                double radius = orbits().body(0).radius();
                Vec3 at = out.scale(radius + 1_210);
                Vec3 v = velocity(up).subtract(out.scale(velocity(up).dot(out) + 60));
                ShipMotion o = deck.ship.inOrbit();
                deck.host.putInOrbit(id, 0, new ShipMotion(at.x, at.y, at.z, o.qx(), o.qy(), o.qz(), o.qw(), v.x, v.y,
                        v.z, 0.1, 0.1, 0));
                tick(deck, day, 1, pig, floating);
                SpaceState before = null;
                for (t = 0; deck.ship.orbit() != null; t++) {
                    helper.assertTrue(t < 60, "it comes down: " + deck.ship.inOrbit());
                    before = state(deck.ship.inOrbit());
                    then = deck.host.clock().after(-TICK);
                    look = lookAboard(deck, player.getXRot(), player.getYRot());
                    standing = deck.place(pig);
                    tick(deck, day, 1, pig, floating);
                }
                helper.assertTrue(place(before).length() - radius > ShipHost.GROUND_FROM - 10, "not before");
                OverGround there = orbits().toSurface(0, orbits().propagate(0, before, TICK), then.after(TICK));
                PlanetFace face = PlanetFace.fromId(there.face());
                Vec3 ground = new Vec3(HOME.faceOriginX(face) + there.x(), LevelShape.SEA_LEVEL + there.altitude(),
                        HOME.faceOriginZ(face) + there.z());
                m = deck.ship.motion();
                deck.near(middle(deck.ship, deck.ship.frame()), ground, 0.01, "over the ground below it");
                deck.near(new Vec3(m.vx(), m.vy(), m.vz()), new Vec3(there.vx(), there.vy(), there.vz()), 0.02,
                        "as fast");
                deck.near(deck.place(player), place, 1e-6, "the player came along");
                deck.near(deck.place(pig), standing, 0.02, "and the mob");
                deck.near(deck.place(floating), beside, 0.6, "and what floated above it");
                deck.near(lookAboard(deck, player.getXRot(), player.getYRot()), look, 0.02, "looking the same way");
                helper.assertTrue(viewer.received(ShipPayloads.Handoff.class).size() == 2, "told each time");
                tick(deck, day, 10, pig);
                deck.near(deck.place(player), place, 1e-6, "the player rides on");
                helper.assertTrue(Riding.ship(pig) == id && Riding.ship(player) == id, "both aboard");
            } finally {
                pig.discard();
                if (floating != null) {
                    floating.discard();
                }
                FlightGameTests.leave(player);
            }
        }
        helper.succeed();
    }

    /** Whoever stands in a ship that comes down upside down turns over where they are, not into its deck or through it. */
    @GameTest
    public void whoeverIsInAShipThatComesDownTurnedOverStaysOnTheirSideOfTheDeck(GameTestHelper helper) {
        Day day = new Day();
        try (ShipSeamGameTests.Ground loaded = ShipSeamGameTests.Ground.at(helper.getLevel(), X, Z);
                Deck deck = deck(helper, day, false)) {
            int id = deck.ship.id();
            put(deck, X, LevelShape.SEA_LEVEL + 1_490, Z, RideGameTests.roll(0), Vec3.ZERO, 0);
            ServerPlayer player = RideGameTests.player(helper, deck.at(-2, 0, 2));
            Pig pig = deck.pig(deck.at(-1, 0, -2));
            try {
                Vec3 place = new Vec3(-2, 0, 2);
                RideGameTests.send(player, id, place, deck.at(-2, 0, 2));
                viewer(deck, player);
                tick(deck, day, 3, pig);
                put(deck, X, LevelShape.SEA_LEVEL + 1_490, Z, RideGameTests.roll(0), new Vec3(0, 60, 0), 0);
                for (int t = 0; deck.ship.orbit() == null; t++) {
                    helper.assertTrue(t < 60, "it goes into orbit: " + deck.ship.motion());
                    tick(deck, day, 1, pig);
                }
                Vec3 standing = deck.place(pig);
                Vec3 out = place(state(deck.ship.inOrbit())).normalize();
                Vec3 at = out.scale(orbits().body(0).radius() + 1_210);
                Vec3 v = out.scale(-60);
                Quaterniond over = new Quaterniond().rotationTo(new Vector3d(0, 1, 0),
                        new Vector3d(-out.x, -out.y, -out.z));
                deck.host.putInOrbit(id, 0, new ShipMotion(at.x, at.y, at.z, over.x, over.y, over.z, over.w, v.x, v.y,
                        v.z, 0, 0, 0));
                for (int t = 0; deck.ship.orbit() != null; t++) {
                    helper.assertTrue(t < 60, "it comes down: " + deck.ship.inOrbit());
                    tick(deck, day, 1, pig);
                }
                deck.near(deck.ship.frame().axis(Direction.UP), new Vec3(0, -1, 0), 0.05, "it is upside down");
                deck.near(deck.place(player), place.add(0, player.getBbHeight(), 0), 1e-6,
                        "the player's feet are where their head was");
                deck.near(deck.place(pig), standing.add(0, pig.getBbHeight(), 0), 0.1, "the pig's too");
                for (Entity entity : new Entity[] {player, pig}) {
                    Vec3 eyes = entity.getEyePosition(1);
                    deck.near(entity.getEyePosition(), eyes, 1e-6, "the eyes are in one place, however one asks");
                    deck.near(new Vec3(eyes.x, entity.getEyeY(), eyes.z), eyes, 1e-6, "and at one height");
                }
                tick(deck, day, 5, pig);
                helper.assertTrue(deck.place(player).y > 1 && deck.place(pig).y > 0.8,
                        "both on their side of the deck: " + deck.place(player) + " and " + deck.place(pig));
            } finally {
                pig.discard();
                FlightGameTests.leave(player);
            }
        }
        helper.succeed();
    }

    /** With physics some ticks behind on its own thread, the ship goes up once, and nothing takes it back. */
    @GameTest
    public void aShipGoesUpOnceHoweverLatePhysicsIs(GameTestHelper helper) throws InterruptedException {
        Day day = new Day();
        try (Deck deck = deck(helper, day, true)) {
            for (int wait = 0; deck.ship.mass() == null && wait < 1_000; wait++) {
                Thread.sleep(1);
            }
            put(deck, X, LevelShape.SEA_LEVEL + 1_480, Z, RideGameTests.roll(0), new Vec3(0, 60, 0), 0);
            int changes = 0;
            boolean up = false;
            for (int t = 0; t < 80; t++) {
                if (t % 7 == 0) {
                    Thread.sleep(3); // it catches up now and then
                }
                tick(deck, day, 1);
                if (deck.ship.orbit() != null != up) {
                    up = !up;
                    changes++;
                }
            }
            helper.assertTrue(up && changes == 1, "it went up, once: " + changes);
        }
        helper.succeed();
    }

    /** Nor does it matter if physics gets on while the server is in the middle of a tick. */
    @GameTest
    public void aShipGoesUpAndDownOnceWhileATickGoesOn(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = deck(helper, day, PhysicsThread::untimely)) {
            tick(deck, day, 2);
            put(deck, X, LevelShape.SEA_LEVEL + 1_480, Z, RideGameTests.roll(0), new Vec3(0, 40, 0), 0);
            int changes = 0;
            boolean up = false;
            for (int t = 0; t < 400; t++) {
                tick(deck, day, 1);
                helper.assertTrue(deck.host.failure() == null, "physics runs: " + deck.host.failure() + ", tick " + t);
                if (deck.ship.orbit() != null != up) {
                    up = !up;
                    changes++;
                }
            }
            helper.assertTrue(!up && changes == 2, "up and down again: " + changes);
        }
        helper.succeed();
    }

    @GameTest
    public void anOrbitIsKeptUnderWarpAndSaved(GameTestHelper helper) {
        Day day = new Day();
        double altitude = 3_000;
        Ships saved;
        SpaceState from;
        double began;
        ShipRecord ship;
        try (Deck deck = deck(helper, day, false)) {
            ship = deck.ship;
            put(deck, X, 200, Z, RideGameTests.roll(0), Vec3.ZERO, 0);
            helper.assertTrue(deck.host.putInOrbit(ship.id(), 0, CircularOrbit.of(deck.host, ship, 0, altitude)),
                    "in orbit");
            tick(deck, day, 5);
            deck.host.time().order(100);
            double radius = orbits().body(0).radius();
            from = state(deck.host.latest(ship.id()).motion());
            began = deck.host.clock().ships();
            double dayBegan = day.seconds;
            for (int t = 0; t < 120; t++) { // over two turns
                tick(deck, day, 1);
                double high = place(state(ship.inOrbit())).length() - radius;
                helper.assertTrue(Math.abs(high - altitude) < 0.5, "it stays up: " + high + ", tick " + t);
            }
            helper.assertTrue(deck.host.time().warp() == 100 && day.rate == 100, "time is warped");
            helper.assertTrue(day.seconds - dayBegan > 550, "the day goes along: " + (day.seconds - dayBegan));
            SpaceState wanted = orbits().propagate(0, from, deck.host.clock().ships() - began);
            deck.near(place(state(deck.host.latest(ship.id()).motion())), place(wanted), 0.01, "on its path");

            // As if the game were killed now, and started again.
            Codec<Ships> codec = Ships.TYPE.codec();
            Tag tag = codec.encodeStart(NbtOps.INSTANCE, deck.host.ships()).getOrThrow();
            saved = codec.parse(NbtOps.INSTANCE, tag).getOrThrow();
            deck.stop();
            helper.assertTrue(day.rate == 1, "without the ships, the day goes on as before");
            day.rate = 100;
        }
        ShipHost again = ShipHost.forOrbitTest(helper.getLevel(), saved, java.util.List::of, day, PhysicsThread::inline);
        try {
            helper.assertTrue(day.rate == 1, "the warp is over: " + day.rate);
            ShipRecord loaded = again.ships().get(ship.id());
            helper.assertTrue(loaded != null && loaded.orbit() != null && loaded.orbit().body() == 0, "in orbit");
            for (int t = 0; t < 20; t++) {
                day.seconds += TICK;
                again.tick();
            }
            SpaceState is = state(again.latest(ship.id()).motion());
            // It was saved as it was a tick, so 5 s, before the clock that was saved.
            double flown = again.clock().ships() - began;
            SpaceState wanted = orbits().propagate(0, from, flown);
            deckless(helper, place(is), place(orbits().propagate(0, wanted, -100 * TICK)), 0.05,
                    "on the same orbit");
            helper.assertTrue(Math.abs(place(is).length() - orbits().body(0).radius() - altitude) < 0.5, "as high");
            helper.assertTrue(again.latest(ship.id()).orbit().body() == 0, "and the physics world has it there");
        } finally {
            again.remove(ship.id());
            again.close();
        }
        helper.succeed();
    }

    private static void deckless(GameTestHelper helper, Vec3 is, Vec3 wanted, double tolerance, String what) {
        helper.assertTrue(is.distanceTo(wanted) <= tolerance, what + ": " + is + ", wanted " + wanted);
    }

    /** Warp ends in time before a ship comes down, and comes down it does. */
    @GameTest
    public void warpEndsBeforeAShipComesDown(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = deck(helper, day, false)) {
            put(deck, X, 200, Z, RideGameTests.roll(0), Vec3.ZERO, 0);
            ShipMotion c = CircularOrbit.of(deck.host, deck.ship, 0, 4_000);
            // Too slow to stay up.
            deck.host.putInOrbit(deck.ship.id(), 0, new ShipMotion(c.x(), c.y(), c.z(), c.qx(), c.qy(), c.qz(), c.qw(),
                    c.vx() * 0.85, c.vy() * 0.85, c.vz() * 0.85, 0, 0, 0));
            tick(deck, day, 3);
            double radius = orbits().body(0).radius();
            double left = deck.ship.orbit().untilLow();
            helper.assertTrue(left > 40 && left < 400, "it comes down soon: " + left);
            deck.host.time().order(100);
            int warped = 0;
            int ticks = 0;
            double most = 0;
            for (; deck.ship.orbit() != null; ticks++) {
                helper.assertTrue(ticks < 2_000, "it comes down");
                tick(deck, day, 1);
                most = Math.max(most, deck.host.time().warp());
                if (deck.host.time().warp() > 1) {
                    warped++;
                    double high = place(state(deck.ship.inOrbit())).length() - radius;
                    helper.assertTrue(high > ShipHost.ORBIT_FROM && deck.ship.orbit().untilLow() > 10,
                            "warped only while high: " + high);
                }
            }
            helper.assertTrue(most > 10 && warped < 60, "it was warped: " + most + " for " + warped);
            helper.assertTrue(ticks - warped > 300, "and then it had time: " + (ticks - warped));
            helper.assertTrue(deck.host.time().warp() == 1 && day.rate == 1, "no warp near the ground");
        }
        helper.succeed();
    }

    /** All who fly in orbit have to agree on warp; engines end it. */
    @GameTest
    public void theLowestWishOfThePilotsCounts(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = deck(helper, day, false)) {
            put(deck, X, 200, Z, RideGameTests.roll(0), Vec3.ZERO, 0);
            FlightGameTests.rocket(deck);
            deck.ship.parts();
            deck.host.putInOrbit(deck.ship.id(), 0, CircularOrbit.of(deck.host, deck.ship, 0, 3_000));
            tick(deck, day, 3);
            SpaceTime time = deck.host.time();
            ServerPlayer player = FlightGameTests.aboard(deck, 1.5, 0, -1.5);
            try {
                SeatEntity seat = FlightGameTests.sit(deck, player);
                time.wish(player.getUUID(), 50);
                time.wish(UUID.randomUUID(), 5); // of someone who flies nothing
                time.order(70);
                tick(deck, day, 2);
                helper.assertTrue(time.warp() == 50 && day.rate == 50, "as the pilot wishes: " + time.warp());
                time.wish(player.getUUID(), 1_000);
                tick(deck, day, 1);
                helper.assertTrue(time.warp() == SpaceTime.MAX_WARP, "no more than there is: " + time.warp());
                day.rate = 3; // somebody set it
                tick(deck, day, 1);
                helper.assertTrue(day.rate == 300, "the day's own pace counts: " + day.rate);
                time.wish(player.getUUID(), 1);
                tick(deck, day, 1);
                helper.assertTrue(time.warp() == 1 && day.rate == 3, "back to it: " + day.rate);
                day.rate = 1;
                time.wish(player.getUUID(), 20);
                tick(deck, day, 2);
                helper.assertTrue(time.warp() == 20 && day.rate == 20, "again: " + time.warp());
                seat.press(new PilotKeys(PilotKeys.MORE_THROTTLE));
                tick(deck, day, 2);
                helper.assertTrue(deck.ship.throttle() > 0 && time.warp() == 1 && time.wish(player.getUUID()) == 1,
                        "engines end it: " + time.warp());
                double before = velocity(state(deck.ship.inOrbit())).length();
                int changes = deck.ship.orbit().changes();
                tick(deck, day, 20);
                helper.assertTrue(deck.ship.orbit().changes() != changes
                        && velocity(state(deck.ship.inOrbit())).length() != before, "and they push");
            } finally {
                FlightGameTests.leave(player);
            }
        }
        helper.succeed();
    }

    /** A client may ask for any warp, but it counts only from the seat of a ship in orbit. */
    @GameTest
    public void onlyWhoFliesAShipInOrbitWarpsTime(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = deck(helper, day, false)) {
            put(deck, X, 200, Z, RideGameTests.roll(0), Vec3.ZERO, 0);
            FlightGameTests.rocket(deck);
            deck.ship.parts();
            deck.host.putInOrbit(deck.ship.id(), 0, CircularOrbit.of(deck.host, deck.ship, 0, 3_000));
            tick(deck, day, 3);
            SpaceTime time = deck.host.time();
            ServerPlayer player = FlightGameTests.aboard(deck, 1.5, 0, -1.5);
            try {
                deck.host.wish(player, 50);
                tick(deck, day, 2);
                helper.assertTrue(time.warp() == 1, "not from the deck: " + time.warp());
                SeatEntity seat = FlightGameTests.sit(deck, player);
                deck.host.wish(player, 50);
                tick(deck, day, 2);
                helper.assertTrue(time.warp() == 50, "but from the seat: " + time.warp());
                for (double odd : new double[] {Double.NaN, -3, 0, Double.NEGATIVE_INFINITY}) {
                    deck.host.wish(player, 10);
                    deck.host.wish(player, odd);
                    tick(deck, day, 1);
                    helper.assertTrue(time.warp() == 1, odd + " is no warp: " + time.warp());
                }
                deck.host.wish(player, Double.POSITIVE_INFINITY);
                tick(deck, day, 1);
                helper.assertTrue(time.warp() == SpaceTime.MAX_WARP, "no more than there is: " + time.warp());
                seat.press(new PilotKeys(PilotKeys.MORE_THROTTLE));
                tick(deck, day, 2);
                deck.host.wish(player, 50);
                helper.assertTrue(time.warp() == 1 && time.wish(player.getUUID()) == 1, "nor with engines burning: "
                        + time.warp() + ", " + time.wish(player.getUUID()) + ", " + deck.ship.throttle());
            } finally {
                FlightGameTests.leave(player);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void aShipGetsToTheMoon(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = deck(helper, day, false)) {
            Body moon = orbits().body(1);
            SpaceState there = orbits().bodyState(1, day.seconds);
            Vec3 home = place(there).normalize().scale(-1);
            // Just outside the moon's reach, on the way in.
            Vec3 at = place(there).add(home.scale(moon.influence() + 100));
            Vec3 v = velocity(there).add(home.scale(-80));
            put(deck, X, 200, Z, RideGameTests.roll(0), Vec3.ZERO, 0);
            deck.host.putInOrbit(deck.ship.id(), 0, new ShipMotion(at.x, at.y, at.z, 0, 0, 0, 1, v.x, v.y, v.z, 0, 0,
                    0));
            tick(deck, day, 2);
            deck.host.time().order(5);
            tick(deck, day, 2);
            helper.assertTrue(deck.host.time().warp() == 5, "warped: " + deck.host.time().warp());
            for (int t = 0; deck.ship.orbit().body() == 0; t++) {
                helper.assertTrue(t < 60, "it gets there");
                tick(deck, day, 1);
            }
            tick(deck, day, 1);
            helper.assertTrue(deck.host.time().warp() == 1, "warp ends there");
            SpaceState is = state(deck.ship.inOrbit());
            helper.assertTrue(Math.abs(place(is).length() - moon.influence()) < 60, "at its edge: " + is);
            deck.near(velocity(is), home.scale(-80), 2, "as fast, seen from there");
            helper.assertTrue(Math.abs(deck.ship.gravity() / Planets.MOON.gravityAt(ShipHost.altitude(deck.ship)) - 1)
                    < 0.1, "the moon pulls: " + deck.ship.gravity());
        }
        helper.succeed();
    }

    /** None of the ground there is loaded: the ship is stopped by what the generator says there will be. */
    @GameTest
    public void aFastShipIsStoppedByGroundThatIsNotLoaded(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = deck(helper, day, false)) {
            double x = HOME.faceOriginX(PlanetFace.E2) + 3_000;
            double z = HOME.faceOriginZ(PlanetFace.E2) + 9_000;
            helper.assertTrue(!helper.getLevel().hasChunk(Mth.floor(x) >> 4, Mth.floor(z) >> 4), "nothing is there");
            int blocks = deck.ship.blockCount();
            GameRules rules = helper.getLevel().getGameRules();
            rules.set(ShipRules.DAMAGE, false, null); // so fast, it would burn up
            double lowest = Double.MAX_VALUE;
            try {
                put(deck, x, 900, z, RideGameTests.roll(0), new Vec3(300, -500, 0), 0);
                for (int t = 0; t < 60; t++) {
                    tick(deck, day, 1);
                    Vec3 at = middle(deck.ship, deck.ship.frame());
                    TerrainColumns column = PlanetTerrain.column(Planets.at(Mth.floor(at.x), Mth.floor(at.z)),
                            helper.getLevel().getSeed());
                    lowest = Math.min(lowest, at.y - LevelShape.surfaceY(column.height(0, 0)));
                }
            } finally {
                rules.set(ShipRules.DAMAGE, true, null);
            }
            helper.assertTrue(deck.ship.blockCount() == blocks, "nothing burns if it needn't");
            helper.assertTrue(lowest > -8 && lowest < 24, "it got down to the ground, not through it: " + lowest);
        }
        helper.succeed();
    }

    /** At over 1,280 m/s a ship may be past the whole band beyond a seam before it is taken across. */
    @GameTest
    public void aShipTooFastForTheBandCrossesTheSeam(GameTestHelper helper) {
        double edge = HOME.faceOriginX(PlanetFace.NORTH);
        double z = HOME.faceOriginZ(PlanetFace.NORTH) + 1_500;
        try (Deck deck = new Deck(helper, true, false)) {
            put(deck, edge - 50, 250, z, RideGameTests.roll(0), new Vec3(-1_900, 0, 0), 0);
            deck.tick(1);
            deck.tick(3);
            Vec3 at = middle(deck.ship, deck.ship.frame());
            helper.assertTrue(Planets.at(Mth.floor(at.x), Mth.floor(at.z)).cell().face() == PlanetFace.E0,
                    "it is over E0: " + at);
            ShipMotion m = deck.ship.motion();
            helper.assertTrue(Math.hypot(m.vx(), m.vz()) > 1_800, "as fast as before: " + m);
        }
        helper.succeed();
    }

    @GameTest
    public void aShipInOrbitCanBePutOnTheGround(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = deck(helper, day, false)) {
            put(deck, X, 200, Z, RideGameTests.roll(0), Vec3.ZERO, 0);
            Pig pig = deck.pig(deck.at(-1, 0, -2));
            try {
                tick(deck, day, 20, pig);
                Vec3 place = deck.place(pig);
                deck.host.putInOrbit(deck.ship.id(), 1, CircularOrbit.of(deck.host, deck.ship, 1, 2_000));
                helper.assertTrue(!deck.host.setVelocity(deck.ship.id(), 0, 0, 0), "it has no velocity in the level");
                tick(deck, day, 10, pig);
                deck.near(deck.place(pig), place, 0.02, "aboard, about the moon");
                put(deck, X, 210, Z, RideGameTests.roll(0), new Vec3(1, 2, 3), 0);
                tick(deck, day, 10, pig);
                helper.assertTrue(deck.ship.orbit() == null, "back");
                Vec3 at = middle(deck.ship, deck.ship.frame());
                deck.near(at, new Vec3(X + 0.45, 210 + 0.9 - 9.81 * 0.45 * 0.45 / 2, Z + 1.35), 0.6, "it falls there");
                deck.near(deck.place(pig), place, 0.1, "with the mob");
                helper.assertTrue(deck.ship.frame().up(Direction.UP) == Direction.UP, "upright");
            } finally {
                pig.discard();
            }
        }
        helper.succeed();
    }
}
