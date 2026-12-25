package io.github.chabelabela.worldengine.level;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class OutsideTest {
    @Test
    void theWeatherEndsAboveTheClouds() {
        assertEquals(1, Outside.weatherAt(-70));
        assertEquals(1, Outside.weatherAt(Outside.CLOUDS_FROM));
        assertEquals(0.5, Outside.weatherAt((Outside.CLOUDS_FROM + Outside.CLOUDS_TO) / 2), 1e-12);
        assertEquals(0, Outside.weatherAt(Outside.CLOUDS_TO));
        double before = 1;
        for (double altitude = 0; altitude < 900; altitude++) {
            double now = Outside.weatherAt(altitude);
            assertTrue(now <= before);
            before = now;
        }
    }
}
