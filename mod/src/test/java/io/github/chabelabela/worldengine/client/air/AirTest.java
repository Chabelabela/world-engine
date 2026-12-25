package io.github.chabelabela.worldengine.client.air;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.client.air.Air.Seen;
import io.github.chabelabela.worldengine.client.air.Air.Weather;
import io.github.chabelabela.worldengine.planet.Planets;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class AirTest {
    private static final Air AIR = Air.of(Planets.HOME);
    private static final double FAR = 1.0e9;
    private static final Vector3d UP = new Vector3d(0, 1, 0);
    private static final Vector3d EAST = new Vector3d(1, 0, 0);

    private static Vector3d eye(double altitude) {
        return new Vector3d(0, AIR.radius() + altitude, 0);
    }

    /** Where the sun is, {@code degrees} above the horizon in the east. */
    static Vector3d sun(double degrees) {
        return new Vector3d(Math.cos(Math.toRadians(degrees)), Math.sin(Math.toRadians(degrees)), 0);
    }

    private static Vector3d sky(double altitude, Vector3d direction, double sun) {
        return AIR.look(eye(altitude), direction, FAR, sun(sun), Weather.CLEAR).sky();
    }

    private static Vector3d up(double degrees, int towards) {
        return new Vector3d(towards * Math.cos(Math.toRadians(degrees)), Math.sin(Math.toRadians(degrees)), 0);
    }

    @Test
    void theMoonHasNone() {
        assertNull(Air.of(Planets.MOON));
    }

    @Test
    void theSkyIsBlueByDayAndPalerAtTheHorizon() {
        Vector3d zenith = sky(2, UP, 60);
        Vector3d horizon = sky(2, new Vector3d(0, 0, 1), 60);
        assertTrue(zenith.z > 0.65 && zenith.z < 0.95 && zenith.z > 1.5 * zenith.x && zenith.z > 1.2 * zenith.y,
                "zenith " + zenith);
        assertTrue(horizon.y > zenith.y + 0.1 && horizon.x > zenith.x + 0.1 && horizon.z > 0.85, "horizon " + horizon);
    }

    @Test
    void theSunsetIsRedWhereTheSunIs() {
        Vector3d there = sky(2, up(1, 1), 0);
        Vector3d behind = sky(2, up(20, -1), 0);
        assertTrue(there.x > there.y + 0.1 && there.y > there.z && there.x > 0.8, "at the sun " + there);
        assertTrue(behind.z > behind.x, "away from it " + behind);
    }

    @Test
    void theNightIsDarkButNotBlack() {
        Vector3d evening = sky(2, UP, -8);
        Vector3d night = sky(2, UP, -60);
        assertTrue(evening.z < sky(2, UP, 5).z && evening.z > night.z, "evening " + evening);
        assertTrue(night.z > 0.02 && night.z < 0.1, "night " + night);
    }

    @Test
    void theSkyTurnsBlackWithHeight() {
        double last = 1;
        for (int altitude = 0; altitude <= 2_400; altitude += 300) {
            double blue = sky(altitude, UP, 60).z;
            assertTrue(blue < last, "at " + altitude + ": " + blue);
            last = blue;
        }
        assertEquals(0, last);
    }

    @Test
    void fromOrbitThereIsABlueRim() {
        Vector3d eye = eye(4_000);
        double[] blue = new double[40];
        for (int i = 0; i < blue.length; i++) {
            // Past the planet, 75 m higher each time.
            double down = Math.asin((AIR.radius() + 75 * i) / eye.length());
            Vector3d direction = new Vector3d(0, -Math.cos(down), Math.sin(down));
            Vector3d rim = AIR.look(eye, direction, FAR, sun(40), Weather.CLEAR).sky();
            blue[i] = rim.z;
            assertTrue(i == 0 || blue[i] <= blue[i - 1] + 0.01, "thinner at " + 75 * i);
            assertTrue(i < 5 || rim.z >= rim.x, "blue at " + 75 * i + ": " + rim);
        }
        assertTrue(blue[2] > 0.8 && blue[32] < 0.02, "rim " + blue[2] + " to " + blue[32]);
    }

    @Test
    void lightComesThroughTwoHalvesAsThroughTheWhole() {
        Vector3d direction = new Vector3d(1, 0.1, 0.3).normalize();
        Seen whole = AIR.look(eye(30), direction, 2_000, sun(30), Weather.CLEAR);
        Seen near = AIR.look(eye(30), direction, 1_000, sun(30), Weather.CLEAR);
        Seen far = AIR.look(eye(30).fma(1_000, direction), direction, 1_000, sun(30), Weather.CLEAR);
        for (int c = 0; c < 3; c++) {
            assertEquals(whole.through().get(c), near.through().get(c) * far.through().get(c), 0.003);
            assertEquals(whole.light().get(c), near.light().get(c) + near.through().get(c) * far.light().get(c),
                    0.02 * whole.light().get(c));
        }
    }

    @Test
    void groundAtTheHorizonHasTheColourOfTheSkyAboveIt() {
        Seen seen = AIR.look(eye(300), new Vector3d(0, -0.23, 1).normalize(), 12_000, sun(50), Weather.CLEAR);
        Vector3d ground = seen.ground(new Vector3d(0.3, 0.4, 0.2));
        Vector3d sky = seen.sky();
        assertTrue(ground.distance(sky) < 0.15, ground + " and " + sky);
    }

    @Test
    void rainIsGreyAndThick() {
        Weather rain = new Weather(1, 1, 0);
        Vector3d zenith = AIR.look(eye(2), UP, FAR, sun(60), rain).sky();
        assertTrue(zenith.z - zenith.x < 0.12 && zenith.z < 0.6 && zenith.z > 0.2, "zenith " + zenith);
        double clear = AIR.look(eye(2), EAST, 300, sun(60), Weather.CLEAR).through().y;
        double wet = AIR.look(eye(2), EAST, 300, sun(60), rain).through().y;
        assertTrue(clear > 0.85 && wet < 0.75, clear + " and " + wet);
        Vector3d thunder = AIR.look(eye(2), UP, FAR, sun(60), new Weather(1, 1, 1)).sky();
        assertTrue(thunder.y < zenith.y - 0.05, "thunder " + thunder);
    }

    /** The way through the air, added up in small steps. */
    @Test
    void theWayToTheSunIsRight() {
        double radius = 35;
        for (double height : new double[] {0, 0.5, 2, 5}) {
            for (double cos = -0.25; cos <= 1; cos += 0.05) {
                double lowest = cos < 0 ? Math.sqrt(1 - cos * cos) * (radius + height) : radius + height;
                if (lowest < radius) {
                    continue;
                }
                double sum = 0;
                double step = 0.005;
                for (double t = step / 2; t < 40; t += step) {
                    double r = Math.sqrt((radius + height) * (radius + height) + 2 * t * (radius + height) * cos + t * t);
                    sum += Math.exp(radius - r) * step;
                }
                assertEquals(1, Air.way(radius, height, cos) / sum, 0.06, "at " + height + ", " + cos);
            }
        }
    }
}
