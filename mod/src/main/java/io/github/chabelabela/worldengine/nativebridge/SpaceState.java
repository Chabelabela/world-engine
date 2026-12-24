package io.github.chabelabela.worldengine.nativebridge;

/** A place (m) and velocity (m/s) about a body's centre, along axes that don't turn: +X to the sun, +Y north. */
public record SpaceState(double x, double y, double z, double vx, double vy, double vz) {
    /** Metres from the body's centre. */
    public double distance() {
        return Math.sqrt(x * x + y * y + z * z);
    }

    /** Metres per second. */
    public double speed() {
        return Math.sqrt(vx * vx + vy * vy + vz * vz);
    }

    /** Its place and velocity about what {@code other} is about, if this is about {@code other}. */
    public SpaceState plus(SpaceState other) {
        return new SpaceState(x + other.x, y + other.y, z + other.z, vx + other.vx, vy + other.vy, vz + other.vz);
    }

    double[] toArray() {
        return new double[] {x, y, z, vx, vy, vz};
    }

    static SpaceState fromArray(double[] a) {
        return new SpaceState(a[0], a[1], a[2], a[3], a[4], a[5]);
    }
}
