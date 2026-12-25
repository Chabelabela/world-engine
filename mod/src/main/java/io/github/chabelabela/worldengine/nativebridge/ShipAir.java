package io.github.chabelabela.worldengine.nativebridge;

/**
 * The air around a ship: its {@code density} in kg/m³, {@code pressure} in Pa and {@code temperature} in K; and how the
 * ship moves through it, in m/s along its own axes.
 */
public record ShipAir(double density, double pressure, double temperature, double vx, double vy, double vz) {
    /** Where there is none. */
    public static final ShipAir NONE = new ShipAir(0, 0, 0, 0, 0, 0);

    /** How fast the ship goes through it, in m/s. */
    public double speed() {
        return Math.sqrt(vx * vx + vy * vy + vz * vz);
    }

    /** How hard it presses against what goes through it, ½ρv², in Pa. */
    public double press() {
        return density / 2 * (vx * vx + vy * vy + vz * vz);
    }
}
