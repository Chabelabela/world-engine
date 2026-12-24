package io.github.chabelabela.worldengine.client.space;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.level.LocalSkies;
import io.github.chabelabela.worldengine.level.Outside;
import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.nativebridge.Body;
import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.world.clock.ClockInstance;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * What the camera sees of space (M3c). {@code share} is how much of the sky is as in space ({@link Outside}),
 * {@code tilt} turns Minecraft's sky into the one here, {@code sunAngle} is how far that sky has turned since noon as it
 * really stands (Minecraft's own hurries at some hours and dawdles at others), and {@code globes} are the planets and
 * moons in sight, the farthest first.
 */
public record SpaceView(double share, Matrix4f tilt, float sunAngle, List<Globe> globes) {
    /** Planets are drawn this far away, whatever their distance, and as much smaller. */
    private static final double DRAWN_AT = 100;
    /** Minecraft's sky turns the sun, which stands overhead at noon, about the z axis after a quarter turn. */
    private static final double QUARTER = Math.PI / 2;
    /**
     * Where up, and with it the sun at noon, is in space over the point of the equator nearest to the sun, whose axes
     * are east, up and south.
     */
    private static final Quaterniond NOON = new Quaterniond().setFromNormalized(
            new Matrix3d(0, 0, -1, 1, 0, 0, 0, -1, 0));

    /**
     * A planet in sight. {@code toLevel} turns and moves a ball of radius 1 with the planet's own axes to where it is
     * seen from the camera, along the level's axes; {@code sun} is where the sun is from it, along its own axes;
     * {@code own} is true for the one the camera is at.
     */
    public record Globe(int body, Matrix4f toLevel, Vector3f sun, boolean own) {
    }

    /**
     * What a camera at {@code camera} sees {@code partialTick} of the way through the tick, or null where the sky is
     * Minecraft's own: outside the universe level, and in the empty space between the planets' nets.
     */
    public static SpaceView at(Level level, Vec3 camera, float partialTick) {
        NativeCore core = WorldEngineMod.core();
        if (core == null || !UniverseTime.isUniverse(level)) {
            return null;
        }
        NativeOrbits orbits = core.orbits();
        SpacePlace place = ClientShips.inSpace(camera, partialTick);
        if (place != null) {
            Quaterniond toLevel = place.turn().conjugate(new Quaterniond());
            return new SpaceView(1, matrix(toLevel.mul(NOON, new Quaterniond())), 0,
                    globes(orbits, place, toLevel, Double.NEGATIVE_INFINITY));
        }
        LocalSkies.Place here = LocalSkies.at(camera.x, camera.z);
        if (here == null) {
            return null;
        }
        PlanetSpec planet = here.planet();
        ClockInstance day = level.dimensionType().defaultClock().map(level.clockManager()::getInstance).orElse(null);
        double ticks = day == null ? 0 : day.totalTicks() + day.partialTick() + partialTick * day.rate();
        double turned = 2 * Math.PI * (((ticks + planet.dayOffset()) / planet.dayTicks()) % 1 - 0.25)
                + here.sky().longitude();
        double[] t = here.sky().tilt();
        Quaterniond tilt = new Quaterniond().setFromNormalized(
                new Matrix3d(t[0], t[1], t[2], t[3], t[4], t[5], t[6], t[7], t[8]));
        Quaterniond toLevel = new Quaterniond(tilt).rotateY(-QUARTER).rotateX(turned).rotateY(QUARTER)
                .mul(NOON.conjugate(new Quaterniond()));
        double altitude = camera.y - LevelShape.SEA_LEVEL;
        int body = Planets.ALL.indexOf(planet);
        SpaceClock clock = new SpaceClock(0, ticks / 20, 1);
        Vector3d up = toLevel.conjugate(new Quaterniond()).transform(new Vector3d(0, planet.radius() + altitude, 0));
        place = new SpacePlace(body, up.add(SpacePlace.centre(orbits, body, clock.planets())),
                toLevel.conjugate(new Quaterniond()), clock);
        double horizon = -Math.acos(planet.radius() / (planet.radius() + Math.max(altitude, 0)));
        return new SpaceView(Outside.shareAt(altitude), matrix(tilt), (float) turned,
                globes(orbits, place, toLevel, horizon));
    }

    /** Where the sun is along the axes of a planet that has turned by {@code turned} radians. */
    static Vector3f sun(double turned) {
        return new Vector3f((float) Math.cos(turned), 0, (float) Math.sin(turned));
    }

    private static Matrix4f matrix(Quaterniond turn) {
        return new Matrix4f().rotation(new Quaternionf(turn));
    }

    /** The planets seen from {@code place}, without those altogether below {@code horizon} (radians). */
    private static List<Globe> globes(NativeOrbits orbits, SpacePlace place, Quaterniond toLevel, double horizon) {
        record Seen(double distance, Globe globe) {
        }
        List<Seen> seen = new ArrayList<>();
        for (Body body : orbits.bodies()) {
            Vector3d at = toLevel.transform(SpacePlace.centre(orbits, body.index(), place.clock().planets())
                    .sub(place.place()));
            double distance = at.length();
            boolean own = body.index() == place.body();
            double wide = Math.asin(Math.min(1, body.radius() / distance));
            if (!own && Math.asin(Math.clamp(at.y / distance, -1, 1)) + wide < horizon) {
                continue;
            }
            // Its meshes are as it stands when the planets' clock is at 0.
            double turned = 2 * Math.PI * ((place.clock().planets() / body.day()) % 1);
            double scale = DRAWN_AT / (distance + body.radius());
            Matrix4f toCamera = new Matrix4f()
                    .translation((float) (at.x * scale), (float) (at.y * scale), (float) (at.z * scale))
                    .rotate(new Quaternionf(new Quaterniond(toLevel).rotateY(turned)))
                    .scale((float) (body.radius() * scale));
            seen.add(new Seen(distance, new Globe(body.index(), toCamera, sun(turned), own)));
        }
        seen.sort(Comparator.comparingDouble(Seen::distance).reversed());
        return seen.stream().map(Seen::globe).toList();
    }
}
