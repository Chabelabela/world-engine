package io.github.chabelabela.worldengine.client.air;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.client.air.Clouds.Cell;
import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.NativeFar;
import io.github.chabelabela.worldengine.planet.Planets;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Random;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class CloudsTest {
    private static final NativeFar FAR = NativeCore.load(Path.of(System.getProperty("worldengine.native.path"))).far();
    private static final double HIGHEST = Clouds.STEPS * Clouds.STEP;

    @Test
    void cloudsGrowWithTheDensityStepByStep() {
        double needed = Clouds.needed(0);
        assertEquals(0, Clouds.thick(needed, needed, Clouds.STEPS));
        double before = 0;
        double whole = 0;
        for (double density = 0; density <= 1; density += 0.0005) {
            double thick = Clouds.thick(density, needed, Clouds.STEPS);
            assertTrue(thick >= before && thick - before < 0.5, "neither shrinks nor jumps at " + density);
            assertEquals(Math.min(thick, Clouds.STEP), Clouds.thick(density, needed, 1), 1e-12);
            whole += thick % Clouds.STEP == 0 ? 0.0005 : 0;
            before = thick;
        }
        assertEquals(HIGHEST, before);
        assertTrue(whole > 0.8, "most are as thick as so many steps: " + whole);
    }

    @Test
    void theCellIsTheOneTheCoreMeans() {
        Random random = new Random(3);
        int[] seen = new int[6];
        for (int i = 0; i < 20_000; i++) {
            Vector3d direction = new Vector3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
            Cell cell = Clouds.cell(direction.normalize());
            double[] corners = FAR.directions(Clouds.CELLS, cell.face(), cell.x(), cell.z(),
                cell.x() + 1, cell.z(), cell.x() + 1, cell.z() + 1, cell.x(), cell.z() + 1);
            for (int c = 0; c < 4; c++) {
                Vector3d a = corner(corners, c);
                Vector3d b = corner(corners, (c + 1) % 4);
                // Within all four planes through the planet's middle and a side of the cell.
                assertTrue(a.cross(b).normalize().dot(direction) < 1e-12, "side " + c + " of " + cell);
            }
            seen[cell.face()]++;
        }
        for (int count : seen) {
            assertTrue(count > 2_500);
        }
    }

    private static Vector3d corner(double[] corners, int c) {
        return new Vector3d(corners[3 * c], corners[3 * c + 1], corners[3 * c + 2]);
    }

    /** What stands still on the ground sees the clouds go east. */
    @Test
    void cloudsDriftEastwards() {
        double radius = Planets.HOME.radius();
        Vector3d cloud = new Vector3d(1, 0.3, 0.2);
        double tick = Clouds.drifted(20, radius);
        // Where the ground is over which the same cloud is a second later.
        Vector3d later = new Vector3d(cloud).rotateY(tick);
        assertEquals(0, Clouds.toClouds(later, tick).distance(cloud), 1e-12);
        Vector3d east = new Vector3d(0, 1, 0).cross(cloud).normalize();
        assertEquals(1.2, later.sub(cloud).dot(east) / Math.hypot(1, 0.2) * radius, 1e-3);
        assertEquals(0, Clouds.drifted(20 * 2 * Math.PI * radius / 1.2, radius) % (2 * Math.PI), 1e-6);
    }

    @Test
    void rainCloudsCoverMostOfTheSky() {
        double clear = 0;
        double rain = 0;
        for (int face = 0; face < 6; face++) {
            ByteBuffer density = FAR.clouds(42, face, 7);
            for (int i = 0; i < Clouds.CELLS * Clouds.CELLS; i++) {
                double there = (density.get(i) & 0xFF) / 255.0;
                clear += Clouds.thick(there, Clouds.needed(0), Clouds.STEPS) > 0 ? 1 : 0;
                rain += Clouds.thick(there, Clouds.needed(1), Clouds.STEPS) > 0 ? 1 : 0;
            }
        }
        double all = 6.0 * Clouds.CELLS * Clouds.CELLS;
        assertTrue(clear / all > 0.35 && clear / all < 0.55, "clear: " + clear / all);
        assertTrue(rain / all > 0.8, "rain: " + rain / all);
    }
}
