package io.github.chabelabela.worldengine.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.nativebridge.FarColumns;
import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.NativeFar;
import io.github.chabelabela.worldengine.nativebridge.NativeFar.Surface;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class FacesTest {
    private static final NativeFar FAR = NativeCore.load(Path.of(System.getProperty("worldengine.native.path"))).far();
    private static final int[] ORDER = {4, 1, 0, 2, 3};

    private static byte[] rough() {
        Random random = new Random(1);
        Surface own = new Surface(new short[FarColumns.ACROSS * FarColumns.ACROSS],
                new int[FarColumns.ACROSS * FarColumns.ACROSS], new int[FarColumns.ACROSS * FarColumns.ACROSS]);
        for (int i = 0; i < own.heights().length; i++) {
            own.heights()[i] = (short) random.nextInt(9);
        }
        return FAR.quads(2, own, new byte[own.heights().length], new Surface(NativeFar.PARENT_ACROSS));
    }

    @Test
    void quadsAreWhereTheyAreSaidToBe() {
        byte[] quads = rough();
        Faces faces = new Faces(quads);
        ByteBuffer words = ByteBuffer.wrap(quads).order(ByteOrder.nativeOrder());
        assertEquals(quads.length / NativeFar.QUAD_BYTES, faces.count());
        assertEquals(0, faces.start(0));
        for (int i = 0; i < 5; i++) {
            assertTrue(faces.end(i) > faces.start(i), "some face everywhere");
            for (int q = faces.start(i); q < faces.end(i); q++) {
                assertEquals(ORDER[i], words.getInt(q * NativeFar.QUAD_BYTES) >> 20 & 7);
            }
        }
        assertEquals(faces.count(), faces.start(5));
    }

    /** Walls that are said not to be seen are all seen from behind, wherever on the tile they are. */
    @Test
    void whatIsLeftOutIsSeenFromBehind() {
        Random random = new Random(2);
        int[] left = new int[5];
        int tiles = 0;
        int bent = 0;
        for (GroundTest.Place place : GroundTest.PLACES) {
            GroundTest.Scene scene = new GroundTest.Scene(place);
            for (TileTree.Node node : scene.tree.drawn()) {
                if (!node.inSight) {
                    continue;
                }
                float[] laid = new float[Ground.NUMBERS * Ground.POINTS];
                if (scene.ground.lay(node, 0, laid, 0)) {
                    bent++;
                    continue;
                }
                int seen = Faces.seen(laid, 0);
                assertTrue((seen & Faces.UP) != 0);
                tiles++;
                for (int f = 0; f < 5; f++) {
                    if ((seen >> f & 1) != 0) {
                        continue;
                    }
                    left[f]++;
                    for (int j = 0; j < 40; j++) {
                        double u = random.nextInt(64);
                        double v = random.nextInt(64);
                        boolean alongZ = f == 1 || f == 3;
                        // A piece of wall between two corners, and one above; what is beyond it if x or z grow.
                        Vector3d a = GroundTest.at(laid, u, v, 0);
                        Vector3d b = alongZ ? GroundTest.at(laid, u, v + 1, 0) : GroundTest.at(laid, u + 1, v, 0);
                        Vector3d up = GroundTest.at(laid, u, v, 1).sub(a);
                        Vector3d beyond = alongZ ? GroundTest.at(laid, u + 1, v, 0) : GroundTest.at(laid, u, v + 1, 0);
                        Vector3d normal = b.sub(a, new Vector3d()).cross(up);
                        normal.mul(Math.signum(normal.dot(beyond.sub(a))) * (f == 0 || f == 3 ? -1 : 1));
                        assertTrue(normal.dot(a) >= -1e-3 * normal.length(), place + " " + node.key + ", facing " + f);
                    }
                }
            }
        }
        // Two of the four are left out for most.
        assertTrue(bent < tiles / 20, "bent around corners: " + bent);
        assertTrue(Arrays.stream(left).sum() > 1.5 * tiles, "left out: " + Arrays.toString(left) + " of " + tiles);
    }
}
