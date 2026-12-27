package io.github.chabelabela.worldengine.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class SpeedGaugeTest {
    private final PoseTrack track = new PoseTrack();
    private final SpeedGauge gauge = new SpeedGauge();
    private long sent;

    /** A client tick in which {@code count} poses come of a ship that goes 1 m a tick. */
    private void tick(int count) {
        for (int i = 0; i < count; i++) {
            sent++;
            track.add(new PoseTrack.Pose(sent, sent, 0, 0, 0, 0, 0, 1));
        }
        double before = track.at(1).x();
        track.tick();
        gauge.went(new Vec3(track.at(1).x() - before, 0, 0), track.paces());
    }

    @Test
    void anUnevenLineDoesNotChangeTheSpeed() {
        tick(1);
        for (int t = 0; t < 40; t++) {
            tick(1);
        }
        assertEquals(20, gauge.even().x, 0.01);
        // Nothing for a while, then all at once, and so on.
        int[] come = {0, 0, 3, 1, 0, 2, 0, 0, 0, 4, 1, 1, 0, 2, 2, 0, 0, 1, 3, 0};
        for (int round = 0; round < 5; round++) {
            for (int count : come) {
                tick(count);
                assertEquals(20, gauge.even().x, 0.01, "evened out");
                assertEquals(20, gauge.now().x, 0.01, "as of now");
            }
        }
    }

    @Test
    void whatStopsIsSeenToStop() {
        for (int t = 0; t < 40; t++) {
            tick(1);
        }
        // A ship at rest gets no more poses.
        for (int t = 0; t < 40; t++) {
            tick(0);
        }
        assertTrue(gauge.even().length() < 0.01 && gauge.now().length() < 0.01, "at rest: " + gauge.even());
        // It took off some time after its last pose, which says nothing of how fast it is.
        sent += 100;
        tick(1);
        for (int t = 0; t < 40; t++) {
            tick(1);
        }
        assertEquals(20, gauge.even().x, 0.01);
    }

    @Test
    void speedingUpIsNotFarBehind() {
        double speed = 0;
        for (int t = 0; t < 60; t++) {
            speed += 1.5; // 3 g
            gauge.went(new Vec3(speed / 20, 0, 0), 1);
        }
        assertEquals(speed, gauge.now().x, 1.6);
        assertTrue(gauge.even().x < speed - 4, "evened out, it is late: " + gauge.even().x);
    }
}
