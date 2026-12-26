package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.ship.sync.SpacePayloads;

/**
 * The clock of the ships in orbit, on a client (M3c). There is one for all of them, as they may be seen from each other,
 * and in a hundredth of a second a ship goes metres. It runs by itself, and with each word from the server gets a little
 * nearer to that one's, less {@link PoseTrack#LATE} ticks: so late a ship that isn't in orbit is drawn too.
 */
final class OrbitClock {
    /** So many seconds behind the server's it is. */
    private static final double LATE = PoseTrack.LATE / 20.0;
    /** How much of its difference to the server's it makes up for with each word from there. */
    private static final double SETTLE = 0.1;
    /** So many ticks off, it is set right at once. */
    static final double OFF = 4;

    /** What it should say, as far as known. */
    private double now;
    /** How far ahead of that the time shown still is. */
    private double ahead;
    /** The time shown, at the end of this tick and the one before. */
    private double shown;
    private double before;
    private double warp = 1;
    /** What the server's said last. */
    private double told = Double.NaN;

    /** No ship is in orbit any more, or none yet. */
    void stop() {
        told = Double.NaN;
    }

    /** The server tells what its clock says, with how some ship moves. */
    void tell(SpacePayloads.Orbit word) {
        double time = word.clock().ships() - LATE;
        if (Double.isNaN(told)) {
            set(time);
        } else if (time != told) {
            double late = time - now;
            double shift = word.warp() != warp || Math.abs(late) > OFF * word.warp() / 20 ? late : late * SETTLE;
            now += shift;
            ahead -= shift;
        }
        told = time;
        warp = word.warp();
    }

    /** It says {@code time} from now on. */
    void set(double time) {
        now = time;
        ahead = 0;
        shown = time;
        before = time;
    }

    /** One client tick. */
    void tick() {
        before = shown;
        now += warp / 20;
        ahead *= OrbitTrack.GLIDE;
        shown = now + ahead;
    }

    /** What it says {@code partialTick} of the way through the current tick. */
    double at(float partialTick) {
        return before + (shown - before) * partialTick;
    }
}
