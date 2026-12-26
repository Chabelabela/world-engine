package io.github.chabelabela.worldengine.nativebridge;

/**
 * What a ship had to take in its last tick: the {@code strain} on its weakest joint or wall, as a share of what that holds,
 * but for knocks; the hardest {@code jolt} aboard, how much faster or slower the ship got within a moment, in m/s; and how
 * many blocks and joints are {@code broken} that nobody took yet ({@link NativeCore.PhysicsWorld#takeDamage}).
 */
public record ShipStress(double strain, double jolt, int broken) {
    public static final ShipStress NONE = new ShipStress(0, 0, 0);
}
