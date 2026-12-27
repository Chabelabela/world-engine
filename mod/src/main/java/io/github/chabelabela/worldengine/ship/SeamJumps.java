package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.UnaryOperator;

/**
 * The jumps a ship has made that the physics world may not have heard of yet. Physics runs on its own thread, so what
 * it last told of a ship may be from before a jump; {@link #catchUp} takes that across too, however far it lags.
 */
final class SeamJumps {
    /** A jump the physics world makes after it has done its first {@code after} ticks. */
    private record Jumped(long after, UnaryOperator<ShipMotion> jump) {
    }

    private final Deque<Jumped> jumps = new ArrayDeque<>();

    /** The physics world was told to make {@code jump} of the ship's motion after {@code after} ticks. */
    void add(long after, UnaryOperator<ShipMotion> jump) {
        jumps.add(new Jumped(after, jump));
    }

    /** Where a ship is by now that moved as {@code motion} after the physics world's tick {@code tick}. */
    ShipMotion catchUp(long tick, ShipMotion motion) {
        while (!jumps.isEmpty() && jumps.peek().after < tick) {
            jumps.remove();
        }
        ShipMotion now = motion;
        for (Jumped jumped : jumps) {
            now = jumped.jump.apply(now);
        }
        return now;
    }
}
