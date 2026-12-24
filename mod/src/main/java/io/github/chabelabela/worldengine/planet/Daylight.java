package io.github.chabelabela.worldengine.planet;

/** Whether the sun shines on something in space, and what time of day that is for the blocks there (M3c). */
public final class Daylight {
    /** The metres over which a planet's shadow fades. */
    private static final double FADES = 400;
    private static final long NOON = 6_000;
    private static final long MIDNIGHT = 18_000;
    /** The evening's hours: from when on it gets darker, and when it is as dark as it gets. */
    private static final double DUSK = 11_867;
    private static final double DARK = 13_670;

    private Daylight() {
    }

    /**
     * How much of the sun something sees at (x, y, z) about the centre of a planet with {@code radius}: 1 in full
     * sunlight, 0 in the planet's shadow. The sun is far away, along +x.
     */
    public static double at(double x, double y, double z, double radius) {
        if (x >= 0) {
            return 1;
        }
        double t = Math.clamp((Math.sqrt(y * y + z * z) - radius) / FADES + 0.5, 0, 1);
        return t * t * (3 - 2 * t);
    }

    /** The time of day, in ticks, at which there is as much light on the ground as {@code daylight} says. */
    public static long ticks(double daylight) {
        return daylight >= 1 ? NOON : daylight <= 0 ? MIDNIGHT : Math.round(DARK + (DUSK - DARK) * daylight);
    }
}
