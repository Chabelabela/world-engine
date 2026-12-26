package io.github.chabelabela.worldengine.ship.sync;

import io.github.chabelabela.worldengine.nativebridge.InSpace;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.OverGround;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;

/**
 * Where ships and those who see them are in space at one moment (M5c), as the level doesn't tell how far a ship in orbit,
 * which is at its plot there, is from anything else. Space's axes don't turn, and its middle is that of the body all
 * others go round.
 */
final class SpaceSight {
    private final NativeOrbits orbits;
    private final SpaceClock clock;

    SpaceSight(NativeOrbits orbits, SpaceClock clock) {
        this.orbits = orbits;
        this.clock = clock;
    }

    /** What takes places in {@code ship} to space, or null if it is over no planet. */
    ShipFrame frame(ShipRecord ship) {
        if (!ship.berthed()) {
            ShipMotion m = ship.motion();
            return over(m.x(), m.y(), m.z(), new Quaterniond(m.qx(), m.qy(), m.qz(), m.qw()));
        }
        ShipMotion m = ship.inOrbit();
        double[] body = orbits.centre(ship.orbit().body(), clock.planets());
        ShipFrame middle = new ShipFrame(body[0] + m.x(), body[1] + m.y(), body[2] + m.z(), m.qx(), m.qy(), m.qz(),
                m.qw());
        Vec3 corner = ship.mass() == null ? middle.origin()
                : middle.toWorld(new Vec3(-ship.mass().cx(), -ship.mass().cy(), -ship.mass().cz()));
        return new ShipFrame(corner.x, corner.y, corner.z, m.qx(), m.qy(), m.qz(), m.qw());
    }

    /** Where in space the place {@code at} of the level is, over a planet, or null if it is over none. */
    Vec3 place(Vec3 at) {
        ShipFrame there = over(at.x, at.y, at.z, new Quaterniond());
        return there == null ? null : there.origin();
    }

    private ShipFrame over(double x, double y, double z, Quaterniond turn) {
        PlanetHit hit = Planets.at(Mth.floor(x), Mth.floor(z));
        if (hit == null) {
            return null;
        }
        int body = Planets.ALL.indexOf(hit.planet());
        InSpace there = orbits.toSpace(body, new OverGround(hit.cell().face().id(), hit.cell().x() + Mth.frac(x),
                y - LevelShape.SEA_LEVEL, hit.cell().z() + Mth.frac(z), 0, 0, 0), clock);
        double[] centre = orbits.centre(body, clock.planets());
        Quaterniond q = new Quaterniond(there.qx(), there.qy(), there.qz(), there.qw()).mul(turn).normalize();
        return new ShipFrame(centre[0] + there.state().x(), centre[1] + there.state().y(),
                centre[2] + there.state().z(), q.x, q.y, q.z, q.w);
    }
}
