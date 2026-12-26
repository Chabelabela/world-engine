package io.github.chabelabela.worldengine.planet;

/** How much things weigh on the planets. */
public final class GroundWeight {
    private GroundWeight() {
    }

    /**
     * What something weighs at the level place ({@code x}, {@code z}), in times of what it weighs at home. Far from all
     * planets' nets, where only tests are, that is its usual weight.
     */
    public static double share(double x, double z) {
        PlanetSpec planet = Planets.around(x, z);
        return planet == null || planet == Planets.HOME ? 1
                : planet.surfaceGravity() / Planets.HOME.surfaceGravity();
    }
}
