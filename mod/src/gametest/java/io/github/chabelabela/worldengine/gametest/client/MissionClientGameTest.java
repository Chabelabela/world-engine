package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.client.ship.HoldRing;
import io.github.chabelabela.worldengine.client.ship.Navigator;
import io.github.chabelabela.worldengine.client.ship.Panel;
import io.github.chabelabela.worldengine.client.ship.PilotSeat;
import io.github.chabelabela.worldengine.client.ship.PlannedBurn;
import io.github.chabelabela.worldengine.client.space.MapScreen;
import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.nativebridge.Conic;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.OverGround;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.nav.Burn;
import io.github.chabelabela.worldengine.ship.nav.Course;
import io.github.chabelabela.worldengine.ship.nav.Warps;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import java.util.List;
import java.util.Locale;
import java.util.function.DoubleUnaryOperator;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * The Ultimate Test (M5h): one player builds a rocket, flies it from the ground into orbit and to the moon, lands there,
 * gets out and walks about, gets back in and flies home, without ever leaving the game, without teleports, and with
 * nothing but keys, mouse, map and panel.
 */
public class MissionClientGameTest extends RocketClientGameTest {
    private static final int HOME = 0;
    private static final int MOON = 1;
    /** How high it goes round home, and round the moon, in metres. */
    private static final double PARKING = 3_000;
    private static final double ROUND_MOON = 1_700;
    /** How far down it comes in one piece on the engine: from here it looks for even ground. */
    private static final double LOW = 260;
    /**
     * The lowest point of the way home, over the sea, if there were no air: deep enough in it to be caught, and so high
     * that the cabin is slow enough for its parachutes at 600 to 700 m, above every mountain. From 800 m on it may skip out of the air once.
     */
    private static final double ENTRY = 750;
    /** The middle of what the open door leaves of its doorway, which it stands in on one side. */
    private static final double DOORWAY = 0.6;
    private int pictures;
    private double farthest;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            mission();
        }
    }

    void mission() {
        command("gamerule advance_time true");
        command("difficulty peaceful");
        context.runOnClient(minecraft -> minecraft.options.renderDistance().set(8));
        build();
        sit();
        command("gamemode survival @a");
        suitUp();
        command("item replace entity @a weapon.mainhand with minecraft:white_banner");
        context.waitTicks(20);
        together("pad");
        picture("pad");
        outside("pad-outside", 30, 10);
        toOrbit();
        toTheMoon();
        down();
        walk();
        offTheMoon();
        homewards();
        comeDown();
    }

    /** With more players than this one, they wait for each other here. */
    void together(String where) {
    }

    long seed() {
        return server.computeOnServer(s -> s.overworld().getSeed());
    }

    void healthy() {
        check(server.computeOnServer(s -> ShipHost.of(s.overworld()).failure() == null), "physics runs");
    }

    // ------------------------------------------------------------------------------------------------ the rocket

    /** The rocket that comes with the mod: two stages, and a cabin for two over a heat shield. */
    void build() {
        command("gamerule log_admin_commands false");
        command("gamerule send_command_feedback false");
        command("weather clear");
        command("time set 1000");
        command("gamemode creative @a");
        context.waitTicks(20);
        BlockPos core = context.computeOnClient(minecraft -> minecraft.level.getHeightmapPos(
                Heightmap.Types.MOTION_BLOCKING, minecraft.player.blockPosition()).above(15));
        command("execute positioned %d %d %d run function worldengine:moon_rocket", core.getX() - 8, core.getY() - 13,
                core.getZ());
        command("tp @a %.1f %d %.1f 90 40", core.getX() + 1.5, core.getY() + 1, core.getZ() + 0.5);
        context.waitTicks(10);
        command("worldengine ship assemble %d %d %d", core.getX(), core.getY(), core.getZ());
        context.waitFor(minecraft -> Riding.ship(minecraft.player) != 0, TIMEOUT);
        id = context.computeOnClient(minecraft -> Riding.ship(minecraft.player));
        context.waitFor(minecraft -> ClientShips.drawnHash(id).isPresent(), TIMEOUT);
        waitAboard();
    }

    // ------------------------------------------------------------------------------------------------ hands and eyes

    private static NativeOrbits orbits() {
        return WorldEngineMod.core().orbits();
    }

    private static double radius(int body) {
        return orbits().body(body).radius();
    }

    Panel panel() {
        return context.computeOnClient(minecraft -> Panel.read());
    }

    void say(String what, Object... args) {
        Navigator.Fix fix = fix();
        Course course = course();
        double r = radius(fix.body());
        Panel panel = panel();
        WorldEngineMod.LOGGER.info("Mission: {} [{}, {} m up, {} m/s{}{}]", String.format(Locale.ROOT, what, args),
                fix.body() == HOME ? "home" : "moon", Math.round(fix.altitude()), Math.round(fix.state().speed()),
                course == null ? "" : String.format(Locale.ROOT, ", %.0f to %.0f m, then %s", course.path().periapsis() - r,
                        course.path().apoapsis() - r, course.end()), panel == null ? "" : String.format(Locale.ROOT,
                        ", %.1f t, %d drops left, %s", panel.mass() / 1_000, panel.drops(), panel.stages()));
    }

    void picture(String name) {
        context.takeScreenshot(String.format("worldengine-mission-%02d-%s", ++pictures, name));
    }

    void outside(String name, double yaw, double pitch) {
        context.runOnClient(minecraft -> {
            minecraft.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            PilotSeat.turn(minecraft.player, yaw / 0.15, pitch / 0.15);
        });
        context.waitTicks(3);
        picture(name);
        context.runOnClient(minecraft -> {
            PilotSeat.turn(minecraft.player, -yaw / 0.15, -pitch / 0.15);
            minecraft.options.setCameraType(CameraType.FIRST_PERSON);
        });
        context.waitTick();
    }

    void sit() {
        for (int t = 0; t < 5; t++) {
            lookAt(new Vec3(0.5, 1.4, 0.5));
            context.waitTick();
        }
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitFor(minecraft -> SeatEntity.of(minecraft.player) != null, TIMEOUT);
        context.waitTicks(5);
    }

    /** Turns the player's head to {@code place} in the ship. */
    void lookAt(Vec3 place) {
        context.runOnClient(minecraft -> {
            Vec3 way = frame(minecraft).toWorld(place).subtract(minecraft.player.getEyePosition()).normalize();
            minecraft.player.setYRot((float) Math.toDegrees(Math.atan2(-way.x, way.z)));
            minecraft.player.setXRot((float) -Math.toDegrees(Math.asin(way.y)));
        });
    }

    /** Opens the ring, moves the mouse {@code (dx, dy)} from its middle, and lets go: the ship holds what is there. */
    private void choose(double dx, double dy) {
        context.getInput().holdKey(InputConstants.KEY_B);
        context.waitFor(minecraft -> HoldRing.isOpen(), 40);
        context.waitTick();
        context.getInput().moveCursor(0, 0.1); // the game takes no notice of the first move after it grabs the mouse
        context.waitTick();
        context.getInput().moveCursor(dx, dy);
        context.waitTicks(2);
        context.getInput().releaseKey(InputConstants.KEY_B);
        context.waitTicks(4);
    }

    /** Lets time go by until the ships' clock shows {@code until}, as fast as it may. */
    private void coast(double until) {
        double wished = 1;
        for (int t = 0;; t++) {
            check(t < 12_000, "the time comes: " + until);
            Navigator.Fix fix = fix();
            farthest = Math.max(farthest, fix.body() == HOME ? fix.altitude() : 0);
            double left = until - fix.clock().ships();
            if (left <= 0.05) {
                break;
            }
            // A second of the player's is what they need to slow down again.
            double most = 1;
            for (int step : Warps.STEPS) {
                most = step < left / 1.2 ? step : most;
            }
            if (t % 4 == 0 && Math.abs(fix.warp() - wished) < 0.01 && most != wished) {
                int steps = most > wished ? 1 : -1;
                press(steps > 0 ? InputConstants.KEY_PERIOD : InputConstants.KEY_COMMA);
                wished = Warps.step(wished, steps);
            } else if (t % 40 == 39) {
                wished = fix.warp(); // it may not be allowed to go that fast here
            }
            context.waitTick();
        }
        for (int t = 0; fix().warp() > 1; t++) {
            check(t < 100, "time goes as usual again");
            if (t % 4 == 0) {
                press(InputConstants.KEY_COMMA);
            }
            context.waitTick();
        }
    }

    // ------------------------------------------------------------------------------------------------ burns

    private Burn burn(Navigator.Fix fix, double at, double along, double normal) {
        SpaceState there = orbits().propagate(fix.body(), fix.state(), at - fix.clock().ships());
        return new Burn(fix.body(), at, there, along, normal, 0);
    }

    /** Plans {@code wanted} with the map's buttons and the mouse wheel. */
    private void plan(Burn wanted, String picture) {
        press(InputConstants.KEY_M);
        context.waitForScreen(MapScreen.class);
        context.waitTicks(2);
        if (context.computeOnClient(minecraft -> PlannedBurn.burn()) == null) {
            click(button(button -> button.getMessage().getString().equals("Plan a burn"), 0));
        }
        for (int row = 0; row < 3; row++) {
            double much = row == 0 ? 60 : 10;
            double little = row == 0 ? 5 : 1;
            for (int i = 0;; i++) {
                check(i < 200, "it can be set, row " + row);
                Burn burn = context.computeOnClient(minecraft -> PlannedBurn.burn());
                double off = row == 0 ? wanted.at() - burn.at() : row == 1 ? wanted.along() - burn.along()
                        : wanted.normal() - burn.normal();
                double size = Math.abs(off);
                if (size < little / 19) {
                    break;
                }
                int which = size > much / 2 ? off < 0 ? 0 : 3 : off < 0 ? 1 : 2;
                double[] at = button(button -> button.getMessage().getString().matches("[+-][0-9]+"), 4 * row + which);
                if (size > little / 2) {
                    click(at);
                } else {
                    context.getInput().setCursorPos(at[0], at[1]);
                    context.getInput().scroll(Math.signum(off));
                    context.waitTick();
                }
            }
        }
        context.waitTicks(2);
        if (picture != null) {
            picture(picture);
        }
        press(InputConstants.KEY_M);
        context.waitTicks(2);
    }

    private double[] button(java.util.function.Predicate<Button> is, int n) {
        return context.computeOnClient(minecraft -> {
            List<Button> buttons = minecraft.gui.screen().children().stream().filter(Button.class::isInstance)
                    .map(Button.class::cast).filter(b -> b.visible).filter(is).toList();
            check(buttons.size() > n, "there is a button");
            Button button = buttons.get(n);
            double scale = minecraft.getWindow().getGuiScale();
            return new double[] {(button.getX() + button.getWidth() / 2.0) * scale,
                (button.getY() + button.getHeight() / 2.0) * scale};
        });
    }

    private void click(double[] at) {
        context.getInput().setCursorPos(at[0], at[1]);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTick();
    }

    /** Turns the ship to the planned burn, waits until the panel says so, and burns until it says that it is done. */
    private void fly(String what) {
        double turnFrom = fix().clock().ships() + panel().begins() - 25;
        coast(turnFrom);
        choose(70, 70);
        double start = Double.NaN;
        for (int t = 0;; t++) {
            check(t < 4_000, "the burn is done");
            Panel panel = panel();
            boolean lit = !Double.isNaN(start);
            if (Double.isNaN(panel.left())) {
                break;
            }
            if (!lit && panel.begins() <= 0.1) {
                start = panel.left();
                lit = true;
            }
            if (lit) {
                check(panel.left() < start + 5, what + ": it gets less, not more: " + panel.left() + " of " + start);
                // The last bit gently: one tick may be worth more than what is left, and over a slow line the panel
                // shows what was left some ticks ago.
                double each = panel.push() / panel.mass() / 20;
                throttle(Math.clamp(panel.left() / each / 30, 0.05, 1));
            }
            context.waitTick();
        }
        cut();
        context.waitTicks(4);
        say("%s: burnt %.1f m/s", what, start);
    }

    /**
     * Tries burns along the way on this orbit until the map shows one after which the ship comes as near as {@code low} to
     * the middle of {@code into}, and corrects that by tenths of a metre per second.
     */
    private Burn seek(int into, double low, double from, double to, double step) {
        Navigator.Fix fix = fix();
        double period = course().path().period();
        double now = fix.clock().ships();
        for (double gain = from; gain <= to; gain += step) {
            double along = gain;
            DoubleUnaryOperator off = after -> nearest(fix, burn(fix, now + after, along, 0), into) - low;
            double last = Double.NaN;
            double lastAt = 0;
            for (double after = 70; after < period - 30; after += period / 90) {
                double here = off.applyAsDouble(after);
                if (last * here <= 0 && Math.abs(last - here) < 20_000) {
                    double a = lastAt;
                    double b = after;
                    for (int i = 0; i < 24; i++) {
                        double middle = (a + b) / 2;
                        double there = off.applyAsDouble(middle);
                        if (there * last > 0) {
                            a = middle;
                        } else {
                            b = middle;
                        }
                    }
                    return burn(fix, now + a, along, 0);
                }
                last = here;
                lastAt = after;
            }
        }
        throw new AssertionError("no way there");
    }

    /** How near to the middle of {@code into} the ship comes after {@code burn}, or NaN if it doesn't get there. */
    private static double nearest(Navigator.Fix fix, Burn burn, int into) {
        Course after = burn.after(orbits(), fix.clock());
        if (burn.body() == into) {
            return after.path().periapsis();
        }
        if (after.end() != Course.End.SPHERE || after.into() != into) {
            return Double.NaN;
        }
        return after.next(orbits()).path().periapsis();
    }

    /** Corrects the course until the ship comes as near as {@code low} to {@code into}, as well as that goes. */
    private void correct(int into, double low, String what) {
        for (int i = 0; i < 3 && correctOnce(into, low, what); i++) {
            context.waitTicks(5);
        }
    }

    /** Looks for the least burn, a minute from now, that does it, and flies it; false if there is nothing to correct. */
    private boolean correctOnce(int into, double low, String what) {
        Navigator.Fix fix = fix();
        double at = fix.clock().ships() + 60;
        Burn best = null;
        double least = Math.abs(nearest(fix, burn(fix, at, 0, 0), into) - low);
        say("%s: %.0f m off", what, least);
        if (least < 60) {
            return false;
        }
        least = Double.POSITIVE_INFINITY;
        for (int i = -60; i <= 60; i++) {
            for (int way = 0; way < 2; way++) {
                Burn burn = burn(fix, at, way == 0 ? 0.1 * i : 0, way == 0 ? 0 : 0.1 * i);
                double off = Math.abs(nearest(fix, burn, into) - low) + 20 * Math.abs(0.1 * i);
                if (off < least) {
                    least = off;
                    best = burn;
                }
            }
        }
        if (best == null || best.change().length() < 0.15) {
            return false;
        }
        plan(best, null);
        fly(what);
        return true;
    }

    /** Burns where the ship is highest, or lowest, so that it goes round at that height. */
    private void round(boolean highest, String picture) {
        Navigator.Fix fix = fix();
        Conic path = course().path();
        double after = highest ? path.untilApoapsis() : path.untilPeriapsis();
        Burn none = burn(fix, fix.clock().ships() + after, 0, 0);
        double wanted = Math.sqrt(fix.about().mu() / none.there().distance());
        plan(burn(fix, none.at(), wanted - none.there().speed(), 0), picture);
        fly("round");
    }

    // ------------------------------------------------------------------------------------------------ up

    /** Up from the ground, leaning over to the east, until the ship gets as high as {@code top}. */
    private void ascend(double top, double over, double most, String name) {
        double ground = fix().altitude();
        double strain = 0;
        for (int t = 0;; t++) {
            check(t < 4_000, "it gets up");
            Navigator.Fix fix = fix();
            Course course = course();
            if (course != null && course.path().apoapsis() - fix.about().radius() > top) {
                break;
            }
            strain = Math.max(strain, panel().strain());
            throttle(most);
            double lean = Math.toRadians(87) * Math.sqrt(Math.clamp((fix.altitude() - ground - 20) / over, 0, 1));
            Vector3d up = up(fix);
            steer(fix, new Vector3d(up).mul(Math.cos(lean)).add(east(up).mul(Math.sin(lean))));
            if (t == 60 || t == 200) {
                outside(name + "-" + t, 40, 5);
            }
        }
        cut();
        say("%s: engines off, %.2f of what its skin stands at most", name, strain);
    }

    private void toOrbit() {
        ascend(PARKING, 1_800, 0.55, "up");
        context.waitFor(minecraft -> Navigator.fix(1).orbiting() && Navigator.fix(1).altitude() > 2_450, TIMEOUT);
        int drops = panel().drops();
        press(InputConstants.KEY_V);
        context.waitTicks(12);
        check(panel().drops() == drops - 1, "the first stage is gone: " + panel().drops());
        outside("staged", 40, 20);
        round(true, "round-home");
        Course course = course();
        check(course.closed() && course.path().periapsis() > radius(HOME) + 2_450, "it is in orbit: " + course);
        picture("in-orbit");
    }

    // ------------------------------------------------------------------------------------------------ there

    private void toTheMoon() {
        double low = radius(MOON) + ROUND_MOON;
        Burn burn = null;
        for (int i = 0; burn == null; i++) {
            try {
                burn = seek(MOON, low, 76, 90, 2);
            } catch (AssertionError none) {
                check(i < 6, "there is a way to the moon");
                coast(fix().clock().ships() + 60);
            }
        }
        plan(burn, "to-the-moon");
        fly("to the moon");
        coast(fix().clock().ships() + 60);
        correct(MOON, low, "on the way there");
        arrive(MOON);
        picture("at-the-moon");
        say("at the moon");
        round(false, "round-the-moon");
        Course course = course();
        check(course.closed() && course.path().periapsis() > radius(MOON) + 900, "it is in orbit there: " + course);
        picture("moon-below");
    }

    private void arrive(int body) {
        for (int i = 0; fix().body() != body; i++) {
            check(i < 60, "it gets there");
            Course course = course();
            check(course.end() == Course.End.SPHERE && course.into() == body, "it is on its way: " + course);
            coast(fix().clock().ships() + Math.max(1, course.after() + 1));
        }
        context.waitTicks(5);
    }

    // ------------------------------------------------------------------------------------------------ down

    private void down() {
        // Low over a plain first, then to a stop over an even spot, and straight down.
        long seed = seed();
        Burn burn = towardsAPlain(seed, true);
        plan(burn == null ? towardsAPlain(seed, false) : burn, "down");
        fly("down");
        correct(MOON, radius(MOON) + LOW, "on the way down");
        press(InputConstants.KEY_G);
        coast(fix().clock().ships() + Math.max(0, course().path().untilPeriapsis() - 120));
        choose(-90, 0); // backwards
        double strongest = panel().push() / panel().mass();
        for (int t = 0;; t++) {
            check(t < 4_000, "it comes low over the plain");
            Navigator.Fix now = fix();
            // At the lowest point, over the middle of the plain, at the latest: there will be a place near there.
            if (!now.orbiting() && (now.altitude() < LOW + 40 && even(now, strongest, seed) || now.climb() > 0)) {
                break;
            }
            context.waitTick();
        }
        picture("even-ground-ahead");
        say("braking");
        press(InputConstants.KEY_B); // from here on by hand
        context.waitTicks(3);
        land();
    }

    /**
     * The burn that leads down to {@link #LOW} over the largest plain that the ship comes over within one round, by day
     * if so wished; null if there is none.
     */
    private Burn towardsAPlain(long seed, boolean byDay) {
        Navigator.Fix fix = fix();
        double mu = fix.about().mu();
        double low = radius(MOON) + LOW;
        double step = 3;
        Burn best = null;
        int longest = 0;
        int run = 0;
        double farthest = course().after(); // the map takes no burn that is later than that
        for (double wait = 60; wait < farthest; wait += step) {
            Burn burn = burn(fix, fix.clock().ships() + wait, 0, 0);
            double far = burn.there().distance();
            double half = Math.PI * Math.sqrt(Math.pow((far + low) / 2, 3) / mu);
            Vector3d there = new Vector3d(burn.there().x(), burn.there().y(), burn.there().z()).normalize(-low);
            // The sun is where x points to.
            boolean light = !byDay || there.x > 0.4 * low;
            run = light && unevenness(fix, there, wait + half, seed) <= 5 ? run + 1 : 0;
            if (run > longest) {
                longest = run;
                double middle = burn.at() - (run - 1) * step / 2;
                SpaceState from = burn(fix, middle, 0, 0).there();
                double slower = Math.sqrt(2 * mu * (1 / from.distance() - 1 / (from.distance() + low)));
                best = burn(fix, middle, slower - from.speed(), 0);
            }
        }
        WorldEngineMod.LOGGER.info("Mission: the plain is {} looks long, {}", longest, byDay ? "by day" : "anywhere");
        check(byDay || longest >= 3, "there is a plain to land on: " + longest);
        return longest >= 3 ? best : null;
    }

    /** Whether it would come to a stop over even ground if it braked now. */
    private static boolean even(Navigator.Fix fix, double strongest, long seed) {
        Vector3d over = overGround(fix);
        double far = over.lengthSquared() / 2 / (0.8 * strongest) + 40;
        return unevenness(fix, fix.place().add(over.normalize(far)), 0, seed) <= 5;
    }

    /** How uneven the ground under {@code there} about the body of {@code fix} will be {@code later}, in metres. */
    private static int unevenness(Navigator.Fix fix, Vector3d there, double later, long seed) {
        there = new Vector3d(there).normalize(fix.about().radius());
        OverGround on = orbits().toSurface(fix.body(), new SpaceState(there.x, there.y, there.z, 0, 0, 0),
                fix.clock().after(later));
        var layout = Planets.ALL.get(fix.body()).layout();
        PlanetFace face = PlanetFace.fromId(on.face());
        int lowest = Integer.MAX_VALUE;
        int highest = Integer.MIN_VALUE;
        for (int dx = -24; dx <= 24; dx += 8) {
            for (int dz = -24; dz <= 24; dz += 8) {
                var ground = PlanetTerrain.at(Mth.floor(layout.faceOriginX(face) + on.x()) + dx,
                        Mth.floor(layout.faceOriginZ(face) + on.z()) + dz, seed);
                if (ground == null) {
                    return Integer.MAX_VALUE;
                }
                lowest = Math.min(lowest, ground.height());
                highest = Math.max(highest, ground.height());
            }
        }
        return highest - lowest;
    }

    /**
     * The nearest place to where the ship is that is even enough for its legs, or the most even one there is within
     * reach, as a pilot would look for one.
     */
    private Vec3 evenGround() {
        return context.computeOnClient(minecraft -> {
            Vec3 middle = frame(minecraft).toWorld(new Vec3(0.5, 0, 0.5));
            int far = 40;
            int legs = 6;
            int size = 2 * (far + legs) + 1;
            int x0 = Mth.floor(middle.x) - far - legs;
            int z0 = Mth.floor(middle.z) - far - legs;
            int[] heights = new int[size * size];
            for (int i = 0; i < heights.length; i++) {
                heights[i] = minecraft.level.getHeight(Heightmap.Types.MOTION_BLOCKING, x0 + i % size, z0 + i / size);
            }
            double best = Double.MAX_VALUE;
            Vec3 there = middle;
            for (int z = legs; z < size - legs; z++) {
                for (int x = legs; x < size - legs; x++) {
                    int low = Integer.MAX_VALUE;
                    int high = Integer.MIN_VALUE;
                    for (int i = 0; i < (2 * legs + 1) * (2 * legs + 1); i++) {
                        int h = heights[(z - legs + i / (2 * legs + 1)) * size + x - legs + i % (2 * legs + 1)];
                        low = Math.min(low, h);
                        high = Math.max(high, h);
                    }
                    Vec3 at = new Vec3(x0 + x + 0.5, middle.y, z0 + z + 0.5);
                    double costs = at.distanceTo(middle) + 1_000 * Math.max(0, high - low - 1);
                    if (costs < best) {
                        best = costs;
                        there = at;
                    }
                }
            }
            return there;
        });
    }

    /** From above the ship's middle to {@code spot} in the level, along the ground, in space. */
    private Vector3d wayTo(Vec3 spot, Navigator.Fix fix) {
        Vec3 way = context.computeOnClient(minecraft -> {
            Vec3 off = spot.subtract(frame(minecraft).toWorld(new Vec3(0.5, 0, 0.5)));
            return frame(minecraft).turnToShip(new Vec3(off.x, 0, off.z));
        });
        return fix.turn().transform(new Vector3d(way.x, way.y, way.z));
    }

    private void land() {
        Vec3 spot = null;
        boolean itself = false;
        for (int t = 0;; t++) {
            check(t < 6_000, "it comes down");
            Navigator.Fix fix = fix();
            Panel panel = panel();
            Vector3d up = up(fix);
            Vector3d over = overGround(fix);
            // The legs reach a little further down than what the panel counts from.
            double high = (Double.isNaN(panel.height()) ? fix.altitude() : panel.height()) - 2.5;
            double sinks = -over.dot(up);
            double strongest = panel.push() / panel.mass();
            double g = fix.about().mu() / fix.state().distance() / fix.state().distance();
            if (high < 0.8 && over.length() < 2.5 && t > 100) {
                break; // the legs are on the ground, or nearly
            }
            double brake = 0.4 * (strongest - g);
            double fall = Math.clamp(Math.sqrt(2 * brake * Math.max(high - (itself ? 5 : 15), 0)), 1.2, 25);
            Vector3d aside = new Vector3d(over).fma(sinks, up);
            double drift = aside.length();
            if (drift > 3) { // first it stops, then it sinks
                fall = Math.min(fall, Math.max(high - 15, 1) / (drift / (0.7 * strongest) + 2));
            }
            if (spot == null && !itself && high < 130 && drift < 3) {
                spot = evenGround();
                say("landing: even ground is %.0f m away", wayTo(spot, fix).length());
            }
            if (spot != null) {
                Vector3d way = wayTo(spot, fix);
                double far = way.length();
                aside.sub(way.mul(Math.min(0.2, 5 / Math.max(far, 0.1))));
                if (high < 20 && high > 5 && (far > 2 || drift > 0.3 || Math.abs(sinks) > 1)) {
                    fall = 0; // it waits there until it is quiet
                } else if (high < 20) {
                    // From here on straight down. The ship keeps upright on its own, which works on a slow line, too.
                    letGo();
                    choose(-70, -70); // up
                    say("landing: quiet, %.0f m high, %.1f m from there, %.1f m/s along", high, far, drift);
                    spot = null;
                    itself = true;
                    continue;
                }
            }
            if (itself) {
                throttle(Math.clamp((g + 0.8 * (sinks - fall)) / strongest, 0, 1));
                context.waitTick();
                continue;
            }
            Vector3d wanted = new Vector3d(up).mul(g + 0.8 * (sinks - fall)).fma(-0.6, aside);
            if (wanted.dot(up) < 0.6 * g) {
                wanted.fma(0.6 * g - wanted.dot(up), up); // never upside down
            }
            // Leaning only as far as it can still carry itself, and hardly at all once it is low.
            double level = new Vector3d(wanted).fma(-wanted.dot(up), up).length();
            double rising = wanted.dot(up);
            double most = high < 12 ? 0.1 * rising : Math.sqrt(Math.max(0.1, strongest * strongest - rising * rising));
            if (level > most) {
                Vector3d rises = new Vector3d(up).mul(rising);
                wanted = new Vector3d(wanted).sub(rises).mul(most / level).add(rises);
            }
            double off = steer(fix, wanted);
            throttle(off > 0.6 ? 0.1 : Math.min(1, wanted.length() / strongest));
            if (t % 200 == 100) {
                say("landing: %.0f m high, %.1f m/s along, %.1f down", high, drift, sinks);
            }
            if (t == 100 || t == 400) {
                outside("landing-" + t, 40, 10);
            }
        }
        cut();
        context.waitTicks(60);
        check(panel().throttle() == 0, "its engine is off: " + panel());
        press(InputConstants.KEY_B); // the wheels would hold it as it leans
        for (int t = 0, still = 0; still < 40; t++) {
            check(t < 600, "it stands still: " + panel());
            still = panel().velocity().length() < 0.1 ? still + 1 : 0;
            context.waitTick();
        }
        say("landed");
        check(fix().body() == MOON, "it stands on the moon: " + panel());
        double upright = context.computeOnClient(minecraft -> frame(minecraft).turnToWorld(new Vec3(0, 1, 0)).y);
        picture("on-the-moon");
        check(upright > 0.95, "it stands upright: " + upright);
    }

    // ------------------------------------------------------------------------------------------------ outside

    /** Whether the player, whose feet are at {@code place} in the ship, is where they want to be. */
    interface There {
        boolean is(Vec3 place);
    }

    Vec3 at() {
        return context.computeOnClient(minecraft -> frame(minecraft).toShip(minecraft.player.position()));
    }

    /**
     * Walks towards {@code to} in the ship, with the keys, until {@code there}: in small steps once it is near, as one
     * slides on for long on the moon, and with a jump where something is in the way.
     */
    void walkTo(Vec3 to, int most, There there, String what) {
        Vec3 before = at();
        int stuck = 0;
        for (int t = 0; !there.is(at()); t++) {
            check(t < most, what + ": " + at());
            Vec3 now = at();
            Vec3 way = new Vec3(to.x - now.x, 0, to.z - now.z);
            double moves = new Vec3(now.x - before.x, 0, now.z - before.z).length();
            before = now;
            boolean on = way.length() > 1.5 || moves < 0.4 * way.length() && moves < 0.08;
            boolean stands = context.computeOnClient(minecraft -> {
                Vec3 turned = frame(minecraft).turnToWorld(way);
                minecraft.player.setYRot((float) Math.toDegrees(Math.atan2(-turned.x, turned.z)));
                minecraft.player.setXRot(10);
                return minecraft.player.onGround();
            });
            stuck = on && stands && moves < 0.02 ? stuck + 1 : 0;
            hold(InputConstants.KEY_W, on);
            // Not up in the ship: from its door, a leap on the moon ends on its roof.
            hold(InputConstants.KEY_SPACE, stuck > 6 && now.y < -4);
            context.waitTick();
        }
        letGo();
    }

    void useDoor() {
        for (int t = 0; t < 4; t++) {
            lookAt(new Vec3(2.1, 2.2, 0.5));
            context.waitTick();
        }
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitTicks(6);
    }

    private void walk() {
        context.getInput().holdKeyFor(InputConstants.KEY_LSHIFT, 4);
        context.waitFor(minecraft -> SeatEntity.of(minecraft.player) == null, 100);
        context.waitTicks(10);
        WorldEngineMod.LOGGER.info("Mission: up from the seat at {}", at());
        picture("cabin");
        useDoor();
        Vec3 foot = getOut();
        walkTo(new Vec3(30, foot.y, 6), 400, place -> place.x > 15, "away from the ship");
        // A flag, next to the player.
        context.getInput().pressKey(InputConstants.KEY_1);
        context.runOnClient(minecraft -> minecraft.player.setXRot(50));
        context.waitTicks(3);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitTicks(5);
        lookAt(new Vec3(0, 0, 0));
        context.waitTicks(20);
        picture("ship-from-outside");
        context.runOnClient(minecraft -> minecraft.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
        context.waitTicks(3);
        picture("the-player");
        context.runOnClient(minecraft -> minecraft.options.setCameraType(CameraType.FIRST_PERSON));
        check(context.computeOnClient(minecraft -> minecraft.player.getHealth() == 20
                && minecraft.player.getAirSupply() == minecraft.player.getMaxAirSupply()), "they are well");
        together("on-the-moon");
        getIn();
        walkTo(new Vec3(1.4, 1, 1.4), 200, place -> place.x < 1.7 && place.y > 0.9, "into the cabin");
        useDoor();
        sit();
        check(context.computeOnClient(minecraft -> Riding.ship(minecraft.player)) == id, "aboard");
        say("back in the seat");
    }

    /** Through the open door, and off its sill. Returns where in the ship the ground is. */
    Vec3 getOut() {
        walkTo(new Vec3(1.6, 1, DOORWAY), 200, place -> place.x < 2.6 && Math.abs(place.z - DOORWAY) < 0.08,
                "to the door");
        walkTo(new Vec3(4.5, 1, DOORWAY), 300, place -> place.x > 3.6, "out of the door");
        for (int t = 0; !context.computeOnClient(minecraft -> minecraft.player.onGround()); t++) {
            check(t < 400, "down to the ground: " + at());
            context.waitTick();
        }
        Vec3 foot = at();
        WorldEngineMod.LOGGER.info("Mission: on the ground at {}", foot);
        check(foot.y < -7, "that is below the ship: " + foot);
        return foot;
    }

    /** From anywhere around the ship back up to its sill. */
    void getIn() {
        for (int tries = 1; !climb(); tries++) {
            check(tries < 5, "up the ladder: " + at());
        }
        // On the moon that carries on upwards for a while. Straight on, or the lintel turns one aside and off the sill.
        walkTo(new Vec3(1.5, 1, DOORWAY), 200, place -> place.x < 2.7 && place.y < 1.1, "onto the sill");
    }

    /** Up the ladder; false if they missed it, as one drifts on while one leaps. */
    private boolean climb() {
        walkTo(new Vec3(8, 0, DOORWAY), 600, place -> Math.abs(place.x - 8) < 0.5 && Math.abs(place.z - DOORWAY) < 0.15,
                "in front of the ladder, between the legs");
        // The ladder ends above the ground: a leap, and on up. Not from right under it, or its end is in the way.
        walkTo(new Vec3(3.4, 0, DOORWAY), 200, place -> place.x < 4.1 && Math.abs(place.z - DOORWAY) < 0.15,
                "to the ladder");
        for (int t = 0; at().y < 1; t++) {
            Vec3 now = at();
            check(t < 900, "up the ladder: " + now);
            if (now.y < -4 && (now.x < 2.5 || Math.abs(now.z - DOORWAY) > 0.9) || now.y < -7 && t % 200 == 199) {
                WorldEngineMod.LOGGER.info("Mission: past the ladder, at {}", now);
                letGo();
                return false;
            }
            context.runOnClient(minecraft -> {
                Vec3 way = frame(minecraft).turnToWorld(new Vec3(-1, 0, (DOORWAY - at(minecraft).z) * 0.5));
                minecraft.player.setYRot((float) Math.toDegrees(Math.atan2(-way.x, way.z)));
            });
            hold(InputConstants.KEY_W, now.y > -7);
            hold(InputConstants.KEY_SPACE, now.y < -5 && Math.abs(now.z - DOORWAY) < 0.2);
            context.waitTick();
        }
        return true;
    }

    private Vec3 at(net.minecraft.client.Minecraft minecraft) {
        return frame(minecraft).toShip(minecraft.player.position());
    }

    // ------------------------------------------------------------------------------------------------ home

    private void offTheMoon() {
        ascend(ROUND_MOON, 500, 1, "off-the-moon");
        press(InputConstants.KEY_G);
        // Up there it goes slowly: some 35 seconds.
        context.waitFor(minecraft -> Navigator.fix(1).orbiting(), 1_600);
        context.waitTicks(10);
        round(true, null);
        Course course = course();
        check(course.closed() && course.path().periapsis() > radius(MOON) + 900, "it is in orbit again: " + course);
    }

    private void homewards() {
        double low = radius(HOME) + ENTRY;
        plan(seek(HOME, low, 20, 70, 2), "homewards");
        fly("homewards");
        arrive(HOME);
        say("away from the moon");
        correct(HOME, low, "on the way home");
        picture("home-ahead");
        check(farthest > 30_000, "it was far out: " + farthest);
    }

    private void comeDown() {
        Navigator.Fix fix = fix();
        Course course = course();
        // The service stage goes just before the air begins.
        double low = 0;
        double high = course.path().untilPeriapsis();
        for (int i = 0; i < 40; i++) {
            double middle = (low + high) / 2;
            if (orbits().propagate(HOME, fix.state(), middle).distance() > radius(HOME) + 3_400) {
                low = middle;
            } else {
                high = middle;
            }
        }
        coast(fix.clock().ships() + low - 12);
        choose(-90, 0); // backwards, so that the shield goes first
        coast(fix.clock().ships() + low);
        press(InputConstants.KEY_V);
        context.waitTicks(10);
        check(panel().drops() == 0, "the last stage is gone: " + panel());
        say("only the cabin is left");
        outside("only-the-cabin", 40, 10);
        double hottest = 0;
        double strain = 0;
        boolean wanted = false;
        boolean glowed = false;
        for (int t = 0;; t++) {
            // If it flies out of the air once more, it is back in five minutes.
            check(t < 12_000, "it comes down");
            Navigator.Fix now = fix();
            Panel panel = panel();
            check(panel != null, "the pilot sits all the way");
            hottest = Math.max(hottest, panel.hottest());
            strain = Math.max(strain, panel.strain());
            if (!glowed && panel.hottest() > 1_500) {
                outside("through-the-air", 40, 10);
                picture("through-the-air-inside");
                glowed = true;
            }
            if (!wanted && !now.orbiting() && now.altitude() < 900 && panel.velocity().length() < 240) {
                press(InputConstants.KEY_V);
                say("parachutes wanted");
                wanted = true;
            }
            // Near the ground, or down on a mountain already.
            if (wanted && panel.open() > 0 && (panel.velocity().length() < 12 && now.altitude() < 200
                    || panel.velocity().length() < 0.6)) {
                break;
            }
            context.waitTick();
        }
        say("on its parachutes, was %.0f K, %.2f of what its skin stands at most", hottest, strain);
        outside("parachutes", 40, -10);
        // For long enough that it isn't a server which has stopped for a moment.
        for (int t = 0, still = 0; still < 160; t++) {
            Panel panel = panel();
            check(panel != null, "the pilot still sits after coming down");
            check(t < 3_000, "it gets down: " + panel);
            still = panel.velocity().length() < 0.6 ? still + 1 : 0;
            context.waitTick();
        }
        say("home");
        outside("home", 40, 15);
        check(context.computeOnClient(minecraft -> minecraft.player.isAlive() && minecraft.player.getHealth() > 10),
                "the pilot is well");
        healthy();
        context.getInput().holdKeyFor(InputConstants.KEY_LSHIFT, 4);
        context.waitFor(minecraft -> SeatEntity.of(minecraft.player) == null, 100);
        context.waitTicks(10);
        useDoor();
        context.waitTicks(10);
        picture("door-open");
        double y = context.computeOnClient(minecraft -> minecraft.player.getY());
        check(y > LevelShape.SEA_LEVEL - 20 && y < LevelShape.SEA_LEVEL + 600, "at home: " + y);
    }
}
