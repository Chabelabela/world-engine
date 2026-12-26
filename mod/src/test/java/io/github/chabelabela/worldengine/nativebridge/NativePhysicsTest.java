package io.github.chabelabela.worldengine.nativebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The physics world through the bridge (we-physics, M2a). */
class NativePhysicsTest {
    private static NativeCore core;

    @BeforeAll
    static void loadCore() {
        String path = System.getProperty("worldengine.native.path");
        assertNotNull(path, "the Gradle test task must set worldengine.native.path");
        core = NativeCore.load(Path.of(path));
    }

    /** A section whose 16x16x16 blocks are all full cubes. */
    private static TerrainSection solid() {
        TerrainSection section = new TerrainSection();
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    section.full(x, y, z);
                }
            }
        }
        return section;
    }

    private static ShipBlocks rod() {
        return new ShipBlocks().full(0, 0, 0, 1000).full(1, 0, 0, 1000).full(2, 0, 0, 1000);
    }

    @Test
    void aShipFallsOntoTheTerrainAndSleeps() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            world.setSection(0, -1, 0, solid()); // its top is at y = 0
            world.addShip(1, ShipMotion.at(4, 3, 4), new ShipBlocks().full(0, 0, 0, 2500).full(1, 0, 0, 2500));
            for (int i = 0; i < 20; i++) {
                world.step(60);
            }
            ShipState s = world.ships().get(0);
            assertEquals(1, s.id());
            assertEquals(0, s.motion().y(), 1e-3);
            assertTrue(s.sleeping());
        }
    }

    @Test
    void massPropertiesComeFromTheBlocks() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            world.addShip(7, ShipMotion.at(0, 50, 0), rod());
            ShipMass m = world.shipMass(7);
            assertEquals(3000, m.mass(), 1e-9);
            assertEquals(1.5, m.cx(), 1e-12);
            assertEquals(0.5, m.cy(), 1e-12);
            assertEquals(500, m.inertia()[0], 1e-6); // about x
            assertEquals(2500, m.inertia()[4], 1e-6); // about y
            assertEquals(0, m.inertia()[1], 1e-6);
        }
    }

    @Test
    void anOffCentreForceSpinsTheShip() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            world.addShip(1, ShipMotion.at(0, 0, 0), rod());
            world.setShipGravity(1, 0);
            world.setShipControls(1, List.of(new ShipForce(0, 1000, 0, 3, 0.5, 0.5)), 0, 0, 0);
            world.step(1);
            ShipMotion m = world.ships().get(0).motion();
            assertEquals(0.01, m.wz(), 1e-9); // 1,000 N x 1.5 m / 2,500 kg m² / 60 s
            assertEquals(1000.0 / 3000 / 60, m.vy(), 1e-9);
        }
    }

    @Test
    void aRocketBurnsItsTanksAndComesApart() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            ShipBlocks blocks = new ShipBlocks();
            for (int y = 0; y < 4; y++) {
                blocks.full(0, y, 0, 1000);
            }
            world.addShip(1, ShipMotion.at(0, 500, 0), blocks);
            world.setShipGravity(1, 0);
            assertEquals(0, world.ships().get(0).tanks().length);
            world.setShipTanks(1, List.of(new ShipTank(0, 1, 0, false, 5, 423, 400),
                    new ShipTank(0, 2, 0, true, 5, 1141, 1000)));
            world.setShipParts(1, new FlightParts()
                    .engine(0.5, 0, 0.5, 0, 40_000, 0, 1, 40, 0.1, 1, 5)
                    .jet(0.5, 3.5, 0.5, 100, 1, FlightParts.ENDLESS)
                    .surface(0.5, 0.5, 1.5, 1, 0, 0, 2, 0.1)
                    .chute(0.5, 4, 0.5, 10, 1e5)
                    .leg(0.5, 0, 0.5, 0, -1, 0, 2, 1, 1e5, 0, 0, 0, 0));
            assertEquals(5400, world.ships().get(0).mass(), 1e-9);
            world.step(60);
            ShipState ship = world.ships().get(0);
            assertEquals(7.44, ship.motion().vy(), 0.02);
            assertEquals(1360, ship.tanks()[0] + ship.tanks()[1], 1e-6);
            assertSame(ShipAir.NONE, ship.air());

            assertThrows(IllegalArgumentException.class, () -> world.splitShip(1, 2, blocks, new boolean[3]));
            world.splitShip(1, 2, blocks, new boolean[] {true, true, false, false});
            List<ShipState> two = world.ships();
            assertEquals(List.of(1, 2), two.stream().map(ShipState::id).toList());
            assertEquals(1, two.get(0).tanks().length);
            assertEquals(ship.tanks()[1], two.get(0).tanks()[0]);
            assertEquals(ship.tanks()[0], two.get(1).tanks()[0]);
            assertEquals(ship.motion().y(), two.get(1).motion().y(), 1e-9, "in the same frame");
            double before = two.get(1).motion().vy();
            world.pushShip(2, 0, -2 * two.get(1).mass(), 0, 0.5, 1, 0.5);
            assertEquals(before - 2, world.ships().get(1).motion().vy(), 1e-9, "pushed down");
            // What it has left to burn is worth nothing without the rest.
            world.step(60);
            assertEquals(ship.tanks()[0], world.ships().get(1).tanks()[0]);
        }
    }

    @Test
    void aShipHoldsADirectionAndFeelsTheAir() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            world.addShip(1, new ShipMotion(0, 500, 0, 0, 0, 0, 1, 60, 0, 0, 0, 0, 0), rod());
            world.setShipOverPlanet(1, true);
            world.setShipSteering(1, 1e5, 0, 0, 0, true);
            world.setShipHeading(1, Heading.UP, 1, 0, 0, 0, 0, 0);
            world.step(180);
            ShipState ship = world.ships().get(0);
            // Its x axis points up.
            ShipMotion m = ship.motion();
            assertEquals(1, 2 * (m.qx() * m.qy() + m.qw() * m.qz()), 1e-3);
            assertTrue(ship.air().density() > 0.3 && ship.air().temperature() > 200, ship.air().toString());
            assertEquals(Math.sqrt(m.vx() * m.vx() + m.vy() * m.vy() + m.vz() * m.vz()), ship.air().speed(), 1e-6);
            assertTrue(m.vx() < 59, "the air slows it");
            assertThrows(NativeCoreException.class,
                    () -> world.setShipHeading(1, Heading.FIXED, 1, 0, 0, 0, 0, 0));
            world.setShipHeading(1, Heading.NONE, 1, 0, 0, 0, 0, 0);
        }
    }

    @Test
    void reactionWheelsTurnTheShipAndStopIt() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            world.addShip(1, ShipMotion.at(0, 0, 0), rod());
            world.setShipGravity(1, 0);
            world.setShipSteering(1, 1e5, 0, 1, 0, true);
            world.step(120);
            assertEquals(1, world.ships().get(0).motion().wy(), 1e-3, "the rate of a full command");
            world.setShipSteering(1, 1e5, 0, 0, 0, true);
            world.step(300);
            assertEquals(0, world.ships().get(0).motion().wy(), 1e-3);
            assertThrows(NativeCoreException.class, () -> world.setShipSteering(1, 1e5, 2, 0, 0, true));
            assertThrows(NativeCoreException.class, () -> world.setShipSteering(7, 1e5, 0, 0, 0, true));
        }
    }

    @Test
    void slabsCollideAsTheirBoxes() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            // A terrain section that is only a slab floor, and a top slab dropped on it.
            world.setSection(0, 0, 0, new TerrainSection().box(0, 0, 0, 16, 0.5, 16));
            world.addShip(1, ShipMotion.at(6, 3, 6), new ShipBlocks().boxes(0, 0, 0, Matter.of(1250), 0, 0.5, 0, 1, 1, 1));
            for (int i = 0; i < 10; i++) {
                world.step(60);
            }
            assertEquals(0.0, world.ships().get(0).motion().y(), 1e-3, "the top slab's underside lands at 0.5");
        }
    }

    @Test
    void shipsAreListedByIdAndCanBeMovedAndRemoved() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            for (int id : new int[] {9, 2, 5}) {
                world.addShip(id, ShipMotion.at(10 * id, 50, 0), new ShipBlocks().full(0, 0, 0, 1));
            }
            assertEquals(List.of(2, 5, 9), world.ships().stream().map(ShipState::id).toList());
            world.setShipMotion(5, new ShipMotion(1, 2, 3, 0, 1, 0, 0, 4, 0, 0, 0, 0, 0));
            ShipMotion m = world.ships().get(1).motion();
            assertEquals(1, m.x());
            assertEquals(1, m.qy());
            assertEquals(4, m.vx());
            world.removeShip(5);
            assertEquals(2, world.ships().size());
            world.clearSection(0, 0, 0);
        }
    }

    /** What broke of a tower of three blocks, 5 MPa strong each, that hit the ground at 30 m/s. */
    private static int[] crash(NativeCore.PhysicsWorld world) {
        Matter weak = new Matter(1000, Double.POSITIVE_INFINITY, 5e6);
        world.setSection(0, 0, 0, new TerrainSection().box(0, 0, 0, 16, 1, 16));
        ShipBlocks tower = new ShipBlocks();
        for (int y = 0; y < 3; y++) {
            tower.boxes(0, y, 0, weak, 0, 0, 0, 1, 1, 1);
        }
        world.addShip(1, new ShipMotion(6, 4, 6, 0, 0, 0, 1, 0, -30, 0, 0, 0, 0), tower);
        int[] broken = new int[0];
        double jolt = 0;
        for (int i = 0; i < 80; i++) {
            world.step(1);
            ShipStress stress = world.ships().get(0).stress();
            jolt = Math.max(jolt, stress.jolt());
            if (stress.broken() > 0 && broken.length == 0) {
                broken = world.takeDamage(1, stress.broken());
                assertEquals(4 * stress.broken(), broken.length);
                assertEquals(0, world.takeDamage(1, 100).length, "each once");
            }
        }
        // Nobody rebuilds it without what broke, so it stays where the ground stopped it.
        assertEquals(broken.length > 0 ? 31 : 0, jolt, 1, "how hard it was jolted, in m/s");
        return broken;
    }

    @Test
    void crashesBreakShipsUnlessToldNotTo() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            int[] broken = crash(world);
            assertTrue(broken.length >= 4, "nothing broke");
            assertEquals(List.of(0, 0, 0, -1), java.util.Arrays.stream(broken).limit(4).boxed().toList(),
                    "its lowest block is crushed");
        }
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            world.setBreaking(false);
            assertEquals(0, crash(world).length);
        }
    }

    @Test
    void badCallsThrow() {
        NativeCore.PhysicsWorld world = core.newPhysicsWorld();
        world.addShip(1, ShipMotion.at(0, 0, 0), new ShipBlocks().full(0, 0, 0, 1));
        NativeCoreException e = assertThrows(NativeCoreException.class,
                () -> world.addShip(1, ShipMotion.at(0, 0, 0), new ShipBlocks().full(0, 0, 0, 1)));
        assertTrue(e.getMessage().contains("already exists"), e.getMessage());
        e = assertThrows(NativeCoreException.class, () -> world.removeShip(2));
        assertTrue(e.getMessage().contains("no ship 2"), e.getMessage());
        assertThrows(NativeCoreException.class, () -> world.addShip(3, ShipMotion.at(0, 0, 0), new ShipBlocks()));
        assertThrows(NativeCoreException.class,
                () -> world.addShip(3, ShipMotion.at(0, 0, 0), new ShipBlocks().full(0, 0, 0, -1)));
        assertThrows(NativeCoreException.class, () -> world.step(601));
        assertThrows(IllegalArgumentException.class, () -> new ShipBlocks().boxes(0, 0, 0, Matter.of(1), 0, 0, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new TerrainSection().full(16, 0, 0));
        world.close();
        world.close();
        assertThrows(IllegalStateException.class, () -> world.step(1));
    }

    @Test
    void idsBeyondIntRoundTrip() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            world.addShip(-1, ShipMotion.at(0, 50, 0), new ShipBlocks().full(0, 0, 0, 1));
            world.addShip(Integer.MIN_VALUE, ShipMotion.at(10, 50, 0), new ShipBlocks().full(0, 0, 0, 1));
            // The core orders ids as u32: 2^31 comes before 2^32 - 1.
            assertEquals(List.of(Integer.MIN_VALUE, -1), world.ships().stream().map(ShipState::id).toList());
            assertEquals(1, world.shipMass(-1).mass(), 1e-12);
        }
    }

    @Test
    void aBlockThatDoesntCollideStillWeighs() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            world.addShip(1, ShipMotion.at(0, 50, 0), new ShipBlocks().full(1, 0, 0, 1).empty(0, 0, 0, Matter.of(1)));
            ShipMass m = world.shipMass(1);
            assertEquals(2, m.mass(), 1e-12);
            assertEquals(1.0, m.cx(), 1e-12);
        }
    }

    @Test
    void aFullBuilderStaysConsistent() {
        ShipBlocks blocks = new ShipBlocks();
        for (int i = 0; i < ShipBlocks.MAX_BLOCKS; i++) {
            blocks.full(i % 256, i / 65_536, (i / 256) % 256, 1);
        }
        assertThrows(IllegalStateException.class, () -> blocks.boxes(0, 0, 0, Matter.of(1), 0, 0, 0, 1, 1, 1));
        assertThrows(IllegalStateException.class, () -> blocks.full(0, 0, 0, 1));
        assertEquals(ShipBlocks.MAX_BLOCKS, blocks.size());
        assertEquals(0, blocks.boxCount());
    }

    /** A section all of still water, or only its lowest layer. */
    private static TerrainSection water(int height) {
        TerrainSection section = new TerrainSection();
        for (int y = 0; y < height; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    section.water(x, y, z, 8);
                }
            }
        }
        return section;
    }

    /** A sea whose surface is at 8/9. */
    private static void flood(NativeCore.PhysicsWorld world) {
        for (int x = -1; x <= 0; x++) {
            for (int z = -1; z <= 0; z++) {
                world.setSection(x, 0, z, water(1));
                world.setSection(x, -1, z, water(16));
            }
        }
    }

    /** An open boat, 5 long and wide and 3 high. */
    private static ShipBlocks tub(double mass) {
        ShipBlocks blocks = new ShipBlocks();
        for (int y = 0; y < 3; y++) {
            for (int z = 0; z < 5; z++) {
                for (int x = 0; x < 5; x++) {
                    if (y == 0 || x % 4 == 0 || z % 4 == 0) {
                        blocks.full(x, y, z, mass);
                    }
                }
            }
        }
        return blocks;
    }

    @Test
    void aBoatFloatsAndKeepsItsWaterWhenItIsBuiltAgain() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            flood(world);
            world.addShip(1, ShipMotion.at(0, 0, 0), tub(500));
            for (int i = 0; i < 40; i++) {
                world.step(60);
            }
            ShipState s = world.ships().get(0);
            double deep = 57 * 500.0 / 1000 / 25; // 57 blocks of 500 kg, over 25 m²
            assertEquals(8 / 9.0 - deep, s.motion().y(), 0.01);
            assertEquals(8 / 9.0, s.afloat().surface(), 1e-12);
            assertEquals(75, s.afloat().capacity(), 1e-9);
            assertTrue(s.afloat().inWater() && s.holds().isDry());
            assertEquals(1, s.holds().size());
            assertEquals(0, s.holds().at(2.5, 1.5, 2.5));
            assertEquals(-1, s.holds().at(0.5, 1.5, 2.5));

            world.setShipWater(1, new double[] {2.5, 1.5, 2.5, 4.5, 0.5, 0.5, 0.5, 100});
            world.step(1);
            ShipState wet = world.ships().get(0);
            assertEquals(4.5, wet.afloat().aboard(), 1e-9);
            assertEquals(-0.5, wet.holds().level(0), 0.01);
            assertEquals(4.5, wet.holds().water()[3], 1e-9);

            world.rebuildShip(1, tub(500).full(2, 0, -1, 500));
            world.step(1);
            ShipState built = world.ships().get(0);
            assertEquals(4.5, built.afloat().aboard(), 0.01);
            assertTrue(built.holds().hull() != wet.holds().hull());
            world.removeShip(1);
            assertTrue(world.ships().isEmpty());
        }
    }

    @Test
    void fittingsWorkInTheWater() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            flood(world);
            world.addShip(1, ShipMotion.at(-2, -0.2, -2), tub(500));
            world.setShipWater(1, new double[] {2.5, 1.5, 2.5, 4.5});
            world.setShipFittings(1, new ShipFittings().propeller(2.5, 0.5, -0.5, 0, 0, 1e5)
                    .rudder(2.5, 0.5, -0.5, 1, 0, 0, 2).ballast(2.5, 0.5, 2.5, 900).pump(2.5, 0.5, 2.5, 0.6));
            world.step(60);
            ShipState s = world.ships().get(0);
            assertEquals(3.9, s.afloat().aboard(), 1e-6);
            assertEquals(0.6, s.afloat().pumped(), 1e-9);
            assertTrue(s.motion().vz() > 0.5, s.toString());
            assertThrows(NativeCoreException.class, () -> world.setShipFittings(2, new ShipFittings()));
        }
    }

    @Test
    void waterIsNinthsOfABlock() {
        assertThrows(IllegalArgumentException.class, () -> new TerrainSection().water(0, 0, 0, 9));
        assertThrows(IllegalArgumentException.class, () -> new TerrainSection().water(16, 0, 0, 1));
        TerrainSection section = new TerrainSection().water(1, 2, 3, 0);
        assertEquals(null, section.waterArray());
        assertEquals(5, section.water(1, 2, 3, 5).waterArray()[(2 << 8) | (3 << 4) | 1]);
        assertTrue(section.isEmpty());
    }
}
