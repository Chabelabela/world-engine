package io.github.chabelabela.worldengine.client.air;

import io.github.chabelabela.worldengine.level.Outside;
import io.github.chabelabela.worldengine.nativebridge.NativeFar;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Where a planet's clouds are (M4): a layer of cells on the sphere, {@link #CELLS} along each face's edge, that drifts
 * eastwards. Over a cell there is a cloud as many metres thick as {@link #thick} makes of a number that changes with
 * time ({@link NativeFar#clouds}). The shader {@code core/clouds} does the same.
 */
final class Clouds {
    static final int CELLS = NativeFar.CLOUD_CELLS;
    /** Metres above the sea of the clouds' lower side. */
    static final double BASE = Outside.CLOUDS_FROM;
    /** Clouds are so many metres thick, or up to {@link #STEPS} times that. */
    static final int STEPS = 4;
    static final double STEP = (Outside.CLOUDS_TO - Outside.CLOUDS_FROM) / STEPS;
    /** Ticks between the moments that clouds are worked out for. */
    static final long MOMENT = 600;
    /** Metres a second they drift on the equator. */
    private static final double WIND = 1.2;
    /** How much thicker, from 0 to 1, a cloud must be for one more step. */
    private static final double PER_STEP = 0.1;
    /** The part of that in which it grows. */
    private static final double GROWS = 0.3;

    /** Outwards, eastwards and southwards on each face, as {@code we_frames::Face} has them. */
    private static final double[][][] FACES = {
        {{1, 0, 0}, {0, 0, -1}, {0, -1, 0}},
        {{0, 0, -1}, {-1, 0, 0}, {0, -1, 0}},
        {{-1, 0, 0}, {0, 0, 1}, {0, -1, 0}},
        {{0, 0, 1}, {1, 0, 0}, {0, -1, 0}},
        {{0, 1, 0}, {-1, 0, 0}, {0, 0, -1}},
        {{0, -1, 0}, {-1, 0, 0}, {0, 0, 1}},
    };

    private Clouds() {
    }

    /** A cell on a face. */
    record Cell(int face, int x, int z) {
    }

    /** How dense the air must be for a cloud, from 0 to 1: the more it rains, the less. */
    static double needed(double rain) {
        return 0.5 - 0.3 * rain;
    }

    /** Metres of cloud where the air is {@code density} dense, from 0 to 1, up to {@code steps} steps of them. */
    static double thick(double density, double needed, int steps) {
        double over = (density - needed) / PER_STEP;
        if (over <= 0) {
            return 0;
        }
        double whole = Math.floor(over);
        double grown = Math.clamp((over - whole) / GROWS, 0, 1);
        return STEP * Math.min(whole + grown * grown * (3 - 2 * grown), steps);
    }

    /** How far the clouds of a planet with {@code radius} have drifted about its axis after {@code ticks}, in radians. */
    static double drifted(double ticks, double radius) {
        return ticks / 20 * WIND / radius % (2 * Math.PI);
    }

    /** The cell in a direction from the planet's middle, along the clouds' axes. */
    static Cell cell(Vector3dc direction) {
        double x = Math.abs(direction.x());
        double y = Math.abs(direction.y());
        double z = Math.abs(direction.z());
        int face;
        if (x >= y && x >= z) {
            face = direction.x() > 0 ? 0 : 2;
        } else if (y >= z) {
            face = direction.y() > 0 ? 4 : 5;
        } else {
            face = direction.z() < 0 ? 1 : 3;
        }
        double out = dot(FACES[face][0], direction);
        return new Cell(face, along(dot(FACES[face][1], direction) / out), along(dot(FACES[face][2], direction) / out));
    }

    private static int along(double tangent) {
        return Math.clamp((int) Math.floor((Math.atan(tangent) / (Math.PI / 4) + 1) / 2 * CELLS), 0, CELLS - 1);
    }

    private static double dot(double[] a, Vector3dc b) {
        return a[0] * b.x() + a[1] * b.y() + a[2] * b.z();
    }

    /** Turns a place along the planet's own axes into the clouds' that have {@code drifted}. */
    static Vector3d toClouds(Vector3dc place, double drifted) {
        return new Vector3d(place).rotateY(-drifted);
    }
}
