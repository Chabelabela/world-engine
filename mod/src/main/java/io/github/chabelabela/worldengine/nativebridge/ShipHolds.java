package io.github.chabelabela.worldengine.nativebridge;

import java.util.Arrays;

/**
 * The spaces inside a ship, where its hull keeps the sea out, and the water in them. Spaces are boxes in the ship's
 * frame. Immutable.
 */
public final class ShipHolds {
    /** A ship that hasn't met water, or has no inside. */
    public static final ShipHolds NONE = new ShipHolds(0, new double[0], null, new double[0]);

    private final int hull;
    private final double[] boxes;
    private final double[] levels;
    private final double[] water;

    /**
     * @param hull a number of its own for each list of spaces
     * @param boxes six numbers for each space: its lowest corner, then its highest
     * @param levels how high water stands in each, above its middle along the world's vertical; null if all are dry
     * @param water the water aboard, four numbers each: a place, then m³
     */
    public ShipHolds(int hull, double[] boxes, double[] levels, double[] water) {
        if (boxes.length % 6 != 0 || levels != null && 6 * levels.length != boxes.length || water.length % 4 != 0) {
            throw new IllegalArgumentException("Spaces are six numbers each, with a level, and water four");
        }
        this.hull = hull;
        this.boxes = boxes;
        this.levels = levels;
        this.water = water;
    }

    /** The number of the list of spaces: with the same number, the spaces are the same. */
    public int hull() {
        return hull;
    }

    public int size() {
        return boxes.length / 6;
    }

    /** Coordinate {@code i} of the lowest (0 to 2) and highest (3 to 5) corner of space {@code space}. */
    public double box(int space, int i) {
        return boxes[6 * space + i];
    }

    /** The space that a place in the ship is in, or -1. */
    public int at(double x, double y, double z) {
        for (int o = 0; o < boxes.length; o += 6) {
            if (x >= boxes[o] && x <= boxes[o + 3] && y >= boxes[o + 1] && y <= boxes[o + 4] && z >= boxes[o + 2]
                    && z <= boxes[o + 5]) {
                return o / 6;
            }
        }
        return -1;
    }

    /**
     * How high water stands in space {@code space}, above its middle along the world's vertical: negative infinity if
     * it is dry, infinity if it is full.
     */
    public double level(int space) {
        return levels == null ? Double.NEGATIVE_INFINITY : levels[space];
    }

    /** True if no space has any water. */
    public boolean isDry() {
        return levels == null;
    }

    /** All that {@link #level} tells, or null if all is dry. */
    public double[] levels() {
        return levels == null ? null : levels.clone();
    }

    /** All that {@link #box} tells. */
    public double[] boxes() {
        return boxes.clone();
    }

    /** The water aboard, four numbers each: a place in the ship, then m³. */
    public double[] water() {
        return water.clone();
    }

    /** The same spaces with other levels. */
    public ShipHolds with(double[] levels, double[] water) {
        return new ShipHolds(hull, boxes, levels, water);
    }

    @Override
    public String toString() {
        return "ShipHolds[hull " + hull + ", " + size() + " spaces, levels " + Arrays.toString(levels) + "]";
    }
}
