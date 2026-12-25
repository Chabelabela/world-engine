package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.air.CloudRenderer;
import io.github.chabelabela.worldengine.client.far.FarSettings;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.level.Outside;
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
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector4f;

/**
 * The clouds in a real client (M4): from below, among them, from above, and home's from the moon, which has none. They
 * are drawn where they are: small steps along the line of sight find the same ones. The screenshots are also for a
 * person to look at.
 */
public class CloudClientGameTest implements FabricClientGameTest {
    /** The middle of the moon's face E1. */
    private static final int MOON_X = 106_144;
    /** Pixels between those that are looked at. */
    private static final int EVERY = 12;
    /** How many of them may be off, at the edges of clouds. */
    private static final double MANY = 0.01;
    /** Metres beyond which clouds aren't drawn one by one in a picture as small as these. */
    private static final double SINGLE = 2_500;
    /** What marks a pixel with a cloud in a marked picture. */
    private static final int CLOUD = 0x00FF00;
    /** Lowest and highest metres over the sea at which there are clouds. */
    private static final double LOWEST = Outside.CLOUDS_FROM;
    private static final double HIGHEST = Outside.CLOUDS_TO;

    /** A view, and what the server is told first. */
    private record View(String name, int x, int altitude, int z, int yaw, int pitch, String... commands) {
    }

