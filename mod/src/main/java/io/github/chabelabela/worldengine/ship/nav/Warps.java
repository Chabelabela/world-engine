package io.github.chabelabela.worldengine.ship.nav;

import java.util.List;

/** The steps in which pilots warp time (M3d). */
public final class Warps {
    public static final List<Integer> STEPS = List.of(1, 2, 5, 10, 25, 50, 100);

    private Warps() {
    }

    /** {@code steps} steps on from {@code from}, which may lie between two; down if negative. */
    public static double step(double from, int steps) {
        double now = from;
        for (int i = 0; i < Math.abs(steps); i++) {
            double last = now;
            now = steps > 0 ? STEPS.stream().filter(s -> s > last + 0.01).findFirst().orElse(STEPS.getLast())
                    : STEPS.reversed().stream().filter(s -> s < last - 0.01).findFirst().orElse(STEPS.getFirst());
        }
        return now;
    }
}
