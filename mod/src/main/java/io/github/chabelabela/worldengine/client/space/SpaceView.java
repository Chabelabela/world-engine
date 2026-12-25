package io.github.chabelabela.worldengine.client.space;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.level.LocalSkies;
import io.github.chabelabela.worldengine.level.Outside;
import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.nativebridge.Body;
import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.OverGround;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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
 * What the camera sees of space (M3c). {@code share} is how much of what is around is as in space ({@link Outside}),
 * {@code bare} how much of the sky is, which is all of it where there is no air (M4),
 * {@code tilt} turns Minecraft's sky into the one here, {@code sunAngle} is how far that sky has turned since noon as it
 * really stands (Minecraft's own hurries at some hours and dawdles at others), {@code globes} are the planets and
 * moons in sight, the farthest first, and {@code sights} are all of them, by index, as the far terrain needs them (M4).
 */
public record SpaceView(double share, double bare, Matrix4f tilt, float sunAngle, List<Globe> globes,
        List<Sight> sights) {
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
    private static final Map<Integer, Double> TURNED_AT_START = new ConcurrentHashMap<>();

    /**
     * A planet in sight. {@code toLevel} turns and moves a ball of radius 1 with the planet's own axes to where it is
     * seen from the camera, along the level's axes; {@code sun} is where the sun is from it, along its own axes;
     * {@code own} is true for the one the camera is at.
     */
    public record Globe(int body, Matrix4f toLevel, Vector3f sun, boolean own) {
    }

    /**
     * Where a planet is seen from. {@code eye} is where the camera is from the planet's middle, in metres along the
     * planet's own axes; {@code toLevel} turns those into the level's; {@code sun} is where the sun is, along the
     * planet's axes; {@code own} is true for the one the camera is at.
     */
    public record Sight(int body, Vector3d eye, Quaterniond toLevel, Vector3f sun, boolean own) {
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
            return new SpaceView(1, 1, matrix(toLevel.mul(NOON, new Quaterniond())), 0,
                    globes(orbits, place, toLevel, Double.NEGATIVE_INFINITY), sights(core, place, toLevel));
        }
        LocalSkies.Place here = LocalSkies.exactly(camera.x, camera.z);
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
        double share = Outside.shareAt(altitude);
        return new SpaceView(share, planet.hasAir() ? share : 1, matrix(tilt), (float) turned,
                globes(orbits, place, toLevel, horizon), sights(core, place, toLevel));
    }

    /**
     * Where something at {@code at} in the level, turned by {@code turn} there, is at the planet it belongs to: from the
     * planet's middle, along the planet's own axes, which turn with it. Null where there is no planet.
     */
    public static AtPlanet atPlanet(Level level, Vec3 at, Quaterniond turn) {
        SpaceView view = at(level, at, 1);
        if (view == null) {
            return null;
        }
        Sight own = view.sights.stream().filter(Sight::own).findFirst().orElseThrow();
        return new AtPlanet(own.body, own.eye, own.toLevel.conjugate(new Quaterniond()).mul(turn), own.toLevel);
    }

    /** See {@link #atPlanet}. {@code toLevel} turns the planet's axes into the level's there. */
    public record AtPlanet(int body, Vector3d place, Quaterniond turn, Quaterniond toLevel) {
    }

    /** Turns the own axes of {@code body} into those of space, when the planets' clock says {@code planets}. */
    public static Quaterniond toSpace(NativeCore core, Body body, double planets) {
        return new Quaterniond().rotationY(2 * Math.PI * ((planets / body.day()) % 1) + turnedAtStart(core, body));
    }

    private static List<Sight> sights(NativeCore core, SpacePlace place, Quaterniond toLevel) {
        List<Sight> sights = new ArrayList<>();
        for (Body body : core.orbits().bodies()) {
            double planets = place.clock().planets();
            Quaterniond toSpace = toSpace(core, body, planets);
            Quaterniond back = toSpace.conjugate(new Quaterniond());
            Vector3d eye = back.transform(new Vector3d(place.place())
                    .sub(SpacePlace.centre(core.orbits(), body.index(), planets)));
            Vector3d sun = back.transform(new Vector3d(1, 0, 0));
            sights.add(new Sight(body.index(), eye, toLevel.mul(toSpace, new Quaterniond()), new Vector3f(sun),
                    body.index() == place.body()));
        }
        return sights;
    }

    /** How far a planet has turned about its axis when the planets' clock is at 0. */
    private static double turnedAtStart(NativeCore core, Body body) {
        return TURNED_AT_START.computeIfAbsent(body.index(), index -> {
            double middle = body.cells() / 2.0;
            int face = PlanetFace.E1.id();
            double[] own = core.far().directions(body.cells(), face, middle, middle);
            SpaceState there = core.orbits().toSpace(index, new OverGround(face, middle, 0, middle, 0, 0, 0),
                    SpaceClock.START).state();
            return Math.atan2(there.x(), there.z()) - Math.atan2(own[0], own[2]);
        });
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
