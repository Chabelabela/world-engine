package io.github.chabelabela.worldengine.client;

import io.github.chabelabela.worldengine.level.PlanetTerrain;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;

/**
 * What this client sees just after its player has crossed a seam. The land around them is the same as before, but to the
 * game it is another, which it has to be sent and draw anew. It isn't faded in as land is that comes into view.
 */
public final class SeamView {
    /** Land drawn this many milliseconds after a crossing may still be what was in view before it. */
    private static final long REDRAWN_MILLIS = 3_000;

    private static volatile long crossedAt = Long.MIN_VALUE / 2;

    private SeamView() {
    }

    /** This client's player has just been taken over a seam. */
    public static void crossed() {
        crossedAt = Util.getMillis();
    }

    /** The server takes this client's player from (x, z) to somewhere else: if that is in a band, over its seam. */
    public static void teleportedFrom(double x, double z) {
        if (PlanetTerrain.bands().at(Mth.floor(x), Mth.floor(z)) != null) {
            crossed();
        }
    }

    /** True if a part of the land first drawn at {@code millis} is to be seen at once. */
    public static boolean isRedrawn(long millis) {
        return millis >= crossedAt && millis - crossedAt < REDRAWN_MILLIS;
    }
}
