package io.github.chabelabela.worldengine.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DaylightTest {
    private static final double RADIUS = 10_000;

    @Test
    void itIsDarkOnlyInThePlanetsShadow() {
        assertEquals(1, Daylight.at(12_000, 0, 0, RADIUS));
        assertEquals(1, Daylight.at(0, 10_100, 0, RADIUS));
        assertEquals(0, Daylight.at(-12_000, 0, 0, RADIUS));
        assertEquals(0, Daylight.at(-60_000, 5_000, 5_000, RADIUS));
        assertEquals(1, Daylight.at(-60_000, 8_000, 8_000, RADIUS));
        assertEquals(0.5, Daylight.at(-3_000, 0, RADIUS, RADIUS), 1e-12);
    }

    @Test
    void theHourFitsTheLight() {
        assertEquals(6_000, Daylight.ticks(1));
        assertEquals(18_000, Daylight.ticks(0));
        long last = Daylight.ticks(0.001);
        for (double light = 0.05; light < 1; light += 0.05) {
            long now = Daylight.ticks(light);
            assertTrue(now < last && now > 11_800 && now < 13_700, light + ": " + now);
            last = now;
        }
    }
}
