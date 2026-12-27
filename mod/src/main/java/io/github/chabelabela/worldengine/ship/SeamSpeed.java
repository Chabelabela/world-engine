package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.OverGround;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.planet.SeamBand;
import io.github.chabelabela.worldengine.ship.ride.SeamJump;
import net.minecraft.util.Mth;

/**
 * What a planet's seam does to a ship's speed. The blocks go straight on over a seam, but the lines of their grid bend
 * there on the real planet, by up to 60 degrees at a corner. So a ship that crosses at a slant and goes on over the
 * blocks as before would really be faster or slower at once, by up to 70%: its orbit would be another, and flying to and
 * fro would be an engine. It keeps its way over the blocks and its real speed.
 */
final class SeamSpeed {
    /**
     * In m/s. Things slower than the first go on over the blocks as before, as what lies there does, and those faster
     * than the second keep all of their real speed: as {@code Planet::fall} in the core has it for the planet's spin.
     */
    private static final double CALM = 20;
    private static final double FAST = 60;

    private SeamSpeed() {
    }

    /** How a ship moves on the other side of {@code band} that comes there as {@code motion}. */
    static ShipMotion across(NativeOrbits orbits, SeamBand band, ShipMotion motion) {
        ShipMotion there = SeamJump.across(band).move(motion);
        double before = along(orbits, band.planet(), band.face(), motion);
        double after = along(orbits, band.planet(), band.twinFace(), there);
        double share = Mth.clamp((before - CALM) / (FAST - CALM), 0, 1);
        if (share == 0 || after == 0) {
            return there;
        }
        double by = 1 + (before / after - 1) * share;
        return new ShipMotion(there.x(), there.y(), there.z(), there.qx(), there.qy(), there.qz(), there.qw(),
                there.vx() * by, there.vy(), there.vz() * by, there.wx(), there.wy(), there.wz());
    }

    /** How fast a ship on {@code face}'s grid really moves along the ground, in m/s. */
    private static double along(NativeOrbits orbits, PlanetSpec planet, PlanetFace face, ShipMotion m) {
        // On a planet that stands still, which is what the clock's pace of 0 makes of it.
        SpaceState at = orbits.toSpace(Planets.ALL.indexOf(planet), new OverGround(face.id(),
                m.x() - planet.layout().faceOriginX(face), m.y() - LevelShape.SEA_LEVEL,
                m.z() - planet.layout().faceOriginZ(face), m.vx(), 0, m.vz()), new SpaceClock(0, 0, 0)).state();
        return Math.sqrt(at.vx() * at.vx() + at.vy() * at.vy() + at.vz() * at.vz());
    }
}
