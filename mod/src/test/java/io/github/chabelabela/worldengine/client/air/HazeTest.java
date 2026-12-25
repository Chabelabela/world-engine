package io.github.chabelabela.worldengine.client.air;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.client.air.Air.Weather;
import io.github.chabelabela.worldengine.client.air.Haze.Fog;
import io.github.chabelabela.worldengine.planet.Planets;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class HazeTest {
    private static final Air AIR = Air.of(Planets.HOME);
    private static final Vector3d[] COLORS = {new Vector3d(0.15, 0.15, 0.15), new Vector3d(0.35, 0.5, 0.2),
        new Vector3d(0.15, 0.3, 0.55), new Vector3d(0.85, 0.8, 0.6)};

    private static Vector3d eye(double altitude) {
        return new Vector3d(0, AIR.radius() + altitude, 0);
    }

    /** Where the chunks end, blocks look like the far ground, whatever they are made of. */
    @Test
    void blocksAndFarGroundLookAlikeAtTheEdge() {
        for (double altitude : new double[] {5, 100, 500}) {
            for (double sun : new double[] {70, 20, 2, -10}) {
                for (Weather weather : new Weather[] {Weather.CLEAR, new Weather(1, 1, 0)}) {
                    Vector3d ahead = new Vector3d(Math.cos(0.6), 0, Math.sin(0.6));
                    Fog fog = Haze.fog(AIR, eye(altitude), ahead, AirTest.sun(sun), weather, altitude, 192, true);
                    Vector3d way = new Vector3d(ahead).mul(192).add(0, Math.min(15 - altitude, 0), 0);
                    double distance = way.length();
                    double share = distance / fog.end();
                    for (Vector3d color : COLORS) {
                        Vector3d far = AIR.look(eye(altitude), new Vector3d(way).normalize(), distance,
                                AirTest.sun(sun), weather).ground(color);
                        Vector3d near = new Vector3d(color).mul(1 - share).add(new Vector3d(fog.color()).mul(share));
                        assertTrue(far.distance(near) < 0.075, "at " + altitude + ", sun " + sun + ", " + weather
                                + ": " + far + " and " + near);
                    }
                }
            }
        }
    }

    @Test
    void inSpaceThereIsHardlyAny() {
        Fog fog = Haze.fog(AIR, eye(5_000), new Vector3d(1, 0, 0), AirTest.sun(40), Weather.CLEAR, 5_000, 192, true);
        assertTrue(fog.end() > 20_000, "ends at " + fog.end());
    }

    /** Without far terrain the chunks fade into the sky at the horizon. */
    @Test
    void withoutFarGroundItHasTheColourOfTheHorizon() {
        Vector3d ahead = new Vector3d(0, -0.8, 0.6);
        Fog fog = Haze.fog(AIR, eye(10), ahead, AirTest.sun(50), Weather.CLEAR, 10, 192, false);
        Vector3d sky = AIR.look(eye(10), new Vector3d(0, -0.0437, 1).normalize(), 1.0e9, AirTest.sun(50), Weather.CLEAR).sky();
        assertEquals(0, new Vector3d(fog.color()).distance(sky), 0.01);
        assertTrue(fog.color().z > 0.85, "pale blue: " + fog.color());
    }

    /** Looking straight up or down there is no way ahead. */
    @Test
    void itIsThereWhereverOneLooks() {
        for (int y = -1; y <= 1; y += 2) {
            Fog fog = Haze.fog(AIR, eye(10), new Vector3d(0, y, 0), AirTest.sun(50), Weather.CLEAR, 10, 192, true);
            assertTrue(fog.color().isFinite() && fog.end() > 192, "" + fog);
        }
    }
}
