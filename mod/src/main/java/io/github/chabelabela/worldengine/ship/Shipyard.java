package io.github.chabelabela.worldengine.ship;

/**
 * Where ships keep their blocks (ADR 0001): one {@link #PLOT_SIZE} by {@link #PLOT_SIZE} plot per ship, in rows of
 * {@link #PLOTS_PER_ROW} plots from ({@link #ORIGIN_X}, {@link #ORIGIN_Z}), far from every planet, where the universe
 * level is empty. A ship's blocks keep their layout around its anchor: the plot's centre column, at the height its
 * Ship Core was built at.
 */
public final class Shipyard {
    /** The west edge of plot 0. */
    public static final int ORIGIN_X = 20_000_000;
    /** The north edge of plot 0. */
    public static final int ORIGIN_Z = 0;
    public static final int PLOT_SIZE = 512;
    public static final int PLOTS_PER_ROW = 1_024;
    /** Rows stop well inside the world border (30 million blocks). */
    public static final int MAX_PLOTS = PLOTS_PER_ROW * 50_000;

    private Shipyard() {
    }

    /** Block x of plot {@code plot}'s anchor column. */
    public static int anchorX(int plot) {
        check(plot);
        return ORIGIN_X + PLOT_SIZE * (plot % PLOTS_PER_ROW) + PLOT_SIZE / 2;
    }

    /** Block z of plot {@code plot}'s anchor column. */
    public static int anchorZ(int plot) {
        check(plot);
        return ORIGIN_Z + PLOT_SIZE * (plot / PLOTS_PER_ROW) + PLOT_SIZE / 2;
    }

    /** True if the column {@code dx}, {@code dz} blocks from a plot's anchor lies inside the plot. */
    public static boolean fits(int dx, int dz) {
        int half = PLOT_SIZE / 2;
        return dx >= -half && dx < half && dz >= -half && dz < half;
    }

    /** The plot holding block column ({@code x}, {@code z}), or -1 outside the shipyard. */
    public static int plotAt(int x, int z) {
        if (x < ORIGIN_X || z < ORIGIN_Z) {
            return -1;
        }
        long column = ((long) x - ORIGIN_X) / PLOT_SIZE;
        long row = ((long) z - ORIGIN_Z) / PLOT_SIZE;
        if (column >= PLOTS_PER_ROW) {
            return -1;
        }
        long plot = row * PLOTS_PER_ROW + column;
        return plot < MAX_PLOTS ? (int) plot : -1;
    }

    private static void check(int plot) {
        if (plot < 0 || plot >= MAX_PLOTS) {
            throw new IllegalArgumentException("No plot " + plot);
        }
    }
}
