package io.github.chabelabela.worldengine.client.far;

import io.github.chabelabela.worldengine.far.TileKey;
import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.PlanetLayout;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.planet.SeamBand;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/**
 * How the faces of a planet lie in the level around the camera (M4): the one it is over, and the four around that, which
 * are beside it in the level, or folded out as the overlap bands show them (M1e). {@code faces} has for each of them how a block's x lies in the level's x and
 * z, how its z does, and where the face's corner is from the camera; or null. The camera is over block ({@code x},
 * {@code z}) of its face, which has {@code cells} blocks a side.
 */
record Charts(double[][] faces, double x, double z, int cells) {
    /** Nothing is laid out: the planet is only seen as a ball. */
    static final Charts NONE = new Charts(new double[6][], 0, 0, 0);

    static Charts at(PlanetSpec planet, Vec3 camera) {
        int blockX = (int) Math.floor(camera.x);
        int blockZ = (int) Math.floor(camera.z);
        PlanetHit hit = Planets.at(blockX, blockZ);
        SeamBand in = hit == null ? PlanetTerrain.bands().at(blockX, blockZ) : null;
        if (hit == null && in == null) {
            return NONE;
        }
        PlanetFace home = hit != null ? hit.cell().face() : in.face();
        return of(planet, home, camera.x, camera.z, PlanetTerrain.bands().of(planet, home));
    }

    /** As the camera at ({@code cameraX}, {@code cameraZ}) sees them that is over {@code home}, with its bands. */
    static Charts of(PlanetSpec planet, PlanetFace home, double cameraX, double cameraZ, List<SeamBand> bands) {
        PlanetLayout layout = planet.layout();
        double[][] faces = new double[6][];
        double x = layout.faceOriginX(home);
        double z = layout.faceOriginZ(home);
        for (PlanetFace face : PlanetFace.values()) {
            double fromX = layout.faceOriginX(face) - x;
            double fromZ = layout.faceOriginZ(face) - z;
            // Itself, and those that are beside it in the level too.
            if (Math.abs(fromX) + Math.abs(fromZ) <= planet.cells()) {
                faces[face.id()] = new double[] {1, 0, 0, 1, x + fromX - cameraX, z + fromZ - cameraZ};
            }
        }
        for (SeamBand band : bands) {
            PlanetFace twin = band.twinFace();
            double[] corner = band.fromTwin(layout.faceOriginX(twin), layout.faceOriginZ(twin));
            double[] east = SeamBand.rotate((4 - band.turns()) % 4, 1, 0);
            double[] south = SeamBand.rotate((4 - band.turns()) % 4, 0, 1);
            faces[twin.id()] = new double[] {east[0], east[1], south[0], south[1], corner[0] - cameraX,
                corner[1] - cameraZ};
        }
        return new Charts(faces, cameraX - x, cameraZ - z, planet.cells());
    }

    /** Whether there is a place in the level for {@code face}. */
    boolean has(PlanetFace face) {
        return faces[face.id()] != null;
    }

    /** Where block ({@code x}, {@code z}) of {@code face} is from the camera: x. */
    double x(PlanetFace face, double x, double z) {
        double[] chart = faces[face.id()];
        return chart[0] * x + chart[2] * z + chart[4];
    }

    double z(PlanetFace face, double x, double z) {
        double[] chart = faces[face.id()];
        return chart[1] * x + chart[3] * z + chart[5];
    }

    /**
     * How round the ground has to look at a place ({@code fromX}, {@code fromZ}) from the camera because the level can't
     * show it as it is. Beyond a corner of the camera's face two others meet, which are folded out a quarter turn apart:
     * where they do, 1.
     */
    double atCorner(double fromX, double fromZ) {
        double beyondX = Math.max(-(fromX + x), fromX + x - cells);
        double beyondZ = Math.max(-(fromZ + z), fromZ + z - cells);
        double out = Math.max(beyondX, beyondZ);
        double beside = -Math.min(beyondX, beyondZ);
        return out <= 0 ? 0 : 1 - Ground.smooth(beside / out);
    }

    /** How much of a tile is under Minecraft's chunks: 0 for nothing, 2 for all, 1 for some, or if one is beside it. */
    int covered(TileKey key, Vec3 camera) {
        if (!has(key.face())) {
            return 0;
        }
        double x0 = key.x() * key.across();
        double z0 = key.z() * key.across();
        double x1 = x0 + key.across();
        double z1 = z0 + key.across();
        double ax = x(key.face(), x0, z0) + camera.x;
        double az = z(key.face(), x0, z0) + camera.z;
        double bx = x(key.face(), x1, z1) + camera.x;
        double bz = z(key.face(), x1, z1) + camera.z;
        double west = Math.min(ax, bx);
        double north = Math.min(az, bz);
        double east = Math.max(ax, bx);
        double south = Math.max(az, bz);
        int covered = ChunkCover.covers(west, north, east, south);
        return covered == 0 ? Math.min(ChunkCover.covers(west - 1, north - 1, east + 1, south + 1), 1) : covered;
    }
}
