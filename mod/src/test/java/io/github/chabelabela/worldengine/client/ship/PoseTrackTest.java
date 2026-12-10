package io.github.chabelabela.worldengine.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PoseTrackTest {
    private static PoseTrack.Pose at(long tick, double x) {
        return new PoseTrack.Pose(tick, x, 0, 0, 0, 0, 0, 1);
    }

    @Test
    void firstPoseIsDrawnAtOnce() {
        PoseTrack track = new PoseTrack();
        assertNull(track.at(0.5F));
        track.add(at(10, 4));
        assertEquals(4, track.at(0.3F).x());
        assertTrue(track.still());
    }

    @Test
    void framesDrawBetweenTheLastTwoTicks() {
        PoseTrack track = new PoseTrack();
        track.add(at(10, 0));
        track.add(at(11, 2));
        track.tick();
        assertEquals(0, track.at(0).x(), 1e-12);
        assertEquals(1, track.at(0.5F).x(), 1e-12);
        assertEquals(2, track.at(1).x(), 1e-12);
        track.tick();
        assertEquals(2, track.at(0.5F).x(), 1e-12);
        assertTrue(track.still());
    }

    @Test
    void bunchedPosesAreCutBack() {
        PoseTrack track = new PoseTrack();
        track.add(at(1, 0));
        for (int t = 2; t <= 8; t++) {
            track.add(at(t, t));
        }
        track.tick();
        // Seven queued: the oldest five go, and the next of the last two is taken.
        assertEquals(7, track.at(1).x(), 1e-12);
        track.tick();
        assertEquals(8, track.at(1).x(), 1e-12);
    }

    @Test
    void staleAndRepeatedTicksAreIgnored() {
        PoseTrack track = new PoseTrack();
        track.add(at(5, 1));
        track.add(at(5, 9));
        track.add(at(4, 9));
        track.tick();
        assertEquals(1, track.at(1).x(), 1e-12);
        assertTrue(track.still());
    }

    @Test
    void rotationTakesTheShorterArc() {
        double s = Math.sqrt(0.5);
        PoseTrack.Pose a = new PoseTrack.Pose(0, 0, 0, 0, 0, 0, 0, 1);
        // 90 degrees about y, written as -q: the same rotation.
        PoseTrack.Pose b = new PoseTrack.Pose(1, 0, 0, 0, 0, -s, 0, -s);
        double[] mid = PoseTrack.slerp(a, b, 0.5);
        double angle = 2 * Math.acos(Math.abs(mid[3]));
        assertEquals(Math.PI / 4, angle, 1e-9);
    }
}
