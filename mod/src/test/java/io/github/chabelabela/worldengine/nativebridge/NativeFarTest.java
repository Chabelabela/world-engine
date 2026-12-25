package io.github.chabelabela.worldengine.nativebridge;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.planet.Planets;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class NativeFarTest {
    private static final int CELLS = Planets.HOME.cells();
    private static NativeCore core;

    @BeforeAll
    static void loadCore() {
        core = NativeCore.load(Path.of(System.getProperty("worldengine.native.path")));
    }

    @Test
    void tilesAreTheTerrainsColumns() {
        FarColumns tile = core.far().tile(42, CELLS, PlanetKind.TERRESTRIAL, 2, 0, 10, 20, CELLS);
        TerrainColumns real = core.terrainColumns(42, CELLS, PlanetKind.TERRESTRIAL, 2, 639, 1_279, 66, 66);
        assertEquals(66 * 66, tile.heights().length);
        for (int i = 0; i < tile.heights().length; i++) {
            assertEquals(real.heights()[i], tile.heights()[i]);
            assertEquals(real.biomes()[i], tile.cover()[i]);
        }
    }

    @Test
    void thereIsNoTileOffAFace() {
        assertThrows(NativeCoreException.class,
                () -> core.far().tile(42, CELLS, PlanetKind.TERRESTRIAL, 2, 8, 1, 0, 0));
        assertThrows(NativeCoreException.class,
                () -> core.far().tile(42, CELLS, PlanetKind.TERRESTRIAL, 6, 0, 0, 0, 0));
    }

    @Test
    void quadsHaveTheColoursTheyWereGiven() {
        NativeFar.Surface own = new NativeFar.Surface(FarColumns.ACROSS);
        NativeFar.Surface parent = new NativeFar.Surface(NativeFar.PARENT_ACROSS);
        java.util.Arrays.fill(own.tops(), 0x123456);
        java.util.Arrays.fill(parent.tops(), 0xABCDEF);
        ByteBuffer flat = ByteBuffer.wrap(core.far().quads(own, parent)).order(ByteOrder.nativeOrder());
        assertEquals(16 * NativeFar.QUAD_BYTES, flat.capacity(), "level ground is a quad for each 16 x 16 cells");
        assertEquals(0x123456, flat.getInt(8) & 0xFFFFFF);
        assertEquals(0xABCDEF, flat.getInt(12) & 0xFFFFFF);
        own.heights()[33 * FarColumns.ACROSS + 33] = 5;
        assertTrue(core.far().quads(own, parent).length > flat.capacity());
        assertThrows(NativeCoreException.class, () -> core.far().quads(parent, parent));
    }

    @Test
    void directionsAreWhereTheGroundIsInSpace() {
        double[] there = core.far().directions(CELLS, 4, 0, 0, 5_000, 12_000);
        double radius = Planets.HOME.radius();
        // A planet turns about its y axis, and starts turned by half a turn.
        for (int i = 0; i < 2; i++) {
            SpaceState real = core.orbits().toSpace(0, new OverGround(4, i * 5_000, 0, i * 12_000, 0, 0, 0),
                    SpaceClock.START).state();
            assertArrayEquals(new double[] {-real.x(), real.y(), -real.z()},
                    new double[] {there[3 * i] * radius, there[3 * i + 1] * radius, there[3 * i + 2] * radius}, 1.0e-6);
        }
    }
}
