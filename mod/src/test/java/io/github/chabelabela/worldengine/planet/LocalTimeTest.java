package io.github.chabelabela.worldengine.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.nativebridge.PlanetKind;
import org.junit.jupiter.api.Test;

class LocalTimeTest {
    private static final int DAY = LocalTime.MINECRAFT_DAY;

    @Test
    void theReferenceMeridianKeepsTheWorldClock() {
        assertEquals(6_000, LocalTime.localTicks(6_000, 0.0, DAY));
        assertEquals(1_234_567, LocalTime.localTicks(1_234_567, 0.0, DAY));
    }

    @Test
    void theSunIsAheadToTheEast() {
        // A quarter turn east sees sunset when the reference meridian sees noon; a quarter turn west, sunrise
        // (counted as the next day's, so local time never runs backwards).
        assertEquals(12_000, LocalTime.localTicks(6_000, Math.PI / 2, DAY));
        assertEquals(24_000, LocalTime.localTicks(6_000, -Math.PI / 2, DAY));
        // Half a turn away it is midnight.
        assertEquals(18_000, LocalTime.localTicks(6_000, Math.PI, DAY));
        assertEquals(18_000, LocalTime.localTicks(6_000, -Math.PI, DAY));
    }

    @Test
    void itNeverRunsBackwards() {
        long previous = LocalTime.localTicks(0, -Math.PI / 2, DAY);
        assertEquals(18_000, previous);
        for (long clock : new long[] {5_999, 6_000, 6_001}) {
            long next = LocalTime.localTicks(clock, -Math.PI / 2, DAY);
            assertTrue(next > previous, clock + ": " + next + " after " + previous);
            previous = next;
        }
    }

    @Test
    void aMoonDayStraddlesWorldDays() {
        assertEquals(23_999, LocalTime.localTicks(8L * DAY - 8, 0.0, 8 * DAY));
        assertEquals(24_001, LocalTime.localTicks(8L * DAY + 8, 0.0, 8 * DAY));
    }

    @Test
    void theDateLineIsOnePlace() {
        for (long clock : new long[] {0, 6_000, 123_456}) {
            assertEquals(LocalTime.localTicks(clock, Math.PI, DAY), LocalTime.localTicks(clock, -Math.PI, DAY));
        }
    }

    @Test
    void aSlowerPlanetKeepsItsOwnDay() {
        // Eight world days make one of its days.
        assertEquals(DAY, LocalTime.localTicks(8 * DAY, 0.0, 8 * DAY));
        assertEquals(750, LocalTime.localTicks(6_000, 0.0, 8 * DAY));
        assertEquals(750 + 6_000, LocalTime.localTicks(6_000, Math.PI / 2, 8 * DAY));
    }

    @Test
    void theFirstMidnightHasAFullMoon() {
        // The moon then stands opposite the sun, so where home is overhead on it, the sun is too.
        assertEquals(6_000, Planets.MOON.localTicks(18_000, 0.0) % DAY);
        assertEquals(18_000, Planets.HOME.localTicks(18_000, 0.0));
    }

    @Test
    void formatsAsAClock() {
        assertEquals("06:00", LocalTime.format(0));
        assertEquals("12:00", LocalTime.format(6_000));
        assertEquals("00:00", LocalTime.format(18_000));
        assertEquals("05:59", LocalTime.format(23_999));
        assertEquals("18:30", LocalTime.format(12_500 + 24_000 * 7));
    }

    @Test
    void aDayMustLastSomeTicks() {
        assertThrows(IllegalArgumentException.class, () -> new PlanetSpec("x", 1L, PlanetKind.BARREN,
                new PlanetLayout(0, 0, 4_096), 0, 0, 9.81));
        assertThrows(IllegalArgumentException.class, () -> new PlanetSpec("x", 1L, PlanetKind.BARREN,
                new PlanetLayout(0, 0, 4_096), 100, 100, 9.81));
    }
}
