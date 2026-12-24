package io.github.chabelabela.worldengine.nativebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class NativeOrbitsTest {
    private static NativeCore core;
    private static NativeOrbits orbits;

    @BeforeAll
    static void loadCore() {
        core = NativeCore.load(Path.of(System.getProperty("worldengine.native.path")));
        orbits = core.orbits();
    }

    @Test
    void theModAndTheCoreHaveTheSamePlanets() {
        assertEquals(Planets.ALL.size(), orbits.bodies().size());
        for (int i = 0; i < Planets.ALL.size(); i++) {
            PlanetSpec planet = Planets.ALL.get(i);
            Body body = orbits.body(i);
            assertEquals(planet.name(), body.name());
            assertEquals(planet.cells(), body.cells());
            assertEquals(planet.radius(), body.radius(), 1e-9);
            assertEquals(planet.surfaceGravity(), body.mu() / (body.radius() * body.radius()), 1e-9);
            assertEquals(planet.dayTicks(), body.day() * 20, 1e-9);
            // The sun rises at the reference meridian of a planet that has turned by half a turn.
            double offset = (body.phase() / (2 * Math.PI) - 0.5) * planet.dayTicks();
            assertEquals(planet.dayOffset(), Math.floorMod(Math.round(offset), planet.dayTicks()));
        }
        assertEquals(-1, orbits.body(0).parent());
        assertEquals(0, orbits.body(1).parent());
        assertEquals(9_750, orbits.body(1).influence(), 10);
    }

    @Test
    void theirSurfacesAreInTheSamePlaces() {
        // A ship put into orbit from the level is over the point of the planet that the mod has there.
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            int id = 0;
            for (PlanetSpec planet : Planets.ALL) {
                for (PlanetFace face : PlanetFace.values()) {
                    double x = planet.layout().faceOriginX(face) + 100;
                    double z = planet.layout().faceOriginZ(face) + 900;
                    world.addShip(++id, ShipMotion.at(x, 1_063, z), new ShipBlocks().full(0, 0, 0, 1_000));
                    world.enterOrbit(id);
                    ShipState ship = world.ships().get(id - 1);
                    assertEquals(Planets.ALL.indexOf(planet), ship.orbit().body());
                    ShipMotion m = ship.motion();
                    OverGround over = orbits.toSurface(ship.orbit().body(),
                            new SpaceState(m.x(), m.y(), m.z(), m.vx(), m.vy(), m.vz()), world.clock());
                    assertEquals(face.id(), over.face());
                    assertEquals(100.5, over.x(), 1e-6);
                    assertEquals(1_000.5, over.altitude(), 1e-6);
                    assertEquals(900.5, over.z(), 1e-6);
                }
            }
        }
    }

    @Test
    void theMoonCoastsRoundHome() {
        SpaceState start = orbits.bodyState(1, 0);
        SpaceState later = orbits.propagate(0, start, 1_000);
        SpaceState moon = orbits.bodyState(1, 1_000);
        assertEquals(moon.x(), later.x(), 1e-4);
        assertEquals(moon.z(), later.z(), 1e-4);
        Conic path = orbits.conic(0, start);
        assertEquals(2_880, path.period(), 1e-3);
        assertEquals(60_752, path.apoapsis(), 1);
        assertEquals(1, path.ny(), 1e-9);
    }

    @Test
    void aShotAtTheMoonGetsIntoItsSphere() {
        SpaceState moon = orbits.bodyState(1, 0);
        double near = 45_000 / moon.distance();
        double fast = 200 / moon.distance();
        SpaceState shot = new SpaceState(moon.x() * near, 0, moon.z() * near, moon.x() * fast, 0, moon.z() * fast);
        SpaceClock still = new SpaceClock(0, 0, 0);
        SphereCrossing found = orbits.nextCrossing(0, shot, still, 1_000);
        assertEquals(1, found.into());
        assertEquals(orbits.body(1).influence(), moon.distance() - orbits.propagate(0, shot, found.after()).distance(), 0.1);
        SphereCrossing none = orbits.nextCrossing(0, shot, still, 1);
        assertEquals(new SphereCrossing(Double.POSITIVE_INFINITY, -1, 1), none);
    }

    @Test
    void toSpaceAndBack() {
        OverGround at = new OverGround(2, 5_000, 300, 7_000, 12, -3, 40);
        SpaceClock clock = new SpaceClock(5, 777, 1);
        InSpace up = orbits.toSpace(0, at, clock);
        assertEquals(Planets.HOME.radius() + 300, up.state().distance(), 1e-6);
        OverGround back = orbits.toSurface(0, up.state(), clock);
        assertEquals(at.face(), back.face());
        assertEquals(at.x(), back.x(), 1e-6);
        assertEquals(at.vz(), back.vz(), 1e-8);
        assertThrows(NativeCoreException.class, () -> orbits.toSpace(0, new OverGround(9, 0, 0, 0, 0, 0, 0), clock));
        assertThrows(NativeCoreException.class, () -> orbits.bodyState(7, 0));
        assertThrows(NativeCoreException.class, () -> orbits.conic(0, new SpaceState(0, 0, 0, 0, 0, 0)));
    }

    @Test
    void aShipGoesToOrbitAndBack() {
        try (NativeCore.PhysicsWorld world = core.newPhysicsWorld()) {
            ShipMotion start = new ShipMotion(300, 1_563, -700, 0, 0, 0, 1, 100, 20, 50, 0, 0.1, 0);
            world.addShip(4, start, new ShipBlocks().full(0, 0, 0, 1_000));
            world.setShipOverPlanet(4, true);
            world.setClock(new SpaceClock(50, 400, 1));
            assertNull(world.ships().getFirst().orbit());
            assertThrows(NativeCoreException.class, () -> world.leaveOrbit(4));
            world.enterOrbit(4);
            ShipState up = world.ships().getFirst();
            assertNotNull(up.orbit());
            assertEquals(new ShipOrbit(0, 0, 0), up.orbit());
            world.leaveOrbit(4);
            ShipMotion down = world.ships().getFirst().motion();
            assertEquals(start.x(), down.x(), 1e-5);
            assertEquals(start.vz(), down.vz(), 1e-6);
            // The same orbit, by hand, and in warp.
            world.putInOrbit(4, 0, up.motion());
            world.advance(3, 40);
            assertEquals(52, world.clock().ships(), 1e-9);
            assertEquals(402, world.clock().planets(), 1e-9);
            world.setPlanets(10, 0);
            assertEquals(new SpaceClock(world.clock().ships(), 10, 0), world.clock());
            ShipState coasting = world.ships().getFirst();
            ShipMotion m = up.motion();
            SpaceState expected = orbits.propagate(0, new SpaceState(m.x(), m.y(), m.z(), m.vx(), m.vy(), m.vz()), 2);
            assertEquals(expected.x(), coasting.motion().x(), 1e-6);
            // Thrown up at 115 m/s, it comes down again.
            assertTrue(Double.isFinite(coasting.orbit().untilLow()));
            assertThrows(NativeCoreException.class, () -> world.advance(3, 0));
            assertEquals(List.of(4), world.ships().stream().map(ShipState::id).toList());
        }
    }
}
