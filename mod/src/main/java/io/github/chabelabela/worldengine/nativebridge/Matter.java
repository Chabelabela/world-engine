package io.github.chabelabela.worldengine.nativebridge;

/**
 * What a ship's block is: its {@code mass} in kg, the {@code limit} of how hot its skin may get, in kelvin, and its {@code
 * strength}: how hard a full block of it may be pulled at, in pascals.
 */
public record Matter(double mass, double limit, double strength) {
    /** What no air burns, and nothing breaks. */
    public static Matter of(double mass) {
        return new Matter(mass, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY);
    }
}
