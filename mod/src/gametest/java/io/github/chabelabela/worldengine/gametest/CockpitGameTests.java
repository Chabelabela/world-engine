package io.github.chabelabela.worldengine.gametest;

import com.mojang.serialization.JsonOps;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.gametest.RideGameTests.Deck;
import io.github.chabelabela.worldengine.nativebridge.Heading;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.Hold;
import io.github.chabelabela.worldengine.ship.fly.PilotKeys;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.fly.ShipStages;
import io.github.chabelabela.worldengine.ship.fly.StagePlan;
import io.github.chabelabela.worldengine.ship.nav.Ways;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.Long2DoubleMap;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** What a pilot is given to fly by on a real server (M5f): ships that hold a direction, and what stages are good for. */
public class CockpitGameTests {
    /** What a fuel tank and an oxidizer tank hold together, in kg, and how fast a thruster's gas is, in m/s. */
    private static final double FULL = ShipParts.FUEL + ShipParts.OXIDIZER;
    private static final double GAS = ShipParts.Engine.THRUSTER.gas;

    private static Vector3d nose(ShipRecord ship) {
        ShipMotion m = ship.orbit() == null ? ship.motion() : ship.inOrbit();
        return new Quaterniond(m.qx(), m.qy(), m.qz(), m.qw()).transform(new Vector3d(ship.nose().x, ship.nose().y,
                ship.nose().z));
    }

    /** The directions there are where {@code ship} is, in orbit or in the level. */
    private static Ways ways(ShipRecord ship) {
        ShipMotion m = ship.orbit() == null ? ship.motion() : ship.inOrbit();
        return Ways.of(ship.orbit() == null ? new Vector3d(0, 1, 0) : new Vector3d(m.x(), m.y(), m.z()),
                new Vector3d(m.vx(), m.vy(), m.vz()));
    }

    private static void wheels(Deck deck) {
        for (int x = -1; x <= 1; x++) {
            FlightGameTests.set(deck, x, 0, 2, WorldEngineBlocks.reactionWheel().defaultBlockState());
        }
    }

    /** In orbit so many metres up, going round, and tumbling. */
    private static void orbit(Deck deck, OrbitGameTests.Day day, double altitude) {
        OrbitGameTests.put(deck, OrbitGameTests.X, LevelShape.SEA_LEVEL + 1_800, OrbitGameTests.Z, RideGameTests.roll(0),
                Vec3.ZERO, 0);
        OrbitGameTests.tick(deck, day, 3);
        deck.helper.assertTrue(deck.ship.orbit() != null, "it is in orbit");
        double r = Planets.HOME.radius() + altitude;
        double speed = Math.sqrt(WorldEngineMod.core().orbits().body(0).mu() / r);
        deck.host.putInOrbit(deck.ship.id(), 0, new ShipMotion(r * 0.8, r * 0.36, r * 0.48, 0.5, 0.5, -0.5, 0.5,
                speed * 0.6, 0, -speed, 0.2, 0.1, -0.1));
        OrbitGameTests.tick(deck, day, 2);
    }

    private static void near(GameTestHelper helper, ShipRecord ship, Vector3d wanted, double degrees, String what) {
        double off = Math.toDegrees(nose(ship).angle(wanted));
        helper.assertTrue(off < degrees, what + ": " + off + " degrees off");
    }

