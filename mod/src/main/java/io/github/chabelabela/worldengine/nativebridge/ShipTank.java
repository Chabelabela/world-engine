package io.github.chabelabela.worldengine.nativebridge;

/**
 * A tank that fills block (x, y, z) of a ship: engines and jets with its {@code number} draw from it. It holds {@code
 * amount} of the {@code capacity} kilograms of oxidizer, or else fuel, that fit in.
 */
public record ShipTank(int x, int y, int z, boolean oxidizer, int number, double capacity, double amount) {
}
