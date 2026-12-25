package io.github.chabelabela.worldengine.client;

import net.minecraft.util.Util;

/** The time by which things fade in and out on this client, whether the game is paused or not. */
public final class Clock {
    /** For recordings, whose frames take longer to make than to show: the time of the next frame, or not a number. */
    public static double recorded = Double.NaN;

    private Clock() {
    }

    /** Seconds since some time. */
    public static double seconds() {
        return Double.isNaN(recorded) ? Util.getNanos() / 1.0e9 : recorded;
    }
}