    private static final View[] VIEWS = {
        new View("up", 0, 60, 0, 0, -40, "time set 6000"),
        new View("noon", 0, 60, 0, 0, -8),
        new View("just-below", 0, 250, 0, 0, -8),
        new View("among", 0, 272, 0, 0, 0),
        new View("above", 0, 340, 0, 0, 12),
        new View("high", 0, 800, 0, 0, 30),
        new View("higher", 0, 1_450, 0, 0, 30),
        new View("down", 0, 1_450, 0, 0, 80),
        new View("sunset", 0, 60, 0, 90, -12, "time set 11900"),
        new View("sunset-behind", 0, 60, 0, -90, -12),
        new View("sunset-above", 0, 500, 0, 90, 15),
        new View("night", 0, 60, 0, 0, -20, "time set 18000"),
        new View("moon", MOON_X, 60, 0, 0, -40, "time set 18000"),
        new View("moon-home", MOON_X, 60, 0, 0, -90, "time set 46800"),
        new View("rain", 0, 60, 0, 0, -20, "time set 6000", "weather rain"),
        new View("rain-above", 0, 800, 0, 0, 30),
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
                minecraft.options.cloudStatus().set(CloudStatus.FANCY);
                CloudRenderer.frozen = 700;
            });
            for (View view : VIEWS) {
                for (String command : view.commands) {
                    singleplayer.getServer().runCommand(command);
                }
                singleplayer.getServer().runCommand("tp @a " + view.x + " " + (63 + view.altitude) + " " + view.z + " "
                        + view.yaw + " " + view.pitch);
                FarClientGameTest.settle(context, view.name);
                if (view.name.equals("rain")) {
                    // It takes a while to begin.
                    context.waitTicks(100);
                }
                context.waitFor(minecraft -> CloudRenderer.ready());
                Path seen = context.takeScreenshot("worldengine-clouds-" + view.name);
                context.runOnClient(minecraft -> CloudRenderer.marked = true);
                BufferedImage marked = FarClientGameTest.read(FarClientGameTest.marked(context, "clouds-" + view.name));
                compare(context, view, marked);
                context.runOnClient(minecraft -> CloudRenderer.marked = false);
                if (view.name.equals("rain")) {
                    singleplayer.getServer().runOnServer(server -> rainFallsBelowTheClouds(server.overworld()));
                }
                if (view.name.equals("noon")) {
                    otherSettings(context, singleplayer, seen);
                }
            }
            context.runOnClient(minecraft -> CloudRenderer.frozen = -1);
        }
    }

    /** They look the same with Minecraft's other way to draw glass and water, and one sees them through glass. */
    private static void otherSettings(ClientGameTestContext context, TestSingleplayerContext singleplayer,
            Path usual) {
        context.runOnClient(minecraft -> minecraft.options.improvedTransparency().set(true));
        context.waitTicks(10);
        Path improved = context.takeScreenshot("worldengine-clouds-improved-transparency");
        int differ = FarClientGameTest.different(usual, improved);
        WorldEngineMod.LOGGER.info("Clouds with improved transparency: {} pixels differ", differ);
        if (differ > 100) {
            throw new AssertionError(differ + " pixels differ with improved transparency");
        }
        singleplayer.getServer().runCommand("fill -2 122 5 2 127 5 minecraft:light_blue_stained_glass");
        context.waitTicks(40);
        context.takeScreenshot("worldengine-clouds-behind-glass-improved");
        context.runOnClient(minecraft -> minecraft.options.improvedTransparency().set(false));
        context.waitTicks(10);
        context.takeScreenshot("worldengine-clouds-behind-glass");
        singleplayer.getServer().runCommand("fill -2 122 5 2 127 5 minecraft:air");
        context.runOnClient(minecraft -> minecraft.options.cloudStatus().set(CloudStatus.FAST));
        context.waitTicks(20);
        context.takeScreenshot("worldengine-clouds-fast");
        context.runOnClient(minecraft -> minecraft.options.cloudStatus().set(CloudStatus.FANCY));
        context.waitTicks(20);
    }

    /** Rain fills a cauldron on the ground, and none on a tower that stands out of the clouds. */
    private static void rainFallsBelowTheClouds(ServerLevel level) {
        for (int altitude : new int[] {100, 350}) {
            BlockPos cauldron = new BlockPos(altitude % 16, 63 + altitude, 3);
            level.setBlockAndUpdate(cauldron, Blocks.CAULDRON.defaultBlockState());
            for (int i = 0; i < 400; i++) {
                level.tickPrecipitation(cauldron);
            }
            boolean below = altitude < Outside.CLOUDS_FROM;
            if (level.isRainingAt(cauldron.above()) != below
                    || level.getBlockState(cauldron).is(Blocks.CAULDRON) == below) {
                throw new AssertionError(altitude + " m up: rain " + level.isRainingAt(cauldron.above()) + ", "
                        + level.getBlockState(cauldron));
            }
            level.setBlockAndUpdate(cauldron, Blocks.AIR.defaultBlockState());
        }
    }

    /** Compares which pixels of the sky have clouds with where they are. */
    private static void compare(ClientGameTestContext context, View view, BufferedImage marked) {
        int width = marked.getWidth();
        int height = marked.getHeight();
        List<int[]> places = new ArrayList<>();
        int covered = 0;
        for (int y = EVERY / 2; y < height; y += EVERY) {
            for (int x = EVERY / 2; x < width; x += EVERY) {
                boolean cloud = (marked.getRGB(x, y) & 0xFFFFFF) == CLOUD;
                if (cloud || FarClientGameTest.sky(marked, x, y)) {
                    places.add(new int[] {x, y, cloud ? 1 : 0});
                    covered += cloud ? 1 : 0;
                }
            }
        }
        List<Boolean> there = context.computeOnClient(minecraft -> clouds(minecraft, places, width, height));
        int off = 0;
        int known = 0;
        for (int i = 0; i < places.size(); i++) {
            if (there.get(i) != null) {
                known++;
                off += there.get(i) != (places.get(i)[2] == 1) ? 1 : 0;
            }
        }
        WorldEngineMod.LOGGER.info("Clouds {}: {} of {} places in the sky have some, {} of {} are off", view.name,
                covered, places.size(), off, known);
        if (off > MANY * known) {
            throw new AssertionError(view.name + ": " + off + " of " + known + " places have clouds, or none, wrongly");
        }
        if (view.x == MOON_X && view.pitch > -90 && covered > 0) {
            throw new AssertionError(view.name + ": the moon has clouds");
        }
    }

    /** Whether there are clouds before {@code places} on the screen, null where they are too far away to tell. */
    private static List<Boolean> clouds(Minecraft minecraft, List<int[]> places, int width, int height) {
        CameraRenderState camera = minecraft.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
        Matrix4f toLevel = new Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix).invert();
        SpaceView view = SpaceView.at(minecraft.level, camera.pos, 1);
        int home = Planets.ALL.indexOf(Planets.HOME);
        SpaceView.Sight sight = view.sights().stream().filter(one -> one.body() == home).findFirst().orElseThrow();
        Quaterniond toPlanet = sight.toLevel().conjugate(new Quaterniond());
        List<Boolean> found = new ArrayList<>();
        for (int[] place : places) {
            Vector4f there = toLevel.transform(new Vector4f(2 * (place[0] + 0.5F) / width - 1,
                    1 - 2 * (place[1] + 0.5F) / height, 0, 1));
            Vector3d way = toPlanet.transform(new Vector3d(there.x, there.y, there.z).normalize());
            found.add(cloud(sight.eye(), way));
        }
        return found;
    }

    private static Boolean cloud(Vector3d eye, Vector3d way) {
        boolean within = CloudRenderer.cloudAt(eye);
        Vector3d at = new Vector3d();
        double before = Double.POSITIVE_INFINITY;
        for (double t = 0; t < SINGLE;) {
            double altitude = way.mulAdd(t, eye, at).length() - Planets.HOME.radius();
            boolean falls = altitude < before;
            before = altitude;
            if (altitude < 0 || altitude > HIGHEST && !falls) {
                return false;
            }
            boolean cloud = CloudRenderer.cloudAt(at);
            if (cloud && !within) {
                return true;
            }
            within &= cloud;
            t += Math.max(0.1, 0.9 * Math.max(altitude - HIGHEST, LOWEST - altitude));
        }
        return null;
    }
}
