package io.github.chabelabela.worldengine.ship.fly;

import io.github.chabelabela.worldengine.nativebridge.Afloat;
import net.minecraft.util.Mth;

/** Holds a ship that is wholly under water at the depth it is left at, by the water in its ballast tanks. */
final class DepthHold {
    private static final double WATER = 1000;
    /** Of all it could displace, a ship under water displaces this share or more. */
    static final double UNDER = 0.98;
    /**
     * It comes back to its depth in about this many seconds and takes on the speed for that in about this many, but no
     * faster than {@link #FASTEST} m/s, and than its pumps can stop it again.
     */
    private static final double BACK = 4;
    private static final double CATCH_UP = 2;
    private static final double FASTEST = 1.5;
    /** Of what its pumps could just do, this much is asked of them. */
    private static final double SPARE = 0.7;
    /** Water that moves along with the ship, for each kg that it displaces. */
    private static final double ALONG = 0.6;
    /** This near its depth, in blocks and in m/s, it just gets the ballast that keeps it there, and comes to rest. */
    private static final double NEAR = 0.05;
    private static final double SLOW = 0.01;
    /** And then, less than this doesn't matter, in kg. */
    private static final double ENOUGH = 1;

    /** The height its middle is held at, or NaN. */
    private double height = Double.NaN;

    void letGo() {
        height = Double.NaN;
    }

    /**
     * The ballast a ship of {@code mass} kg should have, with {@code ballast} kg in its tanks and pumps that move
     * {@code rate} kg/s, whose middle is at {@code y} and moves up at {@code vy} m/s. What it has, if it isn't under
     * water.
     */
    double ballast(double y, double vy, double mass, double ballast, double rate, Afloat afloat, double gravity) {
        if (afloat.capacity() <= 0 || afloat.displaced() < UNDER * afloat.capacity() || gravity <= 0 || rate <= 0) {
            letGo();
            return ballast;
        }
        double lifts = afloat.displaced() * WATER;
        double weighs = mass + afloat.aboard() * WATER;
        double moves = weighs + ballast + ALONG * lifts;
        // How fast the pumps change the ship's acceleration, in m/s³. To stop from speed v, they first build up a push
        // and then take it away again, which takes 2 √(v / jerk) seconds and v √(v / jerk) blocks.
        double jerk = rate * gravity / moves;
        if (Double.isNaN(height)) {
            height = y + vy * Math.sqrt(Math.abs(vy) / jerk);
        }
        double off = height - y;
        if (Math.abs(off) < NEAR && Math.abs(vy) < SLOW) {
            return Math.abs(lifts - weighs - ballast) < ENOUGH ? ballast : lifts - weighs;
        }
        double fastest = Math.min(FASTEST, SPARE * Math.cbrt(off * off * jerk));
        double speed = Mth.clamp(off / BACK, -fastest, fastest);
        double hardest = SPARE * Math.sqrt(2 * jerk * Math.abs(speed - vy));
        double push = moves * Mth.clamp((speed - vy) / CATCH_UP, -hardest, hardest);
        return lifts - weighs - push / gravity;
    }
}
