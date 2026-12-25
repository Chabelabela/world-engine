package io.github.chabelabela.worldengine.client.far;

import io.github.chabelabela.worldengine.nativebridge.FarColumns;

/**
 * How finely the far terrain is drawn (M4). Something {@code reach} cells away or more is drawn with cells twice as
 * large, so a cell never looks larger than 1 in {@code reach}. Towards the end of its range a tile turns little by
 * little into the coarser one, and has done so by its end: neighbours always fit, and nothing jumps.
 */
public record Detail(double reach) {
    /** Blocks between the farthest corners of a tile twice as coarse as one with cells of 1 block. */
    private static final double ACROSS_PARENT = 2 * FarColumns.TILE * Math.sqrt(2);
    /** How near its end a range counts as ended, so that rounding doesn't matter. */
    private static final double END = 0.995;

    public Detail {
        // With less, a tile could meet one four times as coarse.
        if (!(reach >= 1.2 * ACROSS_PARENT)) {
            throw new IllegalArgumentException("Too coarse: " + reach);
        }
    }

    /** From how many metres on cells of {@code level} are too fine. */
    public double range(int level) {
        return reach * (1 << level);
    }

    /**
     * Where in its range a tile starts to turn into the coarser one, from 0 to 1. A tile is drawn wherever its parent
     * comes within its range, so up to a parent's width beyond, where the parent's neighbours must not have started yet.
     */
    public double morphStart() {
        return Math.max(0.7, (reach + ACROSS_PARENT) / (2 * reach));
    }

    /** Where in its range a tile has turned into the coarser one. */
    public double morphEnd() {
        return END;
    }

    /** How far cells of {@code level} have turned into the next, 0 to 1, {@code distance} metres away. */
    public double morph(int level, double distance) {
        double start = morphStart();
        return Math.clamp((distance / range(level) - start) / (END - start), 0, 1);
    }
}
