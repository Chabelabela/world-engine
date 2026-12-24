package io.github.chabelabela.worldengine.nativebridge;

/**
 * The path something coasts on: one over its semi-major axis (1/m, negative on an escape), its eccentricity, its lowest
 * and highest distance from the body's centre (m, the second infinite on an escape), the seconds a turn takes, and those
 * until it is lowest and highest (infinite if that never happens). ({@code nx}, {@code ny}, {@code nz}) is the unit
 * normal of its plane, and ({@code px}, {@code py}, {@code pz}) the unit vector towards where it is lowest.
 */
public record Conic(double inverseAxis, double eccentricity, double periapsis, double apoapsis, double period,
        double untilPeriapsis, double untilApoapsis, double nx, double ny, double nz, double px, double py, double pz) {
    static final int LENGTH = 13;

    static Conic fromArray(double[] a) {
        return new Conic(a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7], a[8], a[9], a[10], a[11], a[12]);
    }
}
