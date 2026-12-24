package io.github.chabelabela.worldengine.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class OrbitReadoutTest {
    @Test
    void heightsAreShownToWithinATwentiethOfAPercent() {
        assertEquals("0 m", OrbitReadout.metres(0.2));
        assertEquals("1,234 m", OrbitReadout.metres(1_234.4));
        assertEquals("-812 m", OrbitReadout.metres(-812));
        assertEquals("9,999 m", OrbitReadout.metres(9_999.4));
        assertEquals("10.00 km", OrbitReadout.metres(9_999.6));
        assertEquals("60.75 km", OrbitReadout.metres(60_750));
        assertEquals("-10.40 km", OrbitReadout.metres(-10_400));
    }

    @Test
    void timesAreShownInMinutesAndHours() {
        assertEquals("0:07", OrbitReadout.time(7.2));
        assertEquals("1:23", OrbitReadout.time(82.9));
        assertEquals("1:02:03", OrbitReadout.time(3_723));
        assertEquals("-", OrbitReadout.time(Double.POSITIVE_INFINITY));
        assertEquals("-", OrbitReadout.time(Double.NaN));
    }
}
