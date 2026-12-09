package io.github.chabelabela.worldengine.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FloodFillTest {
    @Test
    void findsBlocksJoinedByFacesOnly() {
        // A 3x1x3 slab, and a block touching it only at an edge, which is left out.
        Set<FloodFill.Pos> solid = new HashSet<>();
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                solid.add(new FloodFill.Pos(x, 0, z));
            }
        }
        solid.add(new FloodFill.Pos(3, 1, 0));
        FloodFill.Result r = FloodFill.fill(1, 0, 1, (x, y, z) -> solid.contains(new FloodFill.Pos(x, y, z)), 100);
        assertEquals(9, r.blocks().size());
        assertEquals(new FloodFill.Pos(1, 0, 1), r.blocks().get(0));
        assertFalse(r.tooMany());
        assertFalse(r.blocks().contains(new FloodFill.Pos(3, 1, 0)));
    }

    @Test
    void stopsPastTheLimit() {
        FloodFill.Result r = FloodFill.fill(0, 0, 0, (x, y, z) -> y == 0, 50);
        assertTrue(r.tooMany());
        assertEquals(51, r.blocks().size());
    }

    @Test
    void aRejectedStartFindsNothing() {
        FloodFill.Result r = FloodFill.fill(0, 0, 0, (x, y, z) -> false, 50);
        assertTrue(r.blocks().isEmpty());
        assertFalse(r.tooMany());
    }
}
