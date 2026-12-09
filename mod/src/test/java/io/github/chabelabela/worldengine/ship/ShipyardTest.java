package io.github.chabelabela.worldengine.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.planet.Planets;
import org.junit.jupiter.api.Test;

class ShipyardTest {
    @Test
    void plotsAreLaidOutInRows() {
        assertEquals(20_000_256, Shipyard.anchorX(0));
        assertEquals(256, Shipyard.anchorZ(0));
        assertEquals(20_000_768, Shipyard.anchorX(1));
        assertEquals(20_000_256, Shipyard.anchorX(Shipyard.PLOTS_PER_ROW));
        assertEquals(768, Shipyard.anchorZ(Shipyard.PLOTS_PER_ROW));
        assertThrows(IllegalArgumentException.class, () -> Shipyard.anchorX(-1));
        assertThrows(IllegalArgumentException.class, () -> Shipyard.anchorX(Shipyard.MAX_PLOTS));
    }

    @Test
    void everyAnchorIsInItsOwnPlot() {
        for (int plot : new int[] {0, 1, 1_023, 1_024, 5_000_003, Shipyard.MAX_PLOTS - 1}) {
            int x = Shipyard.anchorX(plot);
            int z = Shipyard.anchorZ(plot);
            assertEquals(plot, Shipyard.plotAt(x, z));
            assertEquals(plot, Shipyard.plotAt(x - 256, z + 255));
            assertTrue(Shipyard.fits(-256, 255));
            assertFalse(Shipyard.fits(256, 0));
            assertFalse(Shipyard.fits(0, -257));
        }
        assertEquals(-1, Shipyard.plotAt(0, 0));
        assertEquals(-1, Shipyard.plotAt(Shipyard.ORIGIN_X + 1_024 * 512, 0));
    }

    @Test
    void theShipyardIsFarFromEveryPlanetAndInsideTheWorldBorder() {
        assertNull(Planets.at(Shipyard.anchorX(0), Shipyard.anchorZ(0)));
        int last = Shipyard.MAX_PLOTS - 1;
        assertTrue(Shipyard.anchorX(last) + 256 < 29_999_984);
        assertTrue(Shipyard.anchorZ(last) + 256 < 29_999_984);
    }
}
