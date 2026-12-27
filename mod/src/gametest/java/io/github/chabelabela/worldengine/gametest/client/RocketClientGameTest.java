package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.ship.Navigator;
import io.github.chabelabela.worldengine.client.ship.OrbitReadout;
import io.github.chabelabela.worldengine.client.ship.Panel;
import io.github.chabelabela.worldengine.client.space.GlobeRenderer;
import io.github.chabelabela.worldengine.client.space.MapScreen;
import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.nativebridge.Conic;
import io.github.chabelabela.worldengine.nativebridge.OverGround;
import io.github.chabelabela.worldengine.nativebridge.PlanetBiome;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.nav.Course;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * The exit test of M3: a crude rocket is flown by hand from the ground into orbit, stays there through time warp and
 * through leaving the game and coming back, and lands again. The pilot has the keys and what the panel, the marks and
 * the map tell, and nothing else.
 */
public class RocketClientGameTest extends AboardClientGameTest {
    /** A key is let go this many ticks before the ship would be where it should. */
    private static final double LEAD = 6;
    /** Closer than this, in radians, is good enough. */
    private static final double AIM = 0.02;
    /** Where a rocket can land. */
    private static final Set<PlanetBiome> DRY = EnumSet.of(PlanetBiome.PLAINS, PlanetBiome.DESERT, PlanetBiome.TUNDRA,
            PlanetBiome.SAVANNA, PlanetBiome.BARREN);
    private final Set<Integer> held = new HashSet<>();
    private double lastLean;
    private double lastRoll;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        TestWorldSave save;
        Conic orbit;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            save = singleplayer.getWorldSave();
            command("gamerule advance_time true");
            context.runOnClient(minecraft -> minecraft.options.renderDistance().set(8));
            rocket();
            command("gamemode survival @a");
            suitUp();
            context.waitFor(minecraft -> GlobeRenderer.knows(0) && GlobeRenderer.knows(1), TIMEOUT);
            sit();
            context.takeScreenshot("worldengine-rocket-1-pad");
            ascend();
            orbit = intoOrbit();
            warp(orbit);
        }
        try (TestSingleplayerContext again = save.open()) {
            server = again.getServer();
            comeBack(orbit);
            waitForLand();
            land();
        }
    }

    static void check(boolean right, String what) {
        if (!right) {
            throw new AssertionError(what);
        }
    }

    private void sit() {
        for (int t = 0; t < 5; t++) {
            context.runOnClient(minecraft -> {
                var way = frame(minecraft).toWorld(new Vec3(0.5, 3.4, 0.5))
                        .subtract(minecraft.player.getEyePosition()).normalize();
                minecraft.player.setYRot((float) Math.toDegrees(Math.atan2(-way.x, way.z)));
                minecraft.player.setXRot((float) -Math.toDegrees(Math.asin(way.y)));
            });
            context.waitTick();
        }
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitFor(minecraft -> SeatEntity.of(minecraft.player) != null, TIMEOUT);
        context.waitTicks(5);
    }

    // ------------------------------------------------------------------------------------------------ hands

    Navigator.Fix fix() {
        return context.computeOnClient(minecraft -> Navigator.fix(1));
    }

    Course course() {
        return context.computeOnClient(minecraft -> Navigator.course());
    }

    void press(int key) {
        context.getInput().pressKey(key);
    }

    /** Holds {@code key} or lets it go. */
    void hold(int key, boolean down) {
        if (down && held.add(key)) {
            context.getInput().holdKey(key);
        } else if (!down && held.remove(key)) {
            context.getInput().releaseKey(key);
        }
    }

    /** So many ticks ahead of what it sees the pilot steers; on a slow line it must be more. */
    double lead() {
        return LEAD;
    }

    /** For a tick, turns the ship so that its engines push {@code way}, in space; returns how far off it is, in radians. */
    double steer(Navigator.Fix fix, Vector3d way) {
        Vector3d there = fix.turn().transformInverse(way.normalize(new Vector3d()));
        double off = Math.acos(Math.clamp(there.y, -1, 1));
        double side = Math.max(1.0e-9, Math.hypot(there.x, there.z));
        // Leaning back turns the ship's up towards its south, rolling right towards its east.
        double lean = off * there.z / side;
        double roll = off * there.x / side;
        double leans = lean + (lean - lastLean) * lead();
        double rolls = roll + (roll - lastRoll) * lead();
        lastLean = lean;
        lastRoll = roll;
        hold(InputConstants.KEY_S, leans > AIM);
        hold(InputConstants.KEY_W, leans < -AIM);
        hold(InputConstants.KEY_C, rolls > AIM);
        hold(InputConstants.KEY_Z, rolls < -AIM);
        context.waitTick();
        return off;
    }

    /** Moves the throttle towards {@code wanted}, 0 to 1. */
    void throttle(double wanted) {
        double now = context.computeOnClient(minecraft -> Panel.read().throttle());
        hold(InputConstants.KEY_SPACE, wanted > now + 0.03);
        hold(InputConstants.KEY_LCONTROL, wanted < now - 0.03);
    }

    /** Turns the engine off, and lets go of all keys: first of those for the throttle, or it goes up again. */
    void cut() {
        hold(InputConstants.KEY_SPACE, false);
        hold(InputConstants.KEY_LCONTROL, false);
        press(InputConstants.KEY_X);
        letGo();
    }

    void letGo() {
        for (int key : List.copyOf(held)) {
            hold(key, false);
        }
        context.waitTicks(3);
    }

    /** East at a place: the way the planet turns. */
    static Vector3d east(Vector3d up) {
        return new Vector3d(0, 1, 0).cross(up).normalize();
    }

    static Vector3d up(Navigator.Fix fix) {
        return fix.place().normalize();
    }

    // ------------------------------------------------------------------------------------------------ up

    /** Straight up at first, then more and more to the east, until the panel says it will get high enough. */
    private void ascend() {
        double top = 0;
        for (int t = 0;; t++) {
            check(t < 3_000, "it gets up: " + top);
            Navigator.Fix fix = fix();
            top = fix.altitude();
            throttle(1);
            Course course = course();
            if (course != null && course.path().apoapsis() - fix.about().radius() > 3_000) {
                break;
            }
            double tilt = Math.toRadians(80) * Math.sqrt(Math.clamp((fix.altitude() - 250) / 1_200, 0, 1));
            Vector3d up = up(fix);
            steer(fix, new Vector3d(up).mul(Math.cos(tilt)).add(east(up).mul(Math.sin(tilt))));
            if (t == 100 || t == 260) {
                context.takeScreenshot("worldengine-rocket-2-up-" + t);
            }
        }
        cut();
        WorldEngineMod.LOGGER.info("Rocket: engines off at {} m, {}", top, fix().state().speed());
        context.takeScreenshot("worldengine-rocket-3-engines-off");
    }

    /** Coasts to the highest point, and there burns along until the lowest is high enough, too. */
    private Conic intoOrbit() {
        int late = 0;
        for (int t = 0;; t++) {
            check(t < 4_000, "it gets to its highest point");
            Navigator.Fix fix = fix();
            Vector3d up = up(fix);
            Vector3d along = fix.velocity().sub(new Vector3d(up).mul(fix.climb()));
            double off = steer(fix, along.normalize().sub(new Vector3d(up).mul(fix.climb() / 60)));
            if (course() == null || !course().reaches(course().path().untilApoapsis())
                    || course().path().untilApoapsis() < 3 || fix.climb() < 0) {
                // Where the server runs behind, it takes the ship a few seconds more to come to rest.
                check(fix.orbiting() && late++ < 200, "ready to burn: " + off + " off, " + fix.altitude() + " m");
                if (off < 0.3) {
                    break;
                }
            }
        }
        for (int t = 0;; t++) {
            check(t < 600, "it gets into orbit: " + course());
            Navigator.Fix fix = fix();
            if (course().path().periapsis() - fix.about().radius() > 2_600) {
                break;
            }
            throttle(1);
            Vector3d up = up(fix);
            Vector3d along = fix.velocity().sub(new Vector3d(up).mul(fix.climb()));
            steer(fix, along.normalize().sub(new Vector3d(up).mul(fix.climb() / 60)));
        }
        cut();
        context.waitTicks(20);
        context.takeScreenshot("worldengine-rocket-4-in-orbit");
        Course course = course();
        check(course.closed() && course.end() == Course.End.NONE, "it stays up: " + course);
        readouts();
        press(InputConstants.KEY_M);
        context.waitForScreen(MapScreen.class);
        context.waitTicks(3);
        context.takeScreenshot("worldengine-rocket-5-map");
        press(InputConstants.KEY_M);
        context.waitTicks(3);
        return real();
    }

    /** The ship's orbit as the core has it from the server's own numbers. */
    private Conic real() {
        return server.computeOnServer(s -> {
            ShipMotion m = ship(s).inOrbit();
            return WorldEngineMod.core().orbits().conic(ship(s).orbit().body(), new SpaceState(m.x(), m.y(), m.z(),
                    m.vx(), m.vy(), m.vz()));
        });
    }

    /** What the panel says of the highest and the lowest point is right to 0.1%. */
    private void readouts() {
        List<OrbitReadout.Line> lines = context.computeOnClient(minecraft -> OrbitReadout.orbit(Navigator.fix(1),
                Navigator.course()));
        double radius = Planets.HOME.radius();
        Conic real = real();
        near(said(lines.get(0)), real.apoapsis() - radius, "apoapsis");
        near(said(lines.get(1)), real.periapsis() - radius, "periapsis");
    }

    /** "1,234 m  1:23" or "12.34 km  1:23", in metres. */
    private static double said(OrbitReadout.Line line) {
        String[] words = line.value().getString().split(" +");
        return Double.parseDouble(words[0].replace(",", "")) * (words[1].equals("km") ? 1_000 : 1);
    }

    private static void near(double said, double real, String what) {
        WorldEngineMod.LOGGER.info("Rocket: {} is {} m, the panel says {}", what, real, said);
        check(Math.abs(said - real) <= 1.0e-3 * real, what + " is " + real + " m, but the panel says " + said);
    }

    // ------------------------------------------------------------------------------------------------ there

    /** Once round and more, a hundred times as fast, and nothing has changed. */
    private void warp(Conic orbit) {
        for (int i = 0; i < 6; i++) {
            press(InputConstants.KEY_PERIOD);
        }
        context.waitTicks(4);
        double from = fix().clock().ships();
        context.waitTicks(20);
        check(fix().warp() == 100, "time is warped: " + fix().warp());
        context.takeScreenshot("worldengine-rocket-6-warp");
        context.waitTicks((int) (orbit.period() / 5) + 10);
        for (int i = 0; i < 6; i++) {
            press(InputConstants.KEY_COMMA);
        }
        context.waitTicks(10);
        check(fix().warp() == 1, "no longer: " + fix().warp());
        double gone = fix().clock().ships() - from;
        check(gone > orbit.period(), "once round: " + gone + " s of " + orbit.period());
        same(orbit, real());
    }

    private static void same(Conic was, Conic is) {
        check(Math.abs(is.apoapsis() - was.apoapsis()) < 0.01 && Math.abs(is.periapsis() - was.periapsis()) < 0.01,
                "the same orbit: " + is + ", was " + was);
    }

    /** The world is opened again: the ship is on its orbit, and the pilot in their seat, as when they left. */
    private void comeBack(Conic orbit) {
        context.waitFor(minecraft -> minecraft.player != null && Navigator.fix(1) != null
                && Navigator.fix(1).orbiting(), TIMEOUT);
        context.waitFor(minecraft -> SeatEntity.of(minecraft.player) != null, TIMEOUT);
        context.waitTicks(20);
        context.takeScreenshot("worldengine-rocket-7-back-in-the-game");
        check(context.computeOnClient(minecraft -> Riding.ship(minecraft.player)) == id, "aboard");
        check(fix().flying(), "with the keys in hand");
        same(orbit, real());
        readouts();
    }

    // ------------------------------------------------------------------------------------------------ down

    /** Waits for dry ground without many trees, as a pilot does with the map open: with time warped until it is near. */
    private void waitForLand() {
        long seed = server.computeOnServer(s -> s.overworld().getSeed());
        for (int i = 0; i < 3; i++) {
            press(InputConstants.KEY_PERIOD);
        }
        for (int t = 0; !goodGround(fix(), 4_000, seed); t++) {
            check(t < 3_000, "there is land to land on");
            context.waitTick();
        }
        for (int i = 0; i < 3; i++) {
            press(InputConstants.KEY_COMMA);
        }
        for (int t = 0; !goodGround(fix(), 0, seed); t++) {
            check(t < 1_000, "it gets to that land");
            Navigator.Fix fix = fix();
            steer(fix, overGround(fix).negate()); // turned to brake by then
        }
        context.takeScreenshot("worldengine-rocket-8-land-ahead");
    }

    /** How the ship moves over the ground, which turns with the planet. */
    static Vector3d overGround(Navigator.Fix fix) {
        return fix.velocity().sub(new Vector3d(0, 2 * Math.PI / fix.about().day() * fix.clock().pace(), 0)
                .cross(fix.place()));
    }

    /** Whether it would come down well if it braked {@code later} metres from here. */
    private static boolean goodGround(Navigator.Fix fix, double later, long seed) {
        Vector3d over = overGround(fix);
        double far = over.lengthSquared() / 2 / 14 + 60 + later;
        Vector3d there = fix.place().add(over.normalize(far)).normalize(fix.about().radius());
        OverGround on = WorldEngineMod.core().orbits().toSurface(fix.body(), new SpaceState(there.x, there.y, there.z,
                0, 0, 0), fix.clock());
        var layout = Planets.HOME.layout();
        PlanetFace face = PlanetFace.fromId(on.face());
        for (int dx = -160; dx <= 160; dx += 40) {
            for (int dz = -160; dz <= 160; dz += 40) {
                var ground = PlanetTerrain.at(Mth.floor(layout.faceOriginX(face) + on.x()) + dx,
                        Mth.floor(layout.faceOriginZ(face) + on.z()) + dz, seed);
                if (ground == null || ground.height() < 2 || !DRY.contains(ground.biome())) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Brakes, falls, and touches down on the engines. */
    private void land() {
        double strongest = server.computeOnServer(s -> 4.0e6 / ship(s).mass().mass());
        double fastest = 0;
        for (int t = 0;; t++) {
            check(t < 12_000, "it comes down");
            Navigator.Fix fix = fix();
            Vector3d up = up(fix);
            Vector3d over = overGround(fix);
            double high = height(fix);
            double down = -over.dot(up);
            if (high < 1.5 || high < 6 && down < 0.3) {
                WorldEngineMod.LOGGER.info("Rocket: touches down with {} m/s after {} ticks, {} at most", over.length(),
                        t, fastest);
                check(over.length() < 4, "softly: " + over.length());
                break;
            }
            fastest = Math.max(fastest, over.length());
            double g = fix.about().mu() / fix.state().distance() / fix.state().distance();
            double brake = 0.35 * (strongest - g);
            double fall = Math.max(1.5, Math.sqrt(2 * brake * Math.max(high - 8, 0)));
            // First to a stop over the ground, then down as fast as there is room to brake.
            Vector3d wanted = new Vector3d(up).mul(-fall).sub(over).add(new Vector3d(up).mul(g
                    + (down > fall - 3 && fall > 1.5 ? brake : 0)));
            if (wanted.dot(up) < 2) {
                wanted.add(new Vector3d(up).mul(2 - wanted.dot(up))); // never upside down
            }
            double off = steer(fix, wanted);
            throttle(off > 0.5 ? 0 : wanted.length() / strongest);
            if (t == 60 || t % 400 == 399) {
                context.takeScreenshot("worldengine-rocket-9-down-" + t);
                WorldEngineMod.LOGGER.info("Rocket: {} m high, {} m/s over the ground, {} down", high, over.length(),
                        down);
            }
        }
        cut();
        context.waitTicks(100);
        context.takeScreenshot("worldengine-rocket-10-landed");
        context.runOnClient(minecraft -> minecraft.options.setCameraType(CameraType.THIRD_PERSON_BACK));
        context.waitTicks(5);
        context.takeScreenshot("worldengine-rocket-11-landed-outside");
        context.runOnClient(minecraft -> minecraft.options.setCameraType(CameraType.FIRST_PERSON));
        check(context.computeOnClient(minecraft -> minecraft.player.isAlive()
                && Riding.ship(minecraft.player) == id), "the pilot is well");
        check(server.computeOnServer(s -> {
            ShipMotion m = ship(s).motion();
            return ship(s).orbit() == null && Math.sqrt(m.vx() * m.vx() + m.vy() * m.vy() + m.vz() * m.vz()) < 1;
        }), "the rocket has landed");
        check(server.computeOnServer(s -> ShipHost.of(s.overworld()).failure() == null), "physics runs");
    }

    /** How far the engines are above the ground, as the panel says; in orbit, above the sea. */
    private double height(Navigator.Fix fix) {
        if (fix.orbiting()) {
            return fix.altitude();
        }
        return server.computeOnServer(s -> {
            var at = ship(s).frame().toWorld(new Vec3(0.5, 0, 0.5));
            BlockPos below = BlockPos.containing(at);
            return s.overworld().isLoaded(below) ? at.y - s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING,
                    below.getX(), below.getZ()) : fix.altitude();
        });
    }
}
