package io.github.chabelabela.worldengine.nativebridge;

/** What a ship has to work with in the water, all in its frame, for {@link NativeCore.PhysicsWorld#setShipFittings}. */
public final class ShipFittings {
    /** Most parts a ship may have here; keep equal to {@code we_physics::MAX_SHIP_FITTINGS}. */
    public static final int MOST = 4096;

    private final Records propellers = new Records(6);
    private final Records rudders = new Records(7);
    private final Records ballast = new Records(4);
    private final Records pumps = new Records(4);

    private void requireRoom() {
        if (size() == MOST) {
            throw new IllegalStateException("A ship has at most " + MOST + " fittings");
        }
    }

    /** A propeller at (x, y, z) that pushes the ship by (fx, fy, fz) newtons at a standstill. */
    public ShipFittings propeller(double x, double y, double z, double fx, double fy, double fz) {
        requireRoom();
        propellers.add(x, y, z, fx, fy, fz);
        return this;
    }

    /** A rudder at (x, y, z): a plate of {@code area} m² across the unit vector (nx, ny, nz). */
    public ShipFittings rudder(double x, double y, double z, double nx, double ny, double nz, double area) {
        requireRoom();
        rudders.add(x, y, z, nx, ny, nz, area);
        return this;
    }

    /** {@code mass} kilograms of water in a tank at (x, y, z). */
    public ShipFittings ballast(double x, double y, double z, double mass) {
        requireRoom();
        ballast.add(x, y, z, mass);
        return this;
    }

    /** A pump in the block whose middle is (x, y, z), which empties the spaces beside it by {@code rate} m³/s. */
    public ShipFittings pump(double x, double y, double z, double rate) {
        requireRoom();
        pumps.add(x, y, z, rate);
        return this;
    }

    public int size() {
        return propellers.count() + rudders.count() + ballast.count() + pumps.count();
    }

    /** How many propellers, rudders, tanks and pumps there are. */
    int[] counts() {
        return new int[] {propellers.count(), rudders.count(), ballast.count(), pumps.count()};
    }

    /** All of them, in that order. */
    double[] values() {
        return Records.all(propellers, rudders, ballast, pumps);
    }
}
