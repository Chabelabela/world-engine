package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.space.SpacePlace;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Where a camera sees ships (M5c). As a rule, where the level has them. But a ship in orbit is at its plot there, and so is
 * a camera aboard it: from there every other ship is seen, and from anywhere else that one, where they are in space.
 */
final class Vantage {
    /** Metres from which on such a ship isn't seen any more, whatever this client knows of it. */
    private static final double FAR = 4_096;

    private final ClientLevel level;
    private final Vec3 camera;
    private final float partialTick;
    /** The ship in orbit the camera is aboard, or null. */
    private final ClientShip aboard;

    Vantage(ClientLevel level, Vec3 camera, float partialTick) {
        this.level = level;
        this.camera = camera;
        this.partialTick = partialTick;
        this.aboard = Plots.at(level, camera.x, camera.z) instanceof ClientShip ship && ship.berthed()
                && ship.orbit() != null ? ship : null;
    }

    /** Where in the level {@code ship} is drawn so that the camera sees it where it is, or null if it doesn't. */
    PoseTrack.Pose of(ClientShip ship) {
        if (ship == aboard || aboard == null && !ship.berthed()) {
            return ship.track.at(partialTick);
        }
        if (WorldEngineMod.core() == null || ship.berthed() && ship.orbit() == null) {
            return null;
        }
        return aboard == null ? fromBelow(ship) : fromOrbit(ship);
    }

    /** As seen from {@link #aboard}, along that one's axes. */
    private PoseTrack.Pose fromOrbit(ClientShip ship) {
        SpacePlace here = aboard.orbit().at(partialTick);
        Vector3d corner; // where the ship's (0, 0, 0) is in space
        Quaterniond turn;
        if (ship.berthed()) {
            SpacePlace there = ship.orbit().at(partialTick, Vec3.ZERO);
            corner = there.place();
            turn = there.turn();
        } else {
            PoseTrack.Pose pose = ship.track.at(partialTick);
            SpaceView.AtPlanet there = pose == null ? null : SpaceView.atPlanet(level, new Vec3(pose.x(), pose.y(),
                    pose.z()), new Quaterniond(pose.qx(), pose.qy(), pose.qz(), pose.qw()));
            if (there == null) {
                return null;
            }
            NativeCore core = WorldEngineMod.core();
            Quaterniond toSpace = SpaceView.toSpace(core, core.orbits().body(there.body()), here.clock().planets());
            corner = toSpace.transform(new Vector3d(there.place()))
                    .add(SpacePlace.centre(core.orbits(), there.body(), here.clock().planets()));
            turn = toSpace.mul(there.turn());
        }
        Quaterniond back = here.turn().conjugate(new Quaterniond());
        Vector3d from = back.transform(corner.sub(here.place(), new Vector3d()));
        if (from.length() > FAR) {
            return null;
        }
        PoseTrack.Pose plot = aboard.track.at(partialTick);
        Vec3 centre = aboard.orbit().centre();
        Vec3 at = new ShipFrame(plot.x(), plot.y(), plot.z(), plot.qx(), plot.qy(), plot.qz(), plot.qw())
                .toWorld(centre.add(from.x, from.y, from.z));
        return pose(at, back.mul(turn));
    }

    /** {@code ship}, in orbit, as seen from over the ground, or from nowhere. */
    private PoseTrack.Pose fromBelow(ClientShip ship) {
        SpaceView.AtPlanet here = SpaceView.atPlanet(level, camera, new Quaterniond());
        SpacePlace there = ship.orbit().at(partialTick, Vec3.ZERO);
        if (here == null || here.body() != there.body()) {
            return null;
        }
        NativeCore core = WorldEngineMod.core();
        double planets = there.clock().planets();
        Quaterniond toPlanet = SpaceView.toSpace(core, core.orbits().body(there.body()), planets).conjugate();
        Vector3d from = toPlanet.transform(there.place().sub(SpacePlace.centre(core.orbits(), there.body(), planets),
                new Vector3d())).sub(here.place());
        if (from.length() > FAR) {
            return null;
        }
        here.toLevel().transform(from);
        return pose(camera.add(from.x, from.y, from.z), here.toLevel().mul(toPlanet, new Quaterniond())
                .mul(there.turn()));
    }

    private static PoseTrack.Pose pose(Vec3 at, Quaterniond turn) {
        turn.normalize();
        return new PoseTrack.Pose(0, at.x, at.y, at.z, turn.x, turn.y, turn.z, turn.w);
    }
}