    @GameTest(maxTicks = 200)
    public void shipsHoldADirection(GameTestHelper helper) {
        OrbitGameTests.Day day = new OrbitGameTests.Day();
        try (Deck deck = OrbitGameTests.deck(helper, day, false)) {
            StageGameTests.rocket(deck, 4);
            wheels(deck);
            deck.tick(2);
            orbit(deck, day, 5_000);
            ServerPlayer player = FlightGameTests.aboard(deck, 1.5, 0, -1.5);
            SeatEntity seat = FlightGameTests.sit(deck, player);
            try {
                helper.assertTrue(deck.ship.nose() == null || deck.ship.nose().y > 0.99, "the engine pushes it up");
                for (Heading heading : List.of(Heading.PROGRADE, Heading.RETROGRADE, Heading.NORMAL, Heading.ANTINORMAL,
                        Heading.OUTWARDS, Heading.INWARDS, Heading.UP)) {
                    seat.hold(new Hold(heading, new Vec3(0, 1, 0)));
                    OrbitGameTests.tick(deck, day, 160);
                    helper.assertTrue(deck.ship.hold().heading() == heading && deck.ship.assist(), "it is to hold it");
                    near(helper, deck.ship, ways(deck.ship).way(heading), 1.5, heading.toString());
                }
                Vec3 way = new Vec3(0.6, -0.48, 0.64);
                seat.hold(Hold.of(Heading.FIXED, way.scale(1.2)));
                OrbitGameTests.tick(deck, day, 160);
                near(helper, deck.ship, new Vector3d(way.x, way.y, way.z), 1.5, "a direction of one's own");

                // The pilot's hands go before, and then it goes back.
                seat.press(new PilotKeys(PilotKeys.LEAN_FORWARD));
                OrbitGameTests.tick(deck, day, 20);
                helper.assertTrue(nose(deck.ship).angle(new Vector3d(way.x, way.y, way.z)) > 0.3, "turned away");
                seat.press(PilotKeys.NONE);
                OrbitGameTests.tick(deck, day, 160);
                near(helper, deck.ship, new Vector3d(way.x, way.y, way.z), 1.5, "and back again");

                // It is saved.
                var json = ShipRecord.CODEC.encodeStart(JsonOps.INSTANCE, deck.ship).getOrThrow();
                ShipRecord loaded = ShipRecord.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
                helper.assertTrue(loaded.hold().equals(deck.ship.hold()) && loaded.nose().equals(deck.ship.nose()),
                        "saved: " + loaded.hold() + ", " + loaded.nose());

                // Steady: it stays as it is turned while it goes round. And without assist nothing is held.
                seat.hold(Hold.STEADY);
                OrbitGameTests.tick(deck, day, 5);
                Vector3d was = nose(deck.ship);
                OrbitGameTests.tick(deck, day, 100);
                near(helper, deck.ship, was, 0.5, "steady");
                seat.hold(new Hold(Heading.PROGRADE, new Vec3(0, 1, 0)));
                OrbitGameTests.tick(deck, day, 2);
                seat.press(new PilotKeys(PilotKeys.ASSIST));
                OrbitGameTests.tick(deck, day, 2);
                helper.assertTrue(!deck.ship.assist() && deck.ship.hold().steady(), "assist off lets go");
            } finally {
                FlightGameTests.leave(player);
            }
        }
        helper.succeed();
    }

    /** Near the ground, the way a ship goes is the one over the ground, whatever that does. */
    @GameTest
    public void overTheGroundToo(GameTestHelper helper) {
        OrbitGameTests.Day day = new OrbitGameTests.Day();
        try (Deck deck = OrbitGameTests.deck(helper, day, false)) {
            StageGameTests.rocket(deck, 0);
            wheels(deck);
            deck.tick(2);
            OrbitGameTests.put(deck, OrbitGameTests.X, LevelShape.SEA_LEVEL + 900, OrbitGameTests.Z,
                    RideGameTests.roll(0), new Vec3(30, 40, 0), 0);
            ServerPlayer player = FlightGameTests.aboard(deck, 1.5, 0, -1.5);
            SeatEntity seat = FlightGameTests.sit(deck, player);
            try {
                for (Heading heading : List.of(Heading.PROGRADE, Heading.RETROGRADE, Heading.UP)) {
                    seat.hold(new Hold(heading, new Vec3(0, 1, 0)));
                    OrbitGameTests.tick(deck, day, 100);
                    helper.assertTrue(deck.ship.orbit() == null, "over the ground");
                    // As it falls, its way turns quickly, and the nose is a little behind.
                    near(helper, deck.ship, ways(deck.ship).way(heading), 8, heading.toString());
                }
            } finally {
                FlightGameTests.leave(player);
            }
        }
        helper.succeed();
    }

