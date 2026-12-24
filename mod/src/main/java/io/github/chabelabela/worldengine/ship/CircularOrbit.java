package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.nativebridge.Body;
import io.github.chabelabela.worldengine.nativebridge.InSpace;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.OverGround;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.FaceCell;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.ride.FrameJump;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Puts ships in circular orbits, as the {@code /worldengine ship orbit} command and tests do. */
public final class CircularOrbit {
    private CircularOrbit() {
    }

    /**
     * How {@code ship} moves in a circular orbit {@code altitude} metres over {@code body}, eastwards: over where it is
     * now and turned as it is, if that is at that body.
     */
    public static ShipMotion of(ShipHost host, ShipRecord ship, int body, double altitude) {
        NativeOrbits orbits = WorldEngineMod.core().orbits();
        Vec3 up = new Vec3(1, 0, 0);
        double[] turned = {0, 0, 0, 1};
        if (ship.orbit() != null) {
            ShipMotion m = ship.inOrbit();
            turned = new double[] {m.qx(), m.qy(), m.qz(), m.qw()};
            if (ship.orbit().body() == body) {
                up = new Vec3(m.x(), m.y(), m.z()).normalize();
            }
        } else {
            ShipMotion m = ship.motion();
            PlanetHit hit = Planets.at(Mth.floor(m.x()), Mth.floor(m.z()));
            if (hit != null && Planets.ALL.indexOf(hit.planet()) == body) {
                FaceCell cell = hit.cell();
                InSpace at = orbits.toSpace(body, new OverGround(cell.face().id(), cell.x() + Mth.frac(m.x()),
                        m.y() - LevelShape.SEA_LEVEL, cell.z() + Mth.frac(m.z()), 0, 0, 0), host.clock());
                up = new Vec3(at.state().x(), at.state().y(), at.state().z()).normalize();
                turned = new FrameJump(Vec3.ZERO, at.qx(), at.qy(), at.qz(), at.qw(), Vec3.ZERO)
                        .turn(m.qx(), m.qy(), m.qz(), m.qw());
            }
        }
        return of(orbits.body(body), up, altitude, turned);
    }

    /** As {@link #of(ShipHost, ShipRecord, int, double)}, starting over the {@code up} side of {@code body}. */
    public static ShipMotion of(Body body, Vec3 up, double altitude, double[] turned) {
        double distance = body.radius() + altitude;
        Vec3 east = new Vec3(0, 1, 0).cross(up);
        east = (east.lengthSqr() < 1.0E-6 ? new Vec3(0, 0, 1).cross(up) : east).normalize()
                .scale(Math.sqrt(body.mu() / distance));
        Vec3 at = up.scale(distance);
        return new ShipMotion(at.x, at.y, at.z, turned[0], turned[1], turned[2], turned[3], east.x, east.y, east.z,
                0, 0, 0);
    }
}
