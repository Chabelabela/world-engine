package io.github.chabelabela.worldengine.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.planet.SeamBands;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class GroundTest {
    private static final double RADIUS = Planets.HOME.radius();
    private static final NativeCore CORE = NativeCore.load(Path.of(System.getProperty("worldengine.native.path")));
    private static final SeamBands BANDS = SeamBands.build((cells, face, x, z, vx, vz, yaw) -> CORE.seamCross(cells,
            face.id(), x, z, vx, vz, yaw));

    /** Where a camera is: over a block of a face. */
    record Place(PlanetFace face, double x, double z, double altitude, int renderDistance) {
    }

    static final Place[] PLACES = {
        new Place(PlanetFace.E1, 8_192, 8_192, 2, 12), new Place(PlanetFace.E1, 8_300, 9_000, 120, 5),
        new Place(PlanetFace.E2, 40, 9_000, 60, 12), new Place(PlanetFace.NORTH, 16_300, 100, 30, 8),
        new Place(PlanetFace.SOUTH, 300, 16_000, 500, 32), new Place(PlanetFace.E3, 12_345, 6_789, 1_000, 12),
        new Place(PlanetFace.E0, 16_000, 16_100, 1_050, 2), new Place(PlanetFace.E0, 5_000, 5_000, 1_400, 12),
    };

    /** The planet as a camera there sees it. */
    static final class Scene {
        final TileTree tree = new TileTree(0, TileTreeTest.FAR, node -> { });
        final Charts charts;
        final Ground ground;
        final Vector3d eye;
        final Quaterniond toLevel;
        final double flatTo;

        Scene(Place place) {
            eye = TileTreeTest.over(place.face, place.x, place.z, place.altitude);
            Detail detail = new Detail(FarSettings.NORMAL.reach);
            TileTreeTest.settle(tree, eye, detail, 0);
            var layout = Planets.HOME.layout();
            charts = Charts.of(Planets.HOME, place.face, layout.faceOriginX(place.face) + place.x,
                    layout.faceOriginZ(place.face) + place.z, BANDS.of(Planets.HOME, place.face));
            // Up is where the camera is, and x and z go as they do on its face.
            Vector3d up = eye.normalize(new Vector3d());
            Vector3d east = TileTreeTest.over(place.face, place.x + 1, place.z, 0).sub(TileTreeTest.over(place.face,
                    place.x - 1, place.z, 0));
            Vector3d south = TileTreeTest.over(place.face, place.x, place.z + 1, 0).sub(TileTreeTest.over(place.face,
                    place.x, place.z - 1, 0));
            // Halfway between the two where they aren't square.
            Vector3d x = east.normalize().add(south.normalize().cross(up, new Vector3d()).negate()).normalize();
            x.sub(up.mul(up.dot(x), new Vector3d())).normalize();
            Vector3d z = x.cross(up, new Vector3d());
            toLevel = new Matrix3d(x, up, z).transpose().getNormalizedRotation(new Quaterniond());
            flatTo = place.renderDistance * 16 + 32;
            ground = new Ground(eye, toLevel, RADIUS, 0, detail, charts, place.altitude,
                    Ground.smooth((place.altitude - 900) / 250), flatTo, 1);
        }
    }

    /** Where a place on a tile (in cells) is drawn, as the shader works it out. */
    static Vector3d at(float[] laid, double u, double v, double height) {
        int i = Math.min((int) (u / 16), 3);
        int j = Math.min((int) (v / 16), 3);
        double x = u / 16 - i;
        double z = v / 16 - j;
        double[] sum = new double[3];
        for (int corner = 0; corner < 4; corner++) {
            int k = 4 * ((j + corner / 2) * 5 + i + corner % 2);
            double weight = (corner % 2 == 0 ? 1 - x : x) * (corner / 2 == 0 ? 1 - z : z);
            for (int axis = 0; axis < 3; axis++) {
                sum[axis] += weight * (laid[k + axis] + height * laid[k + 100 + axis]);
            }
        }
        return new Vector3d(sum);
    }

    @Test
    void everyFaceHasItsFourNeighbours() {
        for (PlanetFace face : PlanetFace.values()) {
            Scene scene = new Scene(new Place(face, 100, 200, 10, 12));
            int laidOut = 0;
            for (PlanetFace other : PlanetFace.values()) {
                laidOut += scene.charts.has(other) ? 1 : 0;
            }
            assertEquals(5, laidOut, "around " + face);
            assertEquals(-100, scene.charts.x(face, 0, 0));
            assertEquals(-200, scene.charts.z(face, 0, 0));
        }
    }

    /** There is no gap between tiles: not between levels, and not between faces either. */
    @Test
    void tilesMeet() {
        int all = 0;
        for (Place place : PLACES) {
            Scene scene = new Scene(place);
            Map<List<Long>, List<Vector3d>> edges = new HashMap<>();
            Map<List<Long>, String> tiles = new HashMap<>();
            for (TileTree.Node node : scene.tree.drawn()) {
                if (!node.inSight) {
                    continue;
                }
                float[] laid = new float[200];
                scene.ground.lay(node, 0, laid, 0);
                int across = node.key.across();
                List<double[]> places = new ArrayList<>();
                for (int b = 0; b <= across; b += 32) {
                    places.add(new double[] {b, 0});
                    places.add(new double[] {b, across});
                    places.add(new double[] {0, b});
                    places.add(new double[] {across, b});
                }
                for (double[] at : places) {
                    double[] d = TileTreeTest.FAR.directions(Planets.HOME.cells(), node.key.face().id(),
                            node.key.x() * across + at[0], node.key.z() * across + at[1]);
                    List<Long> where = List.of(Math.round(d[0] * 1e6), Math.round(d[1] * 1e6), Math.round(d[2] * 1e6));
                    edges.computeIfAbsent(where, w -> new ArrayList<>()).add(at(laid, at[0] / node.key.cell(),
                            at[1] / node.key.cell(), 100));
                    tiles.merge(where, node.key.toString(), (a, b) -> a + " " + b);
                }
            }
            int shared = 0;
            for (Map.Entry<List<Long>, List<Vector3d>> edge : edges.entrySet()) {
                Vector3d first = edge.getValue().getFirst();
                for (Vector3d other : edge.getValue()) {
                    assertTrue(first.distance(other) < 0.002 + first.length() * 1e-6, place + ": "
                            + tiles.get(edge.getKey()) + " at " + edge.getValue());
                }
                shared += edge.getValue().size() > 1 ? 1 : 0;
            }
            assertTrue(shared > 100, place + ", places where tiles meet: " + shared);
            all += shared;
        }
        assertTrue(all > 10_000, "places where tiles meet: " + all);
    }

    /** Where there are chunks the ground is exactly where the level has it. */
    @Test
    void nearbyItIsWhereTheLevelIs() {
        for (Place place : PLACES) {
            if (place.altitude > 900) {
                continue;
            }
            Scene scene = new Scene(place);
            int near = 0;
            for (TileTree.Node node : scene.tree.drawn()) {
                if (!scene.charts.has(node.key.face()) || node.key.level() > 0) {
                    continue;
                }
                float[] laid = new float[200];
                scene.ground.lay(node, 0, laid, 0);
                for (int k = 0; k < 25; k++) {
                    double x = scene.charts.x(node.key.face(), (node.key.x() + k % 5 / 4.0) * 64,
                            (node.key.z() + k / 5 / 4.0) * 64);
                    double z = scene.charts.z(node.key.face(), (node.key.x() + k % 5 / 4.0) * 64,
                            (node.key.z() + k / 5 / 4.0) * 64);
                    // The tile turns coarser farther out only.
                    if (Math.hypot(x, z) > Math.min(scene.flatTo, 150) || scene.charts.atCorner(x, z) > 0) {
                        continue;
                    }
                    near++;
                    assertEquals(0, new Vector3d(x, -place.altitude, z).distance(laid[4 * k], laid[4 * k + 1],
                            laid[4 * k + 2]), 1e-3);
                    assertEquals(1, laid[100 + 4 * k + 1]);
                    assertEquals(0, laid[100 + 4 * k + 3]);
                }
            }
            assertTrue(near > 50 || place.altitude > 300, place + ": " + near);
        }
    }

    /** Far away it is where the sphere has it. */
    @Test
    void farAwayItIsOnTheSphere() {
        for (Place place : PLACES) {
            Scene scene = new Scene(place);
            int far = 0;
            for (TileTree.Node node : scene.tree.drawn()) {
                float[] laid = new float[200];
                scene.ground.lay(node, 0, laid, 0);
                for (int k = 0; k < 25; k++) {
                    Vector3d on = new Vector3d(node.directions[3 * k], node.directions[3 * k + 1],
                            node.directions[3 * k + 2]).mul(RADIUS);
                    double away = on.distance(scene.eye);
                    if (away < 3.2 * scene.flatTo + place.altitude) {
                        continue;
                    }
                    far++;
                    scene.toLevel.transform(on.sub(scene.eye));
                    // The coarser tile it turns into is flat between its own points: a bit inside of the sphere.
                    double step = node.key.across() / 2.0;
                    assertEquals(0, on.distance(laid[4 * k], laid[4 * k + 1], laid[4 * k + 2]),
                            0.01 + step * step / RADIUS);
                    assertTrue(laid[100 + 4 * k + 3] > 0.99);
                }
            }
            assertTrue(far > 1_000, place + ": " + far);
        }
    }
}
