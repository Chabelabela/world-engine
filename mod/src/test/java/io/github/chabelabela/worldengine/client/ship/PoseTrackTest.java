package io.github.chabelabela.worldengine.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.ride.SeamJump;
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

    /** Between two ticks and with poses waiting, a ship that crosses a seam goes on as it did. */
    @Test
    void aJumpTakesEveryPoseAlong() {
        PoseTrack track = new PoseTrack();
        PoseTrack stays = new PoseTrack();
        for (PoseTrack t : new PoseTrack[] {track, stays}) {
            t.add(at(10, 0));
            t.add(at(11, 2));
            t.tick();
            t.add(at(12, 4));
        }
        SeamJump jump = new SeamJump(1, 500, 700);
        track.jump(jump);
        track.add(new PoseTrack.Pose(13, 500, 0, 706, 0, -Math.sqrt(0.5), 0, Math.sqrt(0.5)));
        stays.add(at(13, 6));
        for (int tick = 0; tick < 3; tick++) {
            for (float partial : new float[] {0, 0.4F, 1}) {
                PoseTrack.Pose there = track.at(partial);
                assertEquals(500, there.x(), 1e-9);
                assertEquals(700 + stays.at(partial).x(), there.z(), 1e-9);
                assertEquals(-Math.sqrt(0.5), there.qy(), 1e-9);
                assertEquals(Math.sqrt(0.5), there.qw(), 1e-9);
            }
            track.tick();
            stays.tick();
        }
        PoseTrack still = new PoseTrack();
        still.add(at(1, 3));
        still.jump(jump);
        assertTrue(still.still());
    }

    /** Put somewhere, a ship goes on evenly from there, though the server's next poses come two ticks later. */
    @Test
    void whereItIsPutItGoesOnEvenly() {
        PoseTrack track = new PoseTrack();
        track.add(at(10, 5_000));
        track.tick();
        // 40 m/s along x, and a quarter turn a second about y.
        track.put(new ShipMotion(100, 0, 0, 0, 0, 0, 1, 40, 0, 0, 0, Math.PI / 2, 0), null);
        double last = track.at(1).x();
        double lastTurn = turn(track);
        assertEquals(94, last, 1e-9);
        for (int t = 0; t < 8; t++) {
            if (t >= 2) {
                double angle = Math.PI / 4 * (t - 1) / 20;
                track.add(new PoseTrack.Pose(11 + t, 100 + 2 * (t - 1), 0, 0, 0, Math.sin(angle), 0, Math.cos(angle)));
            }
            track.tick();
            assertEquals(2, track.at(1).x() - last, 1e-9, "tick " + t);
            assertEquals(Math.PI / 40, turn(track) - lastTurn, 1e-9, "tick " + t);
            last = track.at(1).x();
            lastTurn = turn(track);
        }
    }

    /** However late what was drawn was, and however late the next poses come, no tick's way is much longer or shorter. */
    @Test
    void whereverItWasDrawnItGoesOnFromThere() {
        for (int drawn = -4; drawn <= 1; drawn++) {
            for (int late = 0; late <= 3; late++) {
                PoseTrack track = new PoseTrack();
                track.add(at(10, 5_000));
                track.put(new ShipMotion(100, 0, 0, 0, 0, 0, 1, 40, 0, 0, 0, 0, 0), at(0, 100 + 2 * drawn));
                double last = 100 + 2 * drawn;
                for (int t = 0; t < 100; t++) {
                    if (t >= late) {
                        track.add(at(1_000 + t, 100 + 2 * (t - late + 1)));
                    }
                    track.tick();
                    double way = track.at(1).x() - last;
                    assertEquals(2, way, 0.15 * 4, drawn + ", " + late + " ticks late, tick " + t);
                    last = track.at(1).x();
                }
                assertEquals(100 + 2 * (100 - late), last, 4.1, drawn + ", " + late); // at most two wait
            }
        }
    }

    private static double turn(PoseTrack track) {
        PoseTrack.Pose pose = track.at(1);
        return 2 * Math.atan2(pose.qy(), pose.qw());
    }

    /** One that is put to rest doesn't move. */
    @Test
    void whatIsPutToRestStays() {
        PoseTrack track = new PoseTrack();
        track.add(at(10, 5_000));
        track.put(new ShipMotion(100, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0), null);
        for (int t = 0; t < 5; t++) {
            assertEquals(100, track.at(0.5F).x(), 0);
            track.tick();
        }
        assertTrue(track.still());
    }
}
