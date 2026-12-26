package io.github.chabelabela.worldengine.nativebridge;

/**
 * How hot a ship's skin is: its {@code hottest} patch in kelvin; its {@code strain}, how close the worst patch is to what it
 * stands, 1 where it begins to burn away; how warm the {@code air} gets that the ship stops, in kelvin; and how many blocks
 * have {@code burnt} through that nobody took yet ({@link NativeCore.PhysicsWorld#takeBurnt}).
 */
public record SkinHeat(double hottest, double strain, double air, int burnt) {
    /** All that is worth telling of most ships. */
    public static final SkinHeat COLD = new SkinHeat(0, 0, 0, 0);
}
