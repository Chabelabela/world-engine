package io.github.chabelabela.worldengine.gametest;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.content.ThrusterBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.gametest.OrbitGameTests.Day;
import io.github.chabelabela.worldengine.gametest.RideGameTests.Deck;
import io.github.chabelabela.worldengine.level.Globe;
import io.github.chabelabela.worldengine.level.Outside;
import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.FaceCell;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.CircularOrbit;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.ShipRules;
import io.github.chabelabela.worldengine.ship.sync.SpacePayloads;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.Vec3;

/** What the server tells of space, and the light there (M3c). */
public class SpaceGameTests {
    private static final double TICK = 0.05;

    private static NativeOrbits orbits() {
        return WorldEngineMod.core().orbits();
    }

    private static int bytes(GameTestHelper helper, SpacePayloads.Orbit orbit) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        SpacePayloads.Orbit.CODEC.encode(buf, orbit);
        return buf.readableBytes();
    }

    /** Ticks {@code count} times and checks that a client knows where the ship is each time; returns the bytes sent. */
    private static int follow(GameTestHelper helper, Deck deck, Day day, ShipSyncGameTests.Viewer viewer, int count,
            double place, double turn, String what) {
        int before = viewer.received(SpacePayloads.Orbit.class).size();
        ShipRecord ship = deck.ship;
        for (int t = 0; t < count; t++) {
            OrbitGameTests.tick(deck, day, 1);
            SpacePayloads.Orbit told = viewer.received(SpacePayloads.Orbit.class).getLast();
            // The ship's record is of the tick before the physics world's clock.
            double seconds = deck.host.clock().ships() - deck.host.time().warp() * TICK - told.clock().ships();
            ShipMotion guess = told.after(orbits(), seconds);
            ShipMotion is = ship.inOrbit();
            double off = new Vec3(guess.x() - is.x(), guess.y() - is.y(), guess.z() - is.z()).length();
            helper.assertTrue(off < place, what + ", tick " + t + ": " + off + " m off");
            double cos = Math.abs(guess.qx() * is.qx() + guess.qy() * is.qy() + guess.qz() * is.qz()
                    + guess.qw() * is.qw());
            double turned = 2 * Math.acos(Math.min(1, cos));
            helper.assertTrue(turned < turn, what + ", tick " + t + ": " + turned + " rad off, turning at "
                    + new Vec3(is.wx(), is.wy(), is.wz()).length() + " rad/s");
        }
        return viewer.received(SpacePayloads.Orbit.class).stream().skip(before).mapToInt(o -> bytes(helper, o)).sum();
    }

    /** Those aboard are told where a ship in orbit is as seldom as will do. */
    @GameTest
    public void clientsWorkOutWhereAShipInOrbitIs(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = WeightGameTests.inOrbit(helper, day)) {
            WeightGameTests.put(deck, 0, -2, 1, WorldEngineBlocks.endlessTank().defaultBlockState());
            WeightGameTests.put(deck, 0, -2, 0, WorldEngineBlocks.thruster().defaultBlockState()
                    .setValue(ThrusterBlock.FACING, Direction.NORTH));
            ShipSyncGameTests.Viewer viewer = new ShipSyncGameTests.Viewer(deck.level, deck.at(0, 1, 0));
            deck.viewers.add(viewer);
            OrbitGameTests.tick(deck, day, 25);
            helper.assertTrue(!viewer.received(SpacePayloads.Orbit.class).isEmpty(), "told as soon as they see it");

            ShipMotion c = CircularOrbit.of(deck.host, deck.ship, 0, 3_000);
            deck.host.putInOrbit(deck.ship.id(), 0, new ShipMotion(c.x(), c.y(), c.z(), c.qx(), c.qy(), c.qz(), c.qw(),
                    c.vx(), c.vy(), c.vz(), 0, 0.3, 0));
            OrbitGameTests.tick(deck, day, 4);
            int turning = follow(helper, deck, day, viewer, 100, 0.6, 0.004, "turning");
            // It isn't the same all around, so it wobbles a little as it turns, which nobody works out ahead.
            helper.assertTrue(turning <= 5 * 400, "sent while it coasts: " + turning + " bytes in 5 s");

            WeightGameTests.put(deck, 1, -2, 0, Blocks.REDSTONE_BLOCK.defaultBlockState());
            OrbitGameTests.tick(deck, day, 4);
            // The engine isn't in line with its mass: it ends up turning at 20 rad/s.
            GameRules rules = helper.getLevel().getGameRules();
            rules.set(ShipRules.DAMAGE, false, null); // that would tear planks off
            int pushed;
            try {
                pushed = follow(helper, deck, day, viewer, 100, 1.5, 0.12, "pushed");
            } finally {
                rules.set(ShipRules.DAMAGE, true, null);
            }
            helper.assertTrue(pushed <= 5 * 2_048, "sent while it is pushed: " + pushed + " bytes in 5 s");
            helper.assertTrue(viewer.received(SpacePayloads.Orbit.class).getLast().pull().aft().z < -0.01,
                    "told of what they feel");
            WeightGameTests.put(deck, 1, -2, 0, Blocks.AIR.defaultBlockState());
            OrbitGameTests.tick(deck, day, 4);

            deck.host.putInOrbit(deck.ship.id(), 0, c); // it may well have been pushed out of its orbit
            OrbitGameTests.tick(deck, day, 4);
            deck.host.time().order(50);
            OrbitGameTests.tick(deck, day, 80);
            helper.assertTrue(deck.host.time().warp() == 50, "time is warped: " + deck.host.time().warp());
            int warped = follow(helper, deck, day, viewer, 100, 1, 0.004, "warped");
            helper.assertTrue(warped <= 5 * 160, "sent while time is warped: " + warped + " bytes in 5 s");
            WorldEngineMod.LOGGER.info("Orbits sent in 5 s: {} bytes coasting, {} pushed, {} warped", turning, pushed,
                    warped);
        }
        helper.succeed();
    }

    /** Aboard it is as light as the sun has it out there, and the sky turns into space with height. */
    @GameTest
    public void theLightIsThatOfSpace(GameTestHelper helper) {
        Day day = new Day();
        try (Deck deck = WeightGameTests.inOrbit(helper, day)) {
            double radius = orbits().body(0).radius();
            for (boolean lit : new boolean[] {true, false}) {
                deck.host.putInOrbit(deck.ship.id(), 0, CircularOrbit.of(orbits().body(0),
                        new Vec3(lit ? 1 : -1, 0, 0), 3_000, new double[] {0, 0, 0, 1}));
                OrbitGameTests.tick(deck, day, 3);
                Outside there = Outside.at(deck.level, deck.at(0, 1, 0));
                helper.assertTrue(there.share() == 1 && there.daylight() == (lit ? 1 : 0), (lit ? "in the sun: "
                        : "in the shadow: ") + there + " at " + deck.ship.inOrbit() + ", radius " + radius);
            }
        }
        double x = Planets.HOME.layout().faceOriginX(PlanetFace.E1) + 6_000;
        double z = Planets.HOME.layout().faceOriginZ(PlanetFace.E1) + 5_000;
        double last = 0;
        for (int altitude = 0; altitude <= 1_500; altitude += 50) {
            double share = Outside.at(helper.getLevel(), new Vec3(x, LevelShape.SEA_LEVEL + altitude, z)).share();
            helper.assertTrue(share >= last && share - last < 0.2, "little by little: " + share + " at " + altitude);
            helper.assertTrue(altitude > 700 || share == 0, "the ground's sky at " + altitude);
            helper.assertTrue(altitude < 1_150 || share == 1, "space at " + altitude);
            last = share;
        }
        helper.succeed();
    }

    /** The planets are drawn after their real ground, soon enough. */
    @GameTest
    public void globesShowTheRealGround(GameTestHelper helper) {
        long seed = helper.getLevel().getSeed();
        for (PlanetSpec planet : Planets.ALL) {
            long start = System.nanoTime();
            Globe globe = Globe.of(planet, seed);
            long ms = (System.nanoTime() - start) / 1_000_000;
            WorldEngineMod.LOGGER.info("The globe of {}, {} across, took {} ms", planet.name(), globe.across(), ms);
            helper.assertTrue(ms < 20_000, planet.name() + " took " + ms + " ms");
            boolean home = planet == Planets.HOME;
            helper.assertTrue(globe.across() == (home ? 256 : 128), planet.name() + ": " + globe.across());
            int step = planet.cells() / globe.across();
            int wet = 0;
            for (PlanetFace face : PlanetFace.values()) {
                for (int x = 0; x < globe.across(); x += 15) {
                    for (int z = 0; z < globe.across(); z += 15) {
                        int height = PlanetTerrain.column(new PlanetHit(planet, new FaceCell(face,
                                x * step + step / 2, z * step + step / 2)), seed).height(0, 0);
                        boolean water = (globe.colors()[globe.index(face.id(), x, z)] & 0xff) >> 2 == MapColor.WATER.id;
                        helper.assertTrue(water == (home && height < 0), planet.name() + " " + face + " " + x + ", " + z
                                + ": water " + water + " at " + height + " m");
                        wet += water ? 1 : 0;
                    }
                }
            }
            helper.assertTrue(home == wet > 100, planet.name() + " has seas: " + wet);
            RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(),
                    helper.getLevel().registryAccess());
            SpacePayloads.Planet.CODEC.encode(buf, new SpacePayloads.Planet(1, globe));
            helper.assertTrue(buf.readableBytes() < 1 << 20, "fits a packet: " + buf.readableBytes());
            SpacePayloads.Planet back = SpacePayloads.Planet.CODEC.decode(buf);
            helper.assertTrue(back.body() == 1 && back.globe().across() == globe.across()
                    && java.util.Arrays.equals(back.globe().colors(), globe.colors()), "the same after the wire");
        }
        helper.succeed();
    }
}
