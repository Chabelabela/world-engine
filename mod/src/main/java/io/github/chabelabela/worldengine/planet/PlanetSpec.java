package io.github.chabelabela.worldengine.planet;

import io.github.chabelabela.worldengine.nativebridge.PlanetKind;
import java.util.Objects;

/**
 * Everything the mod needs to know about one planet: its name (as in {@code we-orbit}), how its terrain seed
 * derives from the world seed, its kind, where its faces sit in the level, how many ticks one of its days lasts, how
 * many of them had passed at its reference meridian when the world's clock was at 0, and its surface gravity in m/s².
 */
public record PlanetSpec(String name, long seedSalt, PlanetKind kind, PlanetLayout layout, int dayTicks,
        int dayOffset, double surfaceGravity) {
    /** Up to where there is air, and by how much one has to climb for e times less of it, in metres (we-sim). */
    private static final double TOP_OF_AIR = 2_400;
    private static final double SCALE_HEIGHT = 298;

    public PlanetSpec {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(layout, "layout");
        if (dayTicks <= 0) {
            throw new IllegalArgumentException("dayTicks must be positive: " + dayTicks);
        }
        if (dayOffset < 0 || dayOffset >= dayTicks) {
            throw new IllegalArgumentException("dayOffset must be within a day: " + dayOffset);
        }
        if (!(surfaceGravity > 0 && Double.isFinite(surfaceGravity))) {
            throw new IllegalArgumentException("surfaceGravity must be positive: " + surfaceGravity);
        }
    }

    /**
     * Metres from the planet's centre to its datum (sea level). The equal-angle projection makes one block one metre
     * along the equator, so the four equatorial faces span 2πR.
     */
    public double radius() {
        return 2.0 * cells() / Math.PI;
    }

    /**
     * Gravity in m/s² at {@code altitude} metres above the datum: {@code g·(R/(R+h))²} (ROADMAP §4.3). Depths below
     * half the radius count as half the radius.
     */
    public double gravityAt(double altitude) {
        double r = radius();
        double f = r / (r + Math.max(altitude, -r / 2));
        return surfaceGravity * f * f;
    }

    /** The local time at {@code longitude} when the world's day clock reads {@code clockTicks}: see {@link LocalTime}. */
    public long localTicks(long clockTicks, double longitude) {
        return LocalTime.localTicks(clockTicks + dayOffset, longitude, dayTicks);
    }

    /** Whether there is air round it. Without, its sky is black by day too, and it has no weather. */
    public boolean hasAir() {
        return kind == PlanetKind.TERRESTRIAL;
    }

    /**
     * The air's pressure at {@code altitude} metres above the datum, as a share of that at the datum. The core has it by
     * layers; this is for what is only seen.
     */
    public double airAt(double altitude) {
        return !hasAir() || altitude > TOP_OF_AIR ? 0 : Math.exp(-Math.max(0, altitude) / SCALE_HEIGHT);
    }

    /** Blocks per face edge. */
    public int cells() {
        return layout.cells();
    }

    /** This planet's terrain seed in a world with seed {@code worldSeed}. */
    public long seed(long worldSeed) {
        return mix64(worldSeed ^ seedSalt);
    }

    /** Block x of the centre of face E1, where searches for a spawn point start. */
    public int centreX() {
        return layout.faceOriginX(PlanetFace.E1) + cells() / 2;
    }

    /** Block z of the centre of face E1. */
    public int centreZ() {
        return layout.faceOriginZ(PlanetFace.E1) + cells() / 2;
    }

    /** SplitMix64's finalizer: a bijection, so distinct salts give distinct seeds. */
    static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
