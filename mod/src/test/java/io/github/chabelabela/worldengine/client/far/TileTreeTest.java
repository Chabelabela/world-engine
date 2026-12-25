package io.github.chabelabela.worldengine.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.far.FarTile;
import io.github.chabelabela.worldengine.far.TileKey;
import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.NativeFar;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.Planets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class TileTreeTest {
    private static final double RADIUS = Planets.HOME.radius();
    static final NativeFar FAR = NativeCore.load(Path.of(System.getProperty("worldengine.native.path"))).far();

    static Vector3d over(PlanetFace face, double x, double z, double altitude) {
        double[] d = FAR.directions(Planets.HOME.cells(), face.id(), x, z);
        return new Vector3d(d[0], d[1], d[2]).mul(RADIUS + altitude);
    }

    private static FarTile level(int height) {
        short[] heights = new short[FarTile.COLUMNS];
        Arrays.fill(heights, (short) height);
        // What it looks like doesn't matter here.
        return new FarTile(List.of(new FarTile.Look(null, null, null, 0)), new byte[FarTile.COLUMNS], heights,
                new byte[FarTile.COLUMNS], new byte[FarTile.COLUMNS]);
    }

    /** Looks until everything needed is there. */
    static void settle(TileTree tree, Vector3d eye, Detail detail, double now) {
        for (int i = 0; i < 12; i++) {
            tree.look(eye, 0, detail, now);
            for (TileTree.Node node : tree.needed()) {
                if (node.tile == null) {
                    tree.put(node.key, level(0));
                }
                node.mesh = () -> { };
            }
        }
    }

    private static final Vector3d[] EYES = {over(PlanetFace.E1, 8_000, 8_000, 2), over(PlanetFace.E1, 3, 9_000, 2),
            over(PlanetFace.NORTH, 100, 200, 300), over(PlanetFace.E3, 12_345, 6_789, 1_100),
            over(PlanetFace.SOUTH, 8_192, 16_000, 10_000), over(PlanetFace.E0, 5_000, 5_000, 90_000)};

    @Test
    void whatIsDrawnCoversThePlanetOnce() {
        for (Vector3d eye : EYES) {
            TileTree tree = new TileTree(0, FAR, node -> { });
            settle(tree, eye, new Detail(512), 0);
            long covered = tree.drawn().stream().mapToLong(node -> (long) node.key.across() * node.key.across()).sum();
            assertEquals(6L * Planets.HOME.cells() * Planets.HOME.cells(), covered);
            assertEquals(tree.drawn().size(), tree.drawn().stream().map(node -> node.key).distinct().count());
            long seen = tree.drawn().stream().filter(node -> node.inSight).count();
            // Most are needed some hundred metres above a corner of the cube, where cells are smallest.
            assertTrue(tree.count() < 1_800, "not too many: " + tree.count());
            assertEquals(tree.count(), tree.needed().size());
            assertTrue(seen < 900, "nor in sight: " + seen);
        }
    }

    @Test
    void neighboursFit() {
        for (double reach : new double[] {224, 256, 512, 700}) {
            Detail detail = new Detail(reach);
            int finer = 0;
            for (Vector3d eye : EYES) {
                TileTree tree = new TileTree(0, FAR, node -> { });
                settle(tree, eye, detail, 0);
                for (TileTree.Node node : tree.drawn()) {
                    if (!node.inSight) {
                        continue;
                    }
                    int across = node.key.across();
                    for (int side = 0; side < 4; side++) {
                        for (int i = 0; i <= 8; i++) {
                            double along = Math.clamp(i / 8.0, 0.001, 0.999) * across;
                            double x = node.key.x() * across + (side == 0 ? 0 : side == 1 ? across : along);
                            double z = node.key.z() * across + (side == 2 ? 0 : side == 3 ? across : along);
                            Vector3d edge = over(node.key.face(), x, z, 0);
                            TileTree.Node other = across(tree, node, side, x, z);
                            if (other == null || !other.inSight) {
                                continue; // another face's, or nobody sees where they meet
                            }
                            int level = node.key.level();
                            assertTrue(Math.abs(other.key.level() - level) <= 1, node.key + " beside " + other.key);
                            if (other.key.level() == level + 1) {
                                finer++;
                                double distance = edge.distance(eye);
                                assertEquals(1, detail.morph(level, distance), "turned: " + node.key);
                                assertEquals(0, detail.morph(level + 1, distance), "still whole: " + other.key);
                            }
                        }
                    }
                }
            }
            assertTrue(finer > 100, "some have coarser neighbours: " + finer);
        }
    }

    private static TileTree.Node across(TileTree tree, TileTree.Node node, int side, double x, double z) {
        double beyondX = x + (side == 0 ? -0.5 : side == 1 ? 0.5 : 0);
        double beyondZ = z + (side == 2 ? -0.5 : side == 3 ? 0.5 : 0);
        for (TileTree.Node other : tree.drawn()) {
            int across = other.key.across();
            if (other.key.face() == node.key.face() && Math.floor(beyondX / across) == other.key.x()
                    && Math.floor(beyondZ / across) == other.key.z()) {
                return other;
            }
        }
        return null;
    }

    @Test
    void nothingIsMissingWhileFinerTilesAreAwaited() {
        TileTree tree = new TileTree(0, FAR, node -> { });
        Vector3d eye = EYES[0];
        Detail detail = new Detail(512);
        tree.look(eye, 0, detail, 0);
        assertTrue(tree.drawn().isEmpty(), "nothing there yet");
        for (TileTree.Node node : tree.needed()) {
            node.mesh = () -> { };
        }
        tree.look(eye, 0, detail, 1);
        assertTrue(tree.drawn().size() > 50);
        TileTree.Node missing = tree.drawn().stream().min(Comparator.comparingDouble(node -> node.near)).orElseThrow();
        missing.mesh = null;
        tree.look(eye, 0, detail, 2);
        assertTrue(tree.drawn().contains(missing.parent), "drawn whole");
        assertFalse(tree.drawn().stream().anyMatch(node -> node.parent == missing.parent));
        missing.mesh = () -> { };
        tree.look(eye, 0, detail, 2.1);
        assertTrue(tree.drawn().contains(missing));
        assertEquals(missing.parent.near < 0.9 * detail.range(missing.key.level()) ? 1 : 0, missing.folded(2.1));
        tree.look(eye, 0, detail, 2.6);
        assertTrue(missing.folded(2.6) <= 0.51, "it unfolds");
        assertEquals(0, missing.folded(3.2));
    }

    @Test
    void whatNobodyNeedsIsForgotten() {
        List<TileKey> dropped = new ArrayList<>();
        TileTree tree = new TileTree(0, FAR, node -> dropped.add(node.key));
        settle(tree, EYES[0], new Detail(512), 0);
        TileKey under = new TileKey(0, PlanetFace.E1, 0, 8_000 / 64, 8_000 / 64);
        assertNotNull(tree.find(under));
        int before = tree.count();
        settle(tree, EYES[5], new Detail(512), 10);
        assertNotNull(tree.find(under), "kept for a while");
        settle(tree, EYES[5], new Detail(512), 60);
        assertNull(tree.find(under));
        assertTrue(dropped.contains(under));
        assertEquals(before, tree.count() + dropped.size());
        tree.clear();
        assertEquals(dropped.size(), dropped.stream().distinct().count());
        assertEquals(before, dropped.size());
    }

    @Test
    void knowsHowHighTheGroundIs() {
        TileTree tree = new TileTree(0, FAR, node -> { });
        assertEquals(0, tree.groundNear(EYES[0]));
        settle(tree, EYES[0], new Detail(512), 0);
        for (int level = 8; level >= 0; level--) {
            tree.put(new TileKey(0, PlanetFace.E1, level, 8_000 / 64 >> level, 8_000 / 64 >> level), level(100 + level));
        }
        assertEquals(104, tree.groundNear(EYES[0]));
        assertEquals(0, tree.groundNear(EYES[2]));
    }

    @Test
    void coarseLatticeLiesOnTheParent() {
        TileTree tree = new TileTree(0, FAR, node -> { });
        settle(tree, EYES[0], new Detail(512), 0);
        int checked = 0;
        for (TileTree.Node node : tree.drawn()) {
            if (node.parent == null) {
                continue;
            }
            double close = 0.15 / Math.pow(4, 8 - node.parent.key.level()) + 1e-12;
            for (int k = 0; k < 25; k++) {
                for (int axis = 0; axis < 3; axis++) {
                    double coarse = TileTree.onParent(node.parent.directions, 3, axis, node.key, k);
                    // Every other point is one of the parent's own.
                    boolean own = k % 5 % 2 == 0 && k / 5 % 2 == 0;
                    assertEquals(node.directions[3 * k + axis], coarse, own ? 1e-12 : close);
                }
            }
            checked++;
        }
        assertTrue(checked > 100);
    }

    @Test
    void someDetailIsNeeded() {
        assertThrows(IllegalArgumentException.class, () -> new Detail(200));
    }
}
