package io.github.chabelabela.worldengine.nativebridge;

/**
 * How a ship lies in the water, after a step.
 *
 * @param surface how high the world's water stands where the ship's middle is; negative infinity if there is none
 *     around it
 * @param displaced the water it displaces, in m³
 * @param capacity what it would displace if it were all under water and dry inside, in m³; 0 until it first met water
 * @param aboard the water inside it, in m³, without what is in its tanks
 * @param pumped what its pumps throw out of its spaces, in m³/s
 */
public record Afloat(double surface, double displaced, double capacity, double aboard, double pumped) {
    public static final Afloat NOT = new Afloat(Double.NEGATIVE_INFINITY, 0, 0, 0, 0);

    /** True if part of the ship is under water. */
    public boolean inWater() {
        return displaced > 0;
    }
}
