package io.github.chabelabela.worldengine.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.Planets;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TileKeyTest {
    @Test
    void everyTileHasItsNumber() {
        Set<Long> seen = new HashSet<>();
        for (int body = 0; body < 2; body++) {
            int top = TileKey.top(Planets.ALL.get(body));
            assertEquals(body == 0 ? 8 : 6, top);
            for (PlanetFace face : PlanetFace.values()) {
                for (int level = 0; level <= top; level++) {
                    int last = (1 << top - level) - 1;
                    for (int x : new int[] {0, last / 2, last}) {
                        for (int z : new int[] {0, last / 3, last}) {
                            TileKey key = new TileKey(body, face, level, x, z);
                            assertTrue(key.exists());
                            assertEquals(key, TileKey.unpack(key.pack()));
                            seen.add(key.pack());
                        }
                    }
                }
            }
        }
        assertTrue(seen.size() > 600);
    }

    @Test
    void nonsenseIsNoTile() {
        assertFalse(new TileKey(0, PlanetFace.E0, 8, 1, 0).exists());
        assertFalse(new TileKey(0, PlanetFace.E0, 9, 0, 0).exists());
        assertFalse(new TileKey(1, PlanetFace.E0, 7, 0, 0).exists());
        assertFalse(new TileKey(2, PlanetFace.E0, 0, 0, 0).exists());
        assertNull(TileKey.unpack(-1));
        assertNull(TileKey.unpack(6L << 16));
        assertNull(TileKey.unpack(new TileKey(0, PlanetFace.E1, 3, 1, 1).pack() | 1L << 40));
        assertNull(TileKey.unpack(new TileKey(0, PlanetFace.E1, 3, 1, 1).pack() | 1L << 60));
    }

    @Test
    void quartersCoverTheirParent() {
        TileKey parent = new TileKey(0, PlanetFace.NORTH, 3, 5, 9);
        for (int i = 0; i < 4; i++) {
            TileKey child = parent.child(i);
            assertEquals(parent, child.parent());
            assertEquals(parent.across(), 2 * child.across());
            assertEquals(parent.across() * 5 + (i & 1) * child.across(), child.across() * child.x());
            assertEquals(parent.across() * 9 + (i >> 1) * child.across(), child.across() * child.z());
        }
        assertEquals(5 * 512 + 8 * 7 + 4, parent.blockX(7));
        assertEquals(9 * 512 - 8 + 4, parent.blockZ(-1));
    }
}
