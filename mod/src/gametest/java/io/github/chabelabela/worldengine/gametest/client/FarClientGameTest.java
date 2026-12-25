package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.far.FarRenderer;
import io.github.chabelabela.worldengine.client.far.FarSettings;
import io.github.chabelabela.worldengine.client.far.FarTerrain;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Arrays;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CloudStatus;
import net.minecraft.resources.Identifier;

/**
 * The far terrain in a real client (M4): from the ground to where space begins, over a face's middle and close to its
 * edge and corner. What is left out of the picture because it can't be seen can't: it is the same with all drawn.
 */
public class FarClientGameTest implements FabricClientGameTest {
    private static final int TIMEOUT = 2_400;
    /** Quads in a picture: twice as many triangles. */
    private static final int MOST_QUADS = 1_000_000;

    /** The middle of the moon's face E1. */
    private static final int MOON_X = 106_144;

    /** A view, and what the server is told first. */
    private record View(String name, int x, int altitude, int z, int yaw, int pitch, String... commands) {
    }

    private static final View[] VIEWS = {
        new View("space", 0, 1_499, 0, 0, 35),
        new View("rounder", 0, 1_000, 0, 0, 35),
        new View("ring", 0, 800, 0, 0, 50),
        new View("high", 0, 650, 0, 40, 30),
        new View("low", 0, 120, 0, 0, 12),
        new View("edge", 100, 200, -7_900, 170, 15),
        new View("next-face", 8_150, 60, 3_000, -60, 10),
        new View("corner", 7_800, 400, -7_700, -135, 20),
        new View("down-800", 0, 800, 0, 0, 90),
        new View("down-150", 0, 150, 0, 0, 90),
        new View("down-100", 0, 100, 0, 0, 90),
        new View("down-70", 0, 70, 0, 0, 90),
        new View("night", 0, 200, 0, 40, 15, "time set 18000"),
        new View("moon", MOON_X, 80, 0, 0, 5, "time set 4000"),
        new View("moon-high", MOON_X, 900, 0, 0, 25),
        // Last: it takes a while to stop.
        new View("rain", 0, 200, 0, 40, 15, "weather rain"),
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
            singleplayer.getServer().runCommand("time set 4000");
            singleplayer.getServer().runCommand("gamerule advance_time false");
            context.runOnClient(minecraft -> {
                FarSettings.set(FarSettings.NORMAL);
                minecraft.options.cloudStatus().set(CloudStatus.OFF);
            });
            for (View view : VIEWS) {
                for (String command : view.commands) {
                    singleplayer.getServer().runCommand(command);
                }
                singleplayer.getServer().runCommand("tp @a " + view.x + " " + (63 + view.altitude) + " " + view.z + " "
                        + view.yaw + " " + view.pitch);
                settle(context, view.name);
                Path seen = context.takeScreenshot("worldengine-far-" + view.name);
                if (view.pitch == 90) {
                    int holes = holes(seen);
                    WorldEngineMod.LOGGER.info("Far terrain {}: {} pixels of sky in the ground", view.name, holes);
                    if (holes > 0) {
                        throw new AssertionError(view.name + ": the sky shows through the ground, " + holes + " pixels");
                    }
                    continue;
                }
                if (view.name.equals("rain")) {
                    // Drops fall on, and are as blue as the sky.
                    continue;
                }
                int cracks = view.commands.length == 0 && view.x < 100_000 ? cracks(seen) : 0;
                WorldEngineMod.LOGGER.info("Far terrain {}: {} single pixels of sky in the ground", view.name, cracks);
                if (cracks > 0) {
                    throw new AssertionError(view.name + ": the sky shows through cracks, " + cracks + " pixels");
                }
                context.runOnClient(minecraft -> FarRenderer.all = true);
                Path all = context.takeScreenshot("worldengine-far-" + view.name + "-all");
                context.runOnClient(minecraft -> FarRenderer.all = false);
                int different = different(seen, all);
                WorldEngineMod.LOGGER.info("Far terrain {}: {} pixels differ", view.name, different);
                if (different > 60) {
                    throw new AssertionError(view.name + ": " + different + " pixels are different with all drawn");
                }
            }
        }
    }

    /** Waits until the client has all it needs, and nothing changes any more. */
    private static void settle(ClientGameTestContext context, String where) {
        context.runOnClient(minecraft -> FarRenderer.paused = true);
        context.waitTicks(20);
        long start = System.nanoTime();
        context.waitFor(minecraft -> {
            int[] counts = FarTerrain.counts();
            return counts[0] > 12 && counts[1] == 0 && counts[2] == 0;
        }, TIMEOUT);
        context.runOnClient(minecraft -> FarRenderer.paused = false);
        context.waitTicks(30);
        int[] counts = context.computeOnClient(minecraft -> FarTerrain.counts());
        int[] drawn = context.computeOnClient(minecraft -> FarRenderer.drawn());
        int chunks = context.computeOnClient(minecraft -> minecraft.options.getEffectiveRenderDistance());
        WorldEngineMod.LOGGER.info("Far terrain {}: settled after {} ms; tiles known, missing, unmade, drawn: {}; "
                + "in the picture {} tiles, {} quads in {} draws; {} chunks", where,
                (System.nanoTime() - start) / 1_000_000, Arrays.toString(counts), drawn[0], drawn[1], drawn[2], chunks);
        if (drawn[1] > MOST_QUADS || drawn[1] < 1_000) {
            throw new AssertionError(where + ": " + drawn[1] + " quads");
        }
    }

    private static int holes(Path picture) {
        BufferedImage image = read(picture);
        int count = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                count += sky(image, x, y) ? 1 : 0;
            }
        }
        return count;
    }

    /** Pixels of sky with none beside them. */
    private static int cracks(Path picture) {
        BufferedImage image = read(picture);
        int count = 0;
        for (int y = 1; y < image.getHeight() - 1; y++) {
            for (int x = 1; x < image.getWidth() - 1; x++) {
                int around = 0;
                for (int i = 0; i < 9; i++) {
                    around += sky(image, x + i % 3 - 1, y + i / 3 - 1) ? 1 : 0;
                }
                count += around == 1 && sky(image, x, y) ? 1 : 0;
            }
        }
        return count;
    }

    /** Whether a pixel is as bright and blue as the sky by day, which no ground is. */
    private static boolean sky(BufferedImage image, int x, int y) {
        int rgb = image.getRGB(x, y);
        int red = rgb >> 16 & 0xFF;
        int green = rgb >> 8 & 0xFF;
        int blue = rgb & 0xFF;
        return blue > 190 && green > 140 && red < green - 15;
    }

    private static BufferedImage read(Path picture) {
        try {
            return ImageIO.read(picture.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Pixels in which two pictures differ by more than the eye would notice. */
    private static int different(Path first, Path second) {
        BufferedImage a = read(first);
        BufferedImage b = read(second);
        int count = 0;
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                int p = a.getRGB(x, y);
                int q = b.getRGB(x, y);
                int off = 0;
                for (int shift = 0; shift <= 16; shift += 8) {
                    off = Math.max(off, Math.abs((p >> shift & 0xFF) - (q >> shift & 0xFF)));
                }
                count += off > 8 ? 1 : 0;
            }
        }
        return count;
    }
}
