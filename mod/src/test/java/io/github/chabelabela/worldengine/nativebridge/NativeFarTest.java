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
        FarColumns tile = core.far().tile(42, CELLS, PlanetKind.TERRESTRIAL, 2, 0, 10, 20);
        TerrainColumns real = core.terrainColumns(42, CELLS, PlanetKind.TERRESTRIAL, 2, 639, 1_279, 66, 66);
        assertEquals(66 * 66, tile.heights().length);
        for (int i = 0; i < tile.heights().length; i++) {
            boolean leaves = (tile.cover()[i] & FarColumns.LEAVES) != 0;
            int above = tile.heights()[i] - real.heights()[i];
            boolean trunk = (tile.cover()[i] & FarColumns.TRUNK) != 0;
            assertTrue(trunk ? tile.hollow()[i] < above : tile.hollow()[i] == above);
            assertTrue(leaves ? tile.crown()[i] > 0 && tile.crown()[i] <= tile.hollow()[i] : tile.crown()[i] == 0);
            assertTrue(leaves ? above >= 2 && above <= 12 : above == 0 && !trunk);
            assertEquals(real.biomes()[i], tile.cover()[i] & ~(FarColumns.LEAVES | FarColumns.TRUNK));
        }
    }

    @Test
    void thereIsNoTileOffAFace() {
        assertThrows(NativeCoreException.class,
                () -> core.far().tile(42, CELLS, PlanetKind.TERRESTRIAL, 2, 8, 1, 0));
        assertThrows(NativeCoreException.class,
                () -> core.far().tile(42, CELLS, PlanetKind.TERRESTRIAL, 6, 0, 0, 0));
    }

    @Test
    void treesStandWhereTilesShowLeaves() {
        int found = 0;
        for (int tile = 0; tile < 256; tile++) {
            FarColumns columns = core.far().tile(42, CELLS, PlanetKind.TERRESTRIAL, 2, 0, tile, 0);
            for (NativeFar.Tree tree : core.far().treesOver(42, CELLS, PlanetKind.TERRESTRIAL, 2, 64 * tile, 0, 64)) {
                int i = tree.x() - 64 * tile;
                if (i < 0 || i >= 64 || tree.z() >= 64) {
                    continue;
                }
                int index = (tree.z() + 1) * FarColumns.ACROSS + i + 1;
                assertEquals(tree.biome().id() | FarColumns.LEAVES | FarColumns.TRUNK, columns.cover()[index]);
                assertTrue(columns.heights()[index] >= tree.ground() + tree.tall());
                found++;
            }
        }
        assertTrue(found > 100, "trees: " + found);
        assertThrows(NativeCoreException.class,
                () -> core.far().treesOver(42, CELLS, PlanetKind.TERRESTRIAL, 2, CELLS - 15, 0, 16));
    }

    @Test
    void quadsHaveTheColoursTheyWereGiven() {
        NativeFar.Surface own = new NativeFar.Surface(FarColumns.ACROSS);
        NativeFar.Surface parent = new NativeFar.Surface(NativeFar.PARENT_ACROSS);
        for (int i = 0; i < FarColumns.ACROSS * FarColumns.ACROSS; i++) {
            own.paint(i, 0x111111, 0x222222, 0x123456, 0x444444, 0x888888);
        }
        for (int i = 0; i < NativeFar.PARENT_ACROSS * NativeFar.PARENT_ACROSS; i++) {
            parent.paint(i, 0x555555, 0x666666, 0xABCDEF, 0x777777, 0x999999);
        }
        ByteBuffer flat = ByteBuffer.wrap(core.far().quads(2, own, parent)).order(ByteOrder.nativeOrder());
        assertEquals(16 * NativeFar.QUAD_BYTES, flat.capacity(), "level ground is a quad for each 16 x 16 cells");
        assertEquals(0x123456, flat.getInt(8) & 0xFFFFFF);
        assertEquals(0xABCDEF, flat.getInt(12) & 0xFFFFFF);
        // Leaves in the air: a top, a side from below and four around them more. The ground stays as it is.
        own.set(33 * FarColumns.ACROSS + 33, 5, 3, 0);
        ByteBuffer tree = ByteBuffer.wrap(core.far().quads(2, own, parent)).order(ByteOrder.nativeOrder());
        assertEquals(22 * NativeFar.QUAD_BYTES, tree.capacity());
        int tops = 0;
        for (int i = 0; i < tree.capacity(); i += NativeFar.QUAD_BYTES) {
            tops += (tree.getInt(i + 8) & 0xFFFFFF) == 0x111111 ? 1 : 0;
        }
        assertEquals(1, tops);
        assertThrows(NativeCoreException.class, () -> core.far().quads(2, parent, parent));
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
