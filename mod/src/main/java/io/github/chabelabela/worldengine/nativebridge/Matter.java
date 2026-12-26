package io.github.chabelabela.worldengine.nativebridge;

/** What a ship's block is: its {@code mass} in kg, and the {@code limit} of how hot its skin may get, in kelvin. */
public record Matter(double mass, double limit) {
    /** What no air burns. */
    public static Matter of(double mass) {
        return new Matter(mass, Double.POSITIVE_INFINITY);
    }
}
