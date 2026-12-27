package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.client.space.GlobeRenderer;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.CircularOrbit;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import io.github.chabelabela.worldengine.ship.ride.Weight;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Camera;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.DeltaTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * What a player aboard sees of space (M3c): the same before and after their ship goes into orbit; the planet, the moon
 * and the sun where they are; day and night; and all of it just as smoothly while time is warped.
 */
public class SpaceClientGameTest extends AboardClientGameTest {
    private static final int OVER_X = Planets.HOME.layout().faceOriginX(PlanetFace.E1) + 6_000;
    private static final int OVER_Z = Planets.HOME.layout().faceOriginZ(PlanetFace.E1) + 5_000;
    private static final int HOME = Planets.ALL.indexOf(Planets.HOME);
    private static final int MOON = Planets.ALL.indexOf(Planets.MOON);

    /** The ways to the sun, home and the moon, and what is up for the camera, in the ship's frame. */
    private record Ways(double share, Vec3 sun, Vec3 home, Vec3 moon, Vec3 up) {
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            command("gamerule send_command_feedback false");
            context.runOnClient(minecraft -> {
                minecraft.options.renderDistance().set(8);
                minecraft.options.cloudStatus().set(CloudStatus.FANCY);
            });
            buildShip(OVER_X, 260, OVER_Z, () -> {
                // It stands on a floor of its own, so that they aren't afloat.
                command("setblock %d %d %d worldengine:artificial_gravity", OVER_X + 1, 258, OVER_Z);
                command("setblock %d %d %d minecraft:redstone_block", OVER_X + 2, 258, OVER_Z);
            });
            suitUp();
            context.waitFor(minecraft -> GlobeRenderer.knows(HOME) && GlobeRenderer.knows(MOON), TIMEOUT);
            put(new Vec3(0.5, 2, -4.3), "-160 25");
            command("time set 11000"); // both the sun and the moon are up then
            command("weather rain");
            climb();
            goUp();
            sights();
            warp();
            overTheTop();
            fallTogether();
        }
    }

    /** Puts the ship over home, {@code altitude} metres up, tilted and turning about its own axis. */
    private void over(double altitude, double vy) {
        double half = Math.toRadians(25) / 2;
        server.runOnServer(s -> ShipHost.of(s.overworld()).setMotion(id, new ShipMotion(OVER_X,
                LevelShape.SEA_LEVEL + altitude, OVER_Z, Math.sin(half), 0, 0, Math.cos(half), 40, vy, 0, 0, 0.1, 0)));
    }

    /** On the way up the sky turns into space little by little. */
    private void climb() {
        for (int altitude : new int[] {400, 900, 1_100}) {
            over(altitude, 5);
            context.waitTicks(12);
            context.takeScreenshot("worldengine-space-1-at-" + altitude);
        }
    }

    /** Through the switch: what is outside stays where it is, but for the ship's turning and flying. */
    private void goUp() {
        over(1_440, 90);
        context.waitTicks(4);
        Ways last = ways();
        context.takeScreenshot("worldengine-space-2-before");
        boolean over = false;
        for (int t = 0; t < 40; t++) {
            context.waitTick();
            Ways now = ways();
            String when = "tick " + t + (over ? ", in orbit" : "");
            if (now.share < 0.999) {
                throw new AssertionError(when + ": only " + now.share + " of the sky is space");
            }
            near(now.sun, last.sun, 0.02, when + ": the sun");
            near(now.home, last.home, 0.02, when + ": home");
            near(now.moon, last.moon, 0.02, when + ": the moon");
            near(now.up, last.up, 0.08, when + ": what is up for the camera");
            boolean berthed = context.computeOnClient(minecraft -> ClientShips.inSpace(minecraft.player.position(), 1)
                    != null);
            if (berthed && !over) {
                context.takeScreenshot("worldengine-space-3-just-over");
                now = ways(); // ticks go by until the picture is there: more of them on a slower machine
            }
            over = berthed;
            last = now;
        }
        if (!over) {
            throw new AssertionError("the ship didn't get into orbit");
        }
        context.takeScreenshot("worldengine-space-4-later");
    }

    /** What there is to be seen from orbits about home and the moon, by day and by night. */
    private void sights() {
        // From beside the ship, or its deck would be in the way.
        command("gamemode spectator @a");
        Vec3 beside = server.computeOnServer(s -> ship(s).toPlot(new Vec3(-3, 5, -11)));
        command("tp @a %.1f %.1f %.1f", beside.x, beside.y, beside.z);
        // Lower down there is air, and going so fast through it would make the deck glow.
        orbit(HOME, new Vec3(1, 0.3, 0.2), 3_000);
        look(new Vec3(0.2, -1, 0.3));
        Path day = context.takeScreenshot("worldengine-space-5-home-by-day-below");
        look(new Vec3(-0.6, 0.1, 0.5));
        context.takeScreenshot("worldengine-space-6-home-by-day-horizon");
        look(new Vec3(0.3, -0.55, 0.9));
        Path rain = context.takeScreenshot("worldengine-space-6-deck-while-it-rains");
        command("weather clear");
        context.waitTicks(120);
        Path clear = context.takeScreenshot("worldengine-space-6-deck-while-it-does-not");
        // The deck is in the middle; the planet behind it has moved.
        if (Math.abs(brightness(rain, 0.4, 0.5) - brightness(clear, 0.4, 0.5)) > 1) {
            throw new AssertionError("rain on the ground dims the light in orbit: " + brightness(rain, 0.4, 0.5)
                    + " and " + brightness(clear, 0.4, 0.5));
        }
        look(ways().sun);
        Path sun = context.takeScreenshot("worldengine-space-7-sun");
        if (brightness(sun, 0.47, 0.53) < 200 || brightness(sun, 0.05, 0.2) > 60) {
            throw new AssertionError("the sun isn't alone in a black sky: " + brightness(sun, 0.47, 0.53) + " and "
                    + brightness(sun, 0.05, 0.2));
        }
        orbit(HOME, new Vec3(1, 0.3, 0.2), 9_000);
        look(ways().home);
        context.takeScreenshot("worldengine-space-8-home-from-high-up");
        orbit(HOME, new Vec3(-1, 0.2, 0.1), 3_000);
        look(new Vec3(0.2, -1, 0.3));
        Path night = context.takeScreenshot("worldengine-space-9-home-by-night-below");
        if (brightness(night, 0, 1) > 0.5 * brightness(day, 0, 1)) {
            throw new AssertionError("the night is as bright as the day: " + brightness(night, 0, 1) + " and "
                    + brightness(day, 0, 1));
        }
        look(new Vec3(0.6, 0.1, 0.5));
        context.takeScreenshot("worldengine-space-10-home-by-night-horizon");
        orbit(HOME, new Vec3(-0.35, 0.94, 0.1), 5_000);
        look(ways().home);
        context.takeScreenshot("worldengine-space-11-half-home");
        look(ways().moon);
        context.takeScreenshot("worldengine-space-12-moon-from-home");
        orbit(MOON, new Vec3(1, 0.4, 0.6), 2_000);
        look(ways().moon);
        context.takeScreenshot("worldengine-space-13-moon-below");
        look(ways().home);
        context.takeScreenshot("worldengine-space-14-home-from-the-moon");
    }

    /** While time is warped the client knows where its ship is, and the view goes on evenly. */
    private void warp() {
        orbit(HOME, new Vec3(1, 0.3, 0.2), 3_000);
        command("worldengine warp 100");
        context.waitTicks(20);
        look(new Vec3(0.9, -0.55, 0.3));
        Vector3d last = null;
        double step = 0;
        for (int t = 0; t < 40; t++) {
            context.waitTick();
            Vector3d now = context.computeOnClient(minecraft ->
                    ClientShips.inSpace(minecraft.player.position(), 1).place());
            if (last != null) {
                double moved = now.distance(last);
                if (step > 0 && Math.abs(moved - step) > 0.1 * step) {
                    throw new AssertionError("tick " + t + " of the warp: moved " + moved + " m after " + step + " m");
                }
                step = moved;
            }
            last = now;
        }
        if (step < 500) {
            throw new AssertionError("time isn't warped: " + step + " m a tick");
        }
        context.takeScreenshot("worldengine-space-15-warp");
        command("worldengine warp 1");
        context.waitTicks(60);
        Vector3d client = context.computeOnClient(minecraft ->
                ClientShips.inSpace(minecraft.player.position(), 1).place());
        Vector3d real = server.computeOnServer(s -> {
            ShipMotion m = ship(s).inOrbit();
            return new Vector3d(m.x(), m.y(), m.z());
        });
        if (client.distance(real) > 60) { // up to 3 ticks at 270 m/s, and the player isn't in the middle of the ship
            throw new AssertionError("the client has its ship " + client.distance(real) + " m from where it is");
        }
    }

    /**
     * The ship comes down upside down: who stands on its deck turns over where they are, so that they look past the deck
     * as before, not through it, and nothing jumps; and they fall away from the deck, being on their side of it.
     */
    private void overTheTop() {
        Vec3 deck = server.computeOnServer(s -> ship(s).toPlot(new Vec3(0.5, 2, -1.5)));
        command("gamemode survival @a");
        command("tp @a %.1f %.1f %.1f 180 10", deck.x, deck.y, deck.z);
        context.waitTicks(20);
        check(context.computeOnClient(minecraft -> minecraft.player.onGround()), "stands on the deck");
        comeDown(-1);
        context.waitTicks(4);
        Eyes last = eyes();
        int down = 0;
        for (int t = 0; down < 20; t++) {
            check(t < 200, "the ship comes down");
            context.waitTick();
            Eyes now = eyes();
            String when = "tick " + t + ", " + down + " after it came down";
            near(now.at, last.at, 0.15 + 0.08 * down, when + ": the eyes"); // they fall as fast as anyone does
            near(now.ahead, last.ahead, 0.02, when + ": the way they look");
            near(now.up, last.up, 0.4, when + ": what is up for the camera");
            check(now.at.y > 2.05, when + ": the eyes are over the deck: " + now.at);
            if (!now.berthed && (down == 0 || down == 8)) {
                context.takeScreenshot("worldengine-space-16-over-" + down);
                now = eyes();
            }
            down += now.berthed ? 0 : 1;
            last = now;
        }
        near(last.up, new Vec3(0, -1, 0), 0.3, "upright in the world");
    }

    /** The ship is in orbit and about to come down, its deck turned up (1) or down (-1). */
    private void comeDown(int side) {
        server.runOnServer(s -> {
            Vector3d out = new Vector3d(1, 0.3, 0.2).normalize();
            Quaterniond turn = new Quaterniond().rotationTo(new Vector3d(0, side, 0), out);
            double from = Planets.HOME.radius() + ShipHost.GROUND_FROM + 60;
            ShipHost.of(s.overworld()).putInOrbit(id, HOME, new ShipMotion(out.x * from, out.y * from, out.z * from,
                    turn.x, turn.y, turn.z, turn.w, -20 * out.x, -20 * out.y, -20 * out.z, 0, 0, 0));
        });
    }

    /**
     * Below orbits, too, who is in a ship that falls freely floats in it, however it leans and turns, and gets about as in
     * orbit; once it has weight again they come down, unharmed.
     */
    private void fallTogether() {
        over(900, 30);
        board(0, 0, -2); // still with artificial gravity
        BlockPos signal = server.computeOnServer(s -> {
            AABB box = ship(s).box();
            BlockPos anchor = ship(s).anchor();
            return BlockPos.betweenClosedStream(box.move(anchor.getX(), anchor.getY(), anchor.getZ()).deflate(0.1))
                    .filter(pos -> s.overworld().getBlockState(pos).is(Blocks.REDSTONE_BLOCK)).findFirst().orElseThrow()
                    .immutable();
        });
        check(!context.computeOnClient(minecraft -> Weight.floats(minecraft.player)), "they stand");
        float health = context.computeOnClient(minecraft -> minecraft.player.getHealth());
        over(900, 30);
        server.runOnServer(s -> s.overworld().setBlockAndUpdate(signal, Blocks.AIR.defaultBlockState()));
        context.waitFor(minecraft -> Weight.floats(minecraft.player), TIMEOUT);
        // All the way out of an orbit, too, there is nothing they would notice.
        comeDown(1);
        context.waitTicks(20);
        Vec3 last = place("floating");
        Vec3 first = last;
        int down = 0;
        for (int t = 0; down < 40; t++) {
            check(t < 300, "the ship comes down");
            context.waitTick();
            Vec3 now = place("floating");
            String when = "tick " + t + " of floating, " + down + " since it came down";
            near(now, last, 0.01, when + ": the place aboard");
            check(context.computeOnClient(minecraft -> Weight.floats(minecraft.player)), when + ": they float");
            down += context.computeOnClient(minecraft -> ClientShips.inSpace(minecraft.player.position(), 1) == null)
                    ? 1 : 0;
            last = now;
        }
        near(last, first, 0.02, "they float where they were");
        over(900, 30);
        context.waitTicks(15); // that was a push
        first = place("leaning");
        check(server.computeOnServer(s -> Weight.floats(player(s))), "on the server, too");
        context.getInput().holdKeyFor(options -> options.keyJump, 6);
        context.waitTicks(4);
        last = place("pushed off");
        check(last.y > first.y + 0.4, "they push off: " + last + " from " + first);
        context.takeScreenshot("worldengine-space-17-floating-in-a-falling-ship");
        context.waitTicks(10);
        Vec3 later = place("drifting");
        check(later.y >= last.y, "and don't come down: " + later + " from " + last);
        near(serverPlace(), place("on the client"), 0.3, "the server has them there, too");
        server.runOnServer(s -> s.overworld().setBlockAndUpdate(signal, Blocks.REDSTONE_BLOCK.defaultBlockState()));
        context.waitFor(minecraft -> minecraft.player.onGround() && Riding.ship(minecraft.player) == id, TIMEOUT);
        check(place("landed").y < first.y + 0.1, "on the deck: " + place("landed"));
        check(context.computeOnClient(minecraft -> minecraft.player.getHealth()) == health, "unharmed");
        context.takeScreenshot("worldengine-space-18-and-down-again");
    }

    /** Where the camera is, the way it looks and what is up for it, in the ship's frame; and whether that is in orbit. */
    private record Eyes(Vec3 at, Vec3 ahead, Vec3 up, boolean berthed) {
    }

    private Eyes eyes() {
        return context.computeOnClient(minecraft -> {
            Camera camera = minecraft.gameRenderer.mainCamera();
            camera.update(DeltaTracker.ONE);
            ShipFrame frame = frame(minecraft);
            return new Eyes(frame.toShip(camera.position()), frame.turnToShip(new Vec3(camera.forwardVector())),
                    frame.turnToShip(new Vec3(camera.upVector())),
                    ClientShips.inSpace(minecraft.player.position(), 1) != null);
        });
    }

    private static void check(boolean is, String what) {
        if (!is) {
            throw new AssertionError(what);
        }
    }

    /** Puts the ship in a circular orbit {@code altitude} metres over the point of {@code body} that way from it. */
    private void orbit(int body, Vec3 way, double altitude) {
        server.runOnServer(s -> {
            NativeOrbits orbits = WorldEngineMod.core().orbits();
            ShipHost.of(s.overworld()).putInOrbit(id, body, CircularOrbit.of(orbits.body(body), way.normalize(),
                    altitude, new double[] {0, 0, 0, 1}));
        });
        context.waitTicks(30);
    }

    /** The player looks along {@code way}, in the ship's frame, which stands upright in the level here. */
    private void look(Vec3 way) {
        Vec3 to = way.normalize();
        context.runOnClient(minecraft -> {
            minecraft.player.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
            minecraft.player.setXRot((float) -Math.toDegrees(Math.asin(to.y)));
        });
        context.waitTicks(3);
    }

    private Ways ways() {
        return context.computeOnClient(minecraft -> {
            Vec3 eye = minecraft.player.getEyePosition();
            SpaceView view = SpaceView.at(minecraft.level, eye, 1);
            Vector3f sun = new Matrix4f(view.tilt()).rotateY((float) -Math.PI / 2).rotateX(view.sunAngle())
                    .transformDirection(new Vector3f(0, 1, 0));
            Vec3 home = null;
            Vec3 moon = null;
            for (SpaceView.Globe globe : view.globes()) {
                Vec3 way = frame(minecraft).turnToShip(new Vec3(globe.toLevel().getTranslation(new Vector3f()))
                        .normalize());
                home = globe.body() == HOME ? way : home;
                moon = globe.body() == MOON ? way : moon;
            }
            // As the next frame sets it: the last one may have been drawn before the ship jumped.
            minecraft.gameRenderer.mainCamera().update(DeltaTracker.ONE);
            Vector3f up = minecraft.gameRenderer.mainCamera().rotation().transform(new Vector3f(0, 1, 0));
            return new Ways(view.share(), frame(minecraft).turnToShip(new Vec3(sun)), home, moon,
                    frame(minecraft).turnToShip(new Vec3(up)));
        });
    }

    /** The mean brightness, 0 to 255, of the square in the middle of a picture from one part of its height to another. */
    private static double brightness(Path screenshot, double from, double to) {
        BufferedImage image;
        try {
            image = ImageIO.read(screenshot.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        int side = (int) ((to - from) * image.getHeight());
        List<Integer> all = new ArrayList<>();
        for (int y = (int) (from * image.getHeight()); y < to * image.getHeight(); y++) {
            for (int x = (image.getWidth() - side) / 2; x < (image.getWidth() + side) / 2; x++) {
                int rgb = image.getRGB(x, y);
                all.add(((rgb >> 16 & 255) + (rgb >> 8 & 255) + (rgb & 255)) / 3);
            }
        }
        return all.stream().mapToInt(Integer::intValue).average().orElse(0);
    }
}
