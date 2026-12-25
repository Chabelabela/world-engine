package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.air.Air;
import io.github.chabelabela.worldengine.client.far.FarSettings;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.planet.Planets;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector4f;

/**
 * The air in a real client (M4): the sky by day, at sunset, by night, in the rain, from high up and on the moon, which
 * has none. What the shader draws is what {@link Air} says. The screenshots are also for a person to look at.
 */
public class AirClientGameTest implements FabricClientGameTest {
    /** The middle of the moon's face E1. */
    private static final int MOON_X = 106_144;
    /** Pixels between those that are looked at. */
    private static final int EVERY = 12;
    /** How far a colour may be off, of 255, and how many may be more: there are stars and planets. */
    private static final int OFF = 4;
    private static final double MANY = 0.04;
    /** Cosine of the angle from the sun within which its picture and the glow in that are. */
    private static final double SUN = 0.88;

    /** A view, and what the server is told first. {@code sky} tells whether {@link Air} knows its colours. */
    private record View(String name, int x, int altitude, int z, int yaw, int pitch, boolean sky, String... commands) {
    }

    private static final View[] VIEWS = {
        new View("noon", 0, 60, 0, 0, -10, true, "time set 6000"),
        new View("noon-high", 0, 600, 0, 0, 15, true),
        new View("noon-higher", 0, 1_450, 0, 0, 25, true),
        new View("afternoon", 0, 60, 0, 90, -5, true, "time set 10800"),
        new View("sunset", 0, 60, 0, 90, -5, true, "time set 11900"),
        new View("sunset-behind", 0, 60, 0, -90, -5, true),
        new View("sunset-high", 0, 600, 0, 90, 10, true),
        new View("sunset-higher", 0, 1_450, 0, 90, 20, true, "time set 12600"),
        new View("dusk", 0, 60, 0, 90, -5, true, "time set 12900"),
        new View("night", 0, 60, 0, 0, -10, true, "time set 18000"),
        new View("moon", MOON_X, 60, 0, 0, -10, true, "time set 18000"),
        new View("moon-dusk", MOON_X, 60, 0, 90, 10, true, "time set 32000"),
        new View("moon-night", MOON_X, 60, 0, 0, -10, true, "time set 46800"),
        // Home is overhead, in full light, with its air round it.
        new View("moon-home", MOON_X, 60, 0, 0, -90, true),
        // Last: it takes a while to stop.
        new View("rain", 0, 60, 0, 0, -10, false, "time set 6000", "weather rain"),
        new View("thunder", 0, 60, 0, 0, -10, false, "weather thunder"),
    };

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext singleplayer = context.worldBuilder()
                .adjustSettings(creator -> {
                    creator.setSeed("worldengine");
                    creator.setWorldType(creator.getNormalPresetList().stream()
                            .filter(type -> type.preset() != null
                                    && type.preset().is(Identifier.fromNamespaceAndPath("worldengine", "universe")))
                            .findFirst().orElseThrow());
                })
                .create()) {
            singleplayer.getServer().runCommand("gamemode spectator @a");
            singleplayer.getServer().runCommand("weather clear");
            singleplayer.getServer().runCommand("gamerule advance_time false");
            context.runOnClient(minecraft -> {
                if (!minecraft.gui.hud.isHidden()) {
                    minecraft.gui.hud.toggle();
                }
                minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                FarSettings.set(FarSettings.NORMAL);
                minecraft.options.cloudStatus().set(CloudStatus.OFF);
            });
            for (View view : VIEWS) {
                for (String command : view.commands) {
                    singleplayer.getServer().runCommand(command);
                }
                singleplayer.getServer().runCommand("tp @a " + view.x + " " + (63 + view.altitude) + " " + view.z + " "
                        + view.yaw + " " + view.pitch);
                FarClientGameTest.settle(context, view.name);
                if (!view.sky) {
                    // The rain takes a while to begin.
                    context.waitTicks(100);
                }
                Path seen = context.takeScreenshot("worldengine-air-" + view.name);
                BufferedImage marked = FarClientGameTest.read(FarClientGameTest.marked(context, view.name));
                compare(context, view, FarClientGameTest.read(seen), marked);
            }
            // Without the far terrain the chunks fade into the sky.
            singleplayer.getServer().runCommand("weather clear");
            context.runOnClient(minecraft -> FarSettings.set(FarSettings.OFF));
            context.waitTicks(200);
            context.takeScreenshot("worldengine-air-without-ground");
        }
    }

    /** Compares the sky in a picture with what {@link Air} says it is. */
    private static void compare(ClientGameTestContext context, View view, BufferedImage seen, BufferedImage marked) {
        int width = seen.getWidth();
        int height = seen.getHeight();
        List<int[]> places = new ArrayList<>();
        for (int y = EVERY / 2; y < height; y += EVERY) {
            for (int x = EVERY / 2; x < width; x += EVERY) {
                if (FarClientGameTest.sky(marked, x, y)) {
                    places.add(new int[] {x, y});
                }
            }
        }
        if (places.size() < 100) {
            throw new AssertionError(view.name + ": only " + places.size() + " places of sky");
        }
        List<int[]> colors = context.computeOnClient(minecraft -> colors(minecraft, places, width, height));
        int off = 0;
        long sum = 0;
        for (int i = 0; i < places.size(); i++) {
            if (colors.get(i) == null) {
                continue;
            }
            int rgb = seen.getRGB(places.get(i)[0], places.get(i)[1]);
            int most = 0;
            for (int c = 0; c < 3; c++) {
                int shown = rgb >> 16 - 8 * c & 0xFF;
                most = Math.max(most, Math.abs(shown - colors.get(i)[c]));
                sum += shown;
            }
            off += most > OFF ? 1 : 0;
        }
        WorldEngineMod.LOGGER.info("Air {}: {} of {} places in the sky are off, {} bright", view.name, off,
                places.size(), sum / 3 / places.size());
        if (view.sky && off > MANY * places.size()) {
            throw new AssertionError(view.name + ": the sky isn't as it should be at " + off + " of " + places.size()
                    + " places");
        }
        if (view.x == MOON_X && view.pitch > -90 && sum > 3L * 12 * places.size()) {
            throw new AssertionError(view.name + ": there is light in the moon's sky");
        }
    }

    /** The colours that the sky has at {@code places} on the screen by {@link Air}, null where the sun is. */
    private static List<int[]> colors(Minecraft minecraft, List<int[]> places, int width, int height) {
        CameraRenderState camera = minecraft.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
        Matrix4f toLevel = new Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix).invert();
        SpaceView view = SpaceView.at(minecraft.level, camera.pos, 1);
        int home = Planets.ALL.indexOf(Planets.HOME);
        SpaceView.Sight sight = view.sights().stream().filter(one -> one.body() == home).findFirst().orElseThrow();
        Air air = Air.of(Planets.HOME);
        Vector3d eye = sight.toLevel().transform(new Vector3d(sight.eye()));
        Vector3d sun = sight.toLevel().transform(new Vector3d(sight.sun()));
        List<int[]> colors = new ArrayList<>();
        for (int[] place : places) {
            Vector4f there = toLevel.transform(new Vector4f(2 * (place[0] + 0.5F) / width - 1,
                    1 - 2 * (place[1] + 0.5F) / height, 0, 1));
            Vector3d direction = new Vector3d(there.x, there.y, there.z).normalize();
            if (direction.dot(sun) > SUN) {
                colors.add(null);
                continue;
            }
            Vector3d color = air.look(eye, direction, 1.0e9, sun, Air.Weather.CLEAR).sky();
            colors.add(new int[] {(int) Math.round(255 * Math.min(color.x, 1)),
                (int) Math.round(255 * Math.min(color.y, 1)), (int) Math.round(255 * Math.min(color.z, 1))});
        }
        return colors;
    }
}
