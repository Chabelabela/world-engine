package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.ship.Navigator;
import io.github.chabelabela.worldengine.client.space.GlobeRenderer;
import io.github.chabelabela.worldengine.client.space.MapScreen;
import io.github.chabelabela.worldengine.nativebridge.Conic;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.CircularOrbit;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.nav.Course;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.phys.Vec3;

/** What a pilot reads of their orbit (M3d): the panel, the marks, the map, and the keys for the map and time warp. */
public class MapClientGameTest extends AboardClientGameTest {
    private static final int OVER_X = Planets.HOME.layout().faceOriginX(PlanetFace.E1) + 6_000;
    private static final int OVER_Z = Planets.HOME.layout().faceOriginZ(PlanetFace.E1) + 5_000;
    private static final int HOME = Planets.ALL.indexOf(Planets.HOME);
    private static final int MOON = Planets.ALL.indexOf(Planets.MOON);

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            command("gamerule send_command_feedback false");
            command("gamerule advance_time true"); // or neither the planets turn nor the moon goes round
            context.runOnClient(minecraft -> minecraft.options.renderDistance().set(8));
            buildShip(OVER_X, 260, OVER_Z, () -> {
                command("setblock %d %d %d worldengine:control_seat[facing=west]", OVER_X + 1, 260, OVER_Z + 2);
                command("setblock %d %d %d worldengine:thruster[facing=down]", OVER_X + 1, 258, OVER_Z);
                command("setblock %d %d %d worldengine:reaction_wheel", OVER_X - 1, 258, OVER_Z);
                command("setblock %d %d %d worldengine:endless_tank", OVER_X, 257, OVER_Z);
            });
            suitUp();
            context.waitFor(minecraft -> GlobeRenderer.knows(HOME) && GlobeRenderer.knows(MOON), TIMEOUT);
            onFoot();
            // Rising a little, so that it is a while in falling.
            server.runOnServer(s -> ShipHost.of(s.overworld()).setMotion(id, new ShipMotion(OVER_X,
                    LevelShape.SEA_LEVEL + 400, OVER_Z, 0, 0, 0, 1, 0, 14, 0, 0, 0, 0)));
            context.waitTicks(10);
            sitDown();
            climb();
            inOrbit();
            warpKeys();
            toTheMoon();
        }
    }

    /** On the ground the map shows where one is, and no course. */
    private void onFoot() {
        press(InputConstants.KEY_M);
        context.waitForScreen(MapScreen.class);
        context.waitTicks(3);
        context.takeScreenshot("worldengine-map-1-on-foot");
        press(InputConstants.KEY_M);
        context.waitFor(minecraft -> minecraft.gui.screen() == null, 40);
    }

    /** On the way up, the panel says how high the ship will get, and that is about how high it gets. */
    private void climb() {
        server.runOnServer(s -> ShipHost.of(s.overworld()).setMotion(id, new ShipMotion(OVER_X,
                LevelShape.SEA_LEVEL + 400, OVER_Z, 0, 0, 0, 1, 60, 115, 0, 0, 0, 0)));
        context.waitTicks(40);
        Course course = course();
        if (course == null || course.end() != Course.End.GROUND || !(course.after() > 20 && course.after() < 60)) {
            throw new AssertionError("the ship's course: " + course);
        }
        double said = course.path().apoapsis() - Planets.HOME.radius();
        context.takeScreenshot("worldengine-map-2-panel-on-the-way-up");
        press(InputConstants.KEY_M);
        context.waitForScreen(MapScreen.class);
        context.waitTicks(3);
        context.takeScreenshot("worldengine-map-3-on-the-way-up");
        press(InputConstants.KEY_M);
        double highest = 0;
        double now = altitude();
        while (now > highest) {
            highest = now;
            context.waitTicks(5);
            now = altitude();
        }
        // Less what is left of the air takes: the panel knows nothing of that.
        if (highest < 900 || highest > 1_500 || highest > said + 6 || highest < said - 30) {
            throw new AssertionError("the ship got " + highest + " m up, not " + said);
        }
    }

    private double altitude() {
        return server.computeOnServer(s -> ship(s).frame().toWorld(new Vec3(0.5, 2, 0.5)).y - LevelShape.SEA_LEVEL);
    }

    /** In orbit, the numbers are those of the core, to 0.1%. */
    private void inOrbit() {
        orbit(HOME, new Vec3(1, 0.5, 0.4), 3_000, 1.12);
        context.takeScreenshot("worldengine-map-4-panel-in-orbit");
        double[] here = context.computeOnClient(minecraft -> numbers(Navigator.course().path()));
        double[] there = server.computeOnServer(s -> {
            ShipMotion m = ship(s).inOrbit();
            return numbers(WorldEngineMod.core().orbits().conic(HOME, new SpaceState(m.x(), m.y(), m.z(), m.vx(),
                    m.vy(), m.vz())));
        });
        for (int i = 0; i < here.length; i++) {
            if (Math.abs(here[i] - there[i]) > 1.0e-3 * Math.abs(there[i])) {
                throw new AssertionError("number " + i + " of the orbit is " + here[i] + ", but really " + there[i]);
            }
        }
        press(InputConstants.KEY_M);
        context.waitForScreen(MapScreen.class);
        context.waitTicks(3);
        context.takeScreenshot("worldengine-map-5-in-orbit");
        // The pilot's keys fly the ship from there, too.
        context.getInput().holdKeyFor(InputConstants.KEY_SPACE, 6);
        context.waitTicks(6);
        double throttle = server.computeOnServer(s -> (double) ship(s).throttle());
        if (!(throttle > 0.1)) {
            throw new AssertionError("the throttle is at " + throttle);
        }
        context.takeScreenshot("worldengine-map-6-engines-on");
        press(InputConstants.KEY_X);
        context.waitTicks(6);
        if (server.computeOnServer(s -> ship(s).throttle()) != 0) {
            throw new AssertionError("the throttle isn't cut");
        }
        press(InputConstants.KEY_M);
        context.waitTicks(3);
    }

    /** Above and below the lowest and highest point, and how long a turn takes. */
    private static double[] numbers(Conic path) {
        return new double[] {path.periapsis() - Planets.HOME.radius(), path.apoapsis() - Planets.HOME.radius(),
            path.period()};
    }

    /** Two steps faster, one back, by the keys; and by the map's button. */
    private void warpKeys() {
        press(InputConstants.KEY_PERIOD);
        press(InputConstants.KEY_PERIOD);
        assertWarp(5);
        context.takeScreenshot("worldengine-map-7-warp");
        press(InputConstants.KEY_COMMA);
        assertWarp(2);
        press(InputConstants.KEY_M);
        context.waitForScreen(MapScreen.class);
        context.waitTicks(3);
        context.clickScreenButton("×50");
        assertWarp(50);
        context.takeScreenshot("worldengine-map-8-warp");
        context.clickScreenButton("×1");
        assertWarp(1);
        press(InputConstants.KEY_M);
        context.waitTicks(3);
    }

    private void assertWarp(double wanted) {
        context.waitTicks(8);
        double server = this.server.computeOnServer(s -> ShipHost.of(s.overworld()).time().warp());
        double client = context.computeOnClient(minecraft -> Navigator.fix(1).warp());
        if (server != wanted || client != wanted) {
            throw new AssertionError("time goes " + server + " times as fast, the client says " + client + ", wanted "
                    + wanted);
        }
    }

    /** On a course that meets the moon, the map says so, and shows how it goes on there. */
    private void toTheMoon() {
        NativeOrbits orbits = WorldEngineMod.core().orbits();
        double far = 60_750;
        double low = Planets.HOME.radius() + 3_000;
        double faster = Math.sqrt(2 * far / (low + far)); // than in a circle
        double[] angles = new double[1];
        boolean found = false;
        for (int degrees = 0; degrees < 360 && !found; degrees += 2) {
            double angle = Math.toRadians(degrees);
            angles[0] = angle;
            found = server.computeOnServer(s -> {
                ShipMotion m = shot(orbits, angles[0], faster);
                Course course = Course.of(orbits, HOME, new SpaceState(m.x(), m.y(), m.z(), m.vx(), m.vy(), m.vz()),
                        ShipHost.of(s.overworld()).clock());
                return course.end() == Course.End.SPHERE && course.after() < 700
                        && course.next(orbits).end() == Course.End.SPHERE;
            });
        }
        if (!found) {
            throw new AssertionError("no way to the moon");
        }
        server.runOnServer(s -> ShipHost.of(s.overworld()).putInOrbit(id, HOME, shot(orbits, angles[0], faster)));
        context.waitTicks(30);
        press(InputConstants.KEY_M);
        context.waitForScreen(MapScreen.class);
        context.waitTicks(3);
        Course course = course();
        if (course.end() != Course.End.SPHERE || course.into() != MOON) {
            throw new AssertionError("the course doesn't meet the moon: " + course);
        }
        context.takeScreenshot("worldengine-map-9-to-the-moon");
        context.runOnClient(minecraft -> ((MapScreen) minecraft.gui.screen()).nextFocus());
        context.waitTicks(3);
        context.takeScreenshot("worldengine-map-10-around-the-moon");
        context.runOnClient(minecraft -> ((MapScreen) minecraft.gui.screen()).nextFocus());
        context.waitTicks(3);
        context.takeScreenshot("worldengine-map-11-around-the-ship");
        press(InputConstants.KEY_M);
        context.waitTicks(3);
    }

    private static ShipMotion shot(NativeOrbits orbits, double angle, double faster) {
        ShipMotion c = CircularOrbit.of(orbits.body(HOME), new Vec3(Math.cos(angle), 0, Math.sin(angle)), 3_000,
                new double[] {0, 0, 0, 1});
        return new ShipMotion(c.x(), c.y(), c.z(), c.qx(), c.qy(), c.qz(), c.qw(), c.vx() * faster, c.vy() * faster,
                c.vz() * faster, 0, 0, 0);
    }

    /** Puts the ship over the point of {@code body} that way from it, {@code faster} than in a circular orbit. */
    private void orbit(int body, Vec3 way, double altitude, double faster) {
        server.runOnServer(s -> {
            ShipMotion c = CircularOrbit.of(WorldEngineMod.core().orbits().body(body), way.normalize(), altitude,
                    new double[] {0, 0, 0, 1});
            ShipHost.of(s.overworld()).putInOrbit(id, body, new ShipMotion(c.x(), c.y(), c.z(), c.qx(), c.qy(), c.qz(),
                    c.qw(), c.vx() * faster, c.vy() * faster, c.vz() * faster, 0, 0, 0));
        });
        context.waitTicks(30);
    }

    private Course course() {
        return context.computeOnClient(minecraft -> Navigator.course());
    }

    private void press(int key) {
        context.getInput().pressKey(key);
        context.waitTick();
    }
}
