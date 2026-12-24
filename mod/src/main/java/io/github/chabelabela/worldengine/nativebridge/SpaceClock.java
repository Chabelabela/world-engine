package io.github.chabelabela.worldengine.nativebridge;

/**
 * The two clocks, in seconds: {@code ships} counts how long ships have flown; {@code planets}, Minecraft's day clock,
 * turns the planets and moves the moon. {@code pace} is how fast the second runs against the first: 1 as a rule, 0
 * while the day stands still.
 */
public record SpaceClock(double ships, double planets, double pace) {
    public static final SpaceClock START = new SpaceClock(0, 0, 1);

    /** {@code seconds} of the ships' clock later, if nobody touches the other. */
    public SpaceClock after(double seconds) {
        return new SpaceClock(ships + seconds, planets + pace * seconds, pace);
    }

    double[] toArray() {
        return new double[] {ships, planets, pace};
    }
}
