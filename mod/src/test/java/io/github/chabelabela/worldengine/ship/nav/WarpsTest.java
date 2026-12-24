package io.github.chabelabela.worldengine.ship.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class WarpsTest {
    @Test
    void stepsGoUpAndDownAndStayWithinWhatThereIs() {
        assertEquals(2, Warps.step(1, 1));
        assertEquals(5, Warps.step(1, 2));
        assertEquals(100, Warps.step(50, 1));
        assertEquals(100, Warps.step(100, 3));
        assertEquals(1, Warps.step(1, -1));
        assertEquals(10, Warps.step(25, -1));
        assertEquals(7.4, Warps.step(7.4, 0));
    }

    @Test
    void aWarpBetweenTwoStepsGoesToTheNextOne() {
        assertEquals(10, Warps.step(7.4, 1));
        assertEquals(5, Warps.step(7.4, -1));
        assertEquals(25, Warps.step(10.0000001, 1));
    }
}