    /** Boosters beside the lowest of three stages, and a cover on top; all blocks weigh a ton. */
    @GameTest
    public void stagesAreGoodForSoMuch(GameTestHelper helper) {
        Long2ObjectMap<BlockState> blocks = StageGameTests.threeStages();
        ShipParts parts = new ShipParts();
        blocks.forEach((cell, state) -> parts.set(ShipCells.x(cell), ShipCells.y(cell), ShipCells.z(cell), state));
        parts.setStages(ShipStages.of(blocks));
        Long2DoubleMap masses = new Long2DoubleOpenHashMap();
        blocks.keySet().forEach((long cell) -> masses.put(cell, 1_000));
        StagePlan plan = StagePlan.of(parts, masses);
        // Eight pairs of tanks: one in each booster, two in each stage.
        double mass = 1_000 * blocks.size() + 8 * FULL;
        List<StagePlan.Stage> stages = plan.stages(mass, parts.tanks(), ShipParts.Tank::capacity);
        double[] wanted = new double[5];
        wanted[0] = GAS * Math.log(mass / (mass - 4 * FULL)); // the boosters with the lowest stage
        mass -= 4 * FULL + 8_000;
        wanted[1] = 0; // which is empty then
        mass -= 8_000;
        wanted[2] = GAS * Math.log(mass / (mass - 2 * FULL));
        mass -= 2 * FULL + 8_000;
        wanted[3] = 0; // the cover holds nothing up
        mass -= 2_000;
        wanted[4] = GAS * Math.log(mass / (mass - 2 * FULL));
        helper.assertTrue(stages.size() == 5, "four drops: " + stages);
        for (int i = 0; i < 5; i++) {
            helper.assertTrue(Math.abs(stages.get(i).speed() - wanted[i]) < 1, "stage " + i + ": " + stages.get(i)
                    + ", wanted " + wanted[i]);
        }
        double burns = FULL / ShipParts.Engine.THRUSTER.flow();
        helper.assertTrue(stages.getFirst().seconds() == Math.round(burns) && stages.getFirst().left() == 100
                && stages.get(1).left() == 100, "it burns " + burns + " s: " + stages);

        // With the boosters half empty, the lowest stage has something left when they go.
        stages = plan.stages(1_000 * blocks.size() + 7 * FULL, parts.tanks(), tank -> tank.capacity()
                * (tank.x() < 0 || tank.x() > 1 ? 0.5 : 1));
        helper.assertTrue(stages.get(1).speed() > 30 && stages.getFirst().left() == 75, "half empty: " + stages);
        helper.succeed();
    }

    /** The pilot burns what a stage has, drops it, and burns the next: that gives what they were told. */
    @GameTest(maxTicks = 200)
    public void stagesGiveWhatTheySay(GameTestHelper helper) {
        OrbitGameTests.Day day = new OrbitGameTests.Day();
        try (Deck deck = OrbitGameTests.deck(helper, day, false)) {
            StageGameTests.rocket(deck, 4);
            wheels(deck);
            // A wall on the other side too, or its engines would push beside its middle, and tear off.
            for (int y = 0; y < 3; y++) {
                for (int z = -3; z <= 3; z++) {
                    FlightGameTests.set(deck, -3, y, z, Blocks.OAK_PLANKS.defaultBlockState());
                }
            }
            deck.tick(2);
            orbit(deck, day, 6_000);
            ServerPlayer player = FlightGameTests.aboard(deck, 1.5, 0, -1.5);
            SeatEntity seat = FlightGameTests.sit(deck, player);
            try {
                seat.hold(new Hold(Heading.NORMAL, new Vec3(0, 1, 0)));
                OrbitGameTests.tick(deck, day, 160);
                List<StagePlan.Stage> told = deck.ship.stages();
                helper.assertTrue(told.size() == 2 && told.get(0).speed() > 40 && told.get(1).speed()
                        > told.get(0).speed(), "two stages: " + told);
                for (int i = 0; i < 2; i++) {
                    ShipMotion from = deck.ship.inOrbit();
                    seat.press(new PilotKeys(PilotKeys.MORE_THROTTLE));
                    int ticks = 0;
                    while (deck.ship.stages().getFirst().left() > 0 || ticks < 20) {
                        OrbitGameTests.tick(deck, day, 1);
                        helper.assertTrue(++ticks < 200, "it burns out");
                    }
                    OrbitGameTests.tick(deck, day, 5);
                    ShipMotion now = deck.ship.inOrbit();
                    SpaceState coasted = WorldEngineMod.core().orbits().propagate(0, new SpaceState(from.x(), from.y(),
                            from.z(), from.vx(), from.vy(), from.vz()), (ticks + 5) / 20.0);
                    double faster = new Vec3(now.vx() - coasted.vx(), now.vy() - coasted.vy(), now.vz() - coasted.vz())
                            .length();
                    helper.assertTrue(Math.abs(faster / told.get(i).speed() - 1) < 0.03, "stage " + i + " gives "
                            + faster + " of " + told.get(i));
                    seat.press(new PilotKeys(PilotKeys.CUT));
                    OrbitGameTests.tick(deck, day, 2);
                    if (i == 0) {
                        seat.press(new PilotKeys(PilotKeys.STAGE));
                        OrbitGameTests.tick(deck, day, 5);
                        helper.assertTrue(deck.ship.stages().size() == 1 && Math.abs(deck.ship.stages().getFirst()
                                .speed() - told.get(1).speed()) <= 2, "the next: " + deck.ship.stages() + ", was "
                                + told);
                    }
                }
            } finally {
                FlightGameTests.leave(player);
            }
        }
        helper.succeed();
    }
}
