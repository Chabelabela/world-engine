package io.github.chabelabela.worldengine.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.nativebridge.PlanetKind;
import org.junit.jupiter.api.Test;

class PlanetsTest {
    // Part of the world format: changing these changes every generated world.
    private static final long HOME_SEED_12345 = -5_771_623_559_949_941_913L;
    private static final long MOON_SEED_12345 = -5_841_888_737_799_734_202L;

    @Test
    void homeFaceE1IsCentredOnTheLevelOrigin() {
        assertEquals(0, Planets.HOME.centreX());
        assertEquals(0, Planets.HOME.centreZ());
        PlanetHit hit = Planets.at(0, 0);
        assertSame(Planets.HOME, hit.planet());
        assertEquals(new FaceCell(PlanetFace.E1, 8_192, 8_192), hit.cell());
    }

    @Test
    void planetsMatchTheRoadmap() {
        assertEquals(16_384, Planets.HOME.cells());
        assertEquals(PlanetKind.TERRESTRIAL, Planets.HOME.kind());
        assertEquals(4_096, Planets.MOON.cells());
        assertEquals(PlanetKind.BARREN, Planets.MOON.kind());
        assertSame(Planets.MOON, Planets.byName("moon"));
        assertNull(Planets.byName("pluto"));
    }

    @Test
    void netsAreFarApart() {
        // Bounding boxes of the nets, grown by 1,024 blocks, must not touch.
        for (PlanetSpec a : Planets.ALL) {
            for (PlanetSpec b : Planets.ALL) {
                if (a != b) {
                    assertTrue(minX(a) - 1_024 >= maxX(b) || minX(b) - 1_024 >= maxX(a)
                            || minZ(a) - 1_024 >= maxZ(b) || minZ(b) - 1_024 >= maxZ(a), a.name() + " / " + b.name());
                }
            }
        }
        PlanetHit moon = Planets.at(Planets.MOON.centreX(), Planets.MOON.centreZ());
        assertSame(Planets.MOON, moon.planet());
        assertNull(Planets.at(70_000, 0));
    }

    @Test
    void gravityFallsOffWithAltitude() {
        assertEquals(10_430.4, Planets.HOME.radius(), 0.1);
        assertEquals(9.81, Planets.HOME.gravityAt(0), 1e-12);
        assertEquals(1.62, Planets.MOON.gravityAt(0), 1e-12);
        // 1.5 km up, at the handoff to the ship frame: (R / (R + h))² of the surface value.
        double f = Planets.HOME.radius() / (Planets.HOME.radius() + 1_500);
        assertEquals(9.81 * f * f, Planets.HOME.gravityAt(1_500), 1e-12);
        assertTrue(Planets.HOME.gravityAt(1_500) < 7.6);
        assertEquals(Planets.HOME.gravityAt(-Planets.HOME.radius() / 2), Planets.HOME.gravityAt(-1e9), 1e-12);
        assertThrows(IllegalArgumentException.class, () -> new PlanetSpec("x", 1L, PlanetKind.BARREN,
                new PlanetLayout(0, 0, 4_096), 1, 0, 0.0));
    }

    @Test
    void planetSeedsAreDistinctAndPinned() {
        assertNotEquals(Planets.HOME.seed(42L), Planets.MOON.seed(42L));
        assertNotEquals(Planets.HOME.seed(42L), Planets.HOME.seed(43L));
        assertEquals(HOME_SEED_12345, Planets.HOME.seed(12_345L));
        assertEquals(MOON_SEED_12345, Planets.MOON.seed(12_345L));
    }

    private static long minX(PlanetSpec p) {
        return p.layout().originX();
    }

    private static long maxX(PlanetSpec p) {
        return p.layout().originX() + 4L * p.cells();
    }

    private static long minZ(PlanetSpec p) {
        return p.layout().originZ() - (long) p.cells();
    }

    private static long maxZ(PlanetSpec p) {
        return p.layout().originZ() + 2L * p.cells();
    }

    @Test
    void thingsWeighLessOnTheMoon() {
        int x = Planets.MOON.centreX();
        int z = Planets.MOON.centreZ();
        assertEquals(Planets.MOON, Planets.around(x, z));
        assertEquals(1.62 / 9.81, GroundWeight.share(x, z), 1e-12);
        // Also in the overlap bands beyond its edges, but no further.
        assertEquals(Planets.MOON, Planets.around(Planets.MOON.layout().originX() - 100, z));
        assertEquals(null, Planets.around(Planets.MOON.layout().originX() - 200, z));
        assertEquals(1, GroundWeight.share(Planets.HOME.centreX(), Planets.HOME.centreZ()));
        assertEquals(1, GroundWeight.share(5_000_000, 5_000_000));
    }
}
