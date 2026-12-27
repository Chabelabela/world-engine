package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.ship.ride.ShipJump;
import net.minecraft.world.phys.Vec3;

/**
 * How fast a ship goes, from the places it is drawn at. On an uneven line it stands still for some ticks and then makes
 * up for them, so what counts is how many of the server's ticks lie between two places.
 */
final class SpeedGauge {
    /** The part of a new speed that counts at once: a ship jerks a little. */
    private static final double PART = 0.25;
    /** For so many ticks without a new place it is taken to go on; from then on it is at rest. */
    private static final int PATIENCE = 5;

    private Vec3 even = Vec3.ZERO;
    /** {@link #even}, evened out once more: as far behind it as that is behind the truth. */
    private Vec3 behind = Vec3.ZERO;
    private int waits;

    /** It was moved {@code way} in this tick, which took it {@code ticks} on the server; 0 if there was nothing new. */
    void went(Vec3 way, int ticks) {
        waits = ticks > 0 ? 0 : waits + 1;
        if (ticks <= 0 && waits <= PATIENCE) {
            return;
        }
        double part = 1 - Math.pow(1 - PART, Math.max(1, ticks));
        even = even.lerp(ticks <= 0 ? Vec3.ZERO : way.scale(20.0 / ticks), part);
        behind = behind.lerp(even, part);
    }

    void set(Vec3 speed) {
        even = speed;
        behind = speed;
        waits = 0;
    }

    void set(SpeedGauge other) {
        even = other.even;
        behind = other.behind;
        waits = other.waits;
    }

    void jump(ShipJump jump) {
        even = jump.turn(even);
        behind = jump.turn(behind);
    }

    /** In m/s, evened out. */
    Vec3 even() {
        return even;
    }

    /** As {@link #even()}, but not late while the ship speeds up or falls; a little less even for that. */
    Vec3 now() {
        return even.scale(2).subtract(behind);
    }
}
