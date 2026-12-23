package io.github.chabelabela.worldengine.nativebridge;

import java.util.Arrays;

/** What a ship has to work with in the water, all in its frame, for {@link NativeCore.PhysicsWorld#setShipFittings}. */
public final class ShipFittings {
    /** Most parts a ship may have here; keep equal to {@code we_physics::MAX_SHIP_FITTINGS}. */
    public static final int MOST = 4096;

    /** Records of one kind, {@code width} numbers each. */
    private static final class Kind {
        final int width;
        double[] values = new double[0];
        int count;

        Kind(int width) {
            this.width = width;
        }

        void add(double... record) {
            if (record.length != width) {
                throw new IllegalArgumentException(width + " numbers, not " + record.length);
            }
            if (width * (count + 1) > values.length) {
                values = Arrays.copyOf(values, Math.max(4 * width, 2 * values.length));
            }
            System.arraycopy(record, 0, values, width * count++, width);
        }
    }

    private final Kind propellers = new Kind(6);
    private final Kind rudders = new Kind(7);
    private final Kind ballast = new Kind(4);
    private final Kind pumps = new Kind(4);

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
        return propellers.count + rudders.count + ballast.count + pumps.count;
    }

    /** How many propellers, rudders, tanks and pumps there are. */
    int[] counts() {
        return new int[] {propellers.count, rudders.count, ballast.count, pumps.count};
    }

    /** All of them, in that order. */
    double[] values() {
        double[] all = new double[0];
        for (Kind kind : new Kind[] {propellers, rudders, ballast, pumps}) {
            int at = all.length;
            all = Arrays.copyOf(all, at + kind.width * kind.count);
            System.arraycopy(kind.values, 0, all, at, kind.width * kind.count);
        }
        return all;
    }
}
