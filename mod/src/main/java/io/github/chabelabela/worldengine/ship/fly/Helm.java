package io.github.chabelabela.worldengine.ship.fly;

import net.minecraft.core.Direction;

/**
 * How a ship's rudders are set: {@code turn} is 1 hard to the left and -1 hard to the right, {@code lean} 1 to lift the
 * bow and -1 to lower it, for a pilot who looks along {@code forward}.
 */
public record Helm(float turn, float lean, Direction forward) {
    public static final Helm MIDSHIPS = new Helm(0, 0, Direction.NORTH);
    /** Rudders go from the middle to hard over in this many ticks. */
    static final int TICKS = 8;

    /** A tick later, with a pilot who wants {@code turn} and {@code lean} and looks along {@code forward}. */
    Helm towards(int turn, int lean, Direction forward) {
        return new Helm(towards(this.turn, turn), towards(this.lean, lean), forward);
    }

    private static float towards(float from, int to) {
        // In whole steps, so that they end at exactly nothing.
        return Math.round(from * TICKS + Math.clamp(to * TICKS - from * TICKS, -1, 1)) / (float) TICKS;
    }
}
