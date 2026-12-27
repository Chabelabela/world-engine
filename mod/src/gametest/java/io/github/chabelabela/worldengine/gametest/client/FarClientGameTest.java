package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.air.AirRenderer;
import io.github.chabelabela.worldengine.client.far.FarRenderer;
import io.github.chabelabela.worldengine.client.far.FarSettings;
import io.github.chabelabela.worldengine.client.far.FarTerrain;
import io.github.chabelabela.worldengine.client.ship.CameraRoll;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Set;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.resources.Identifier;

/**
 * The far terrain in a real client (M4): from the ground to where space begins, over a face's middle and close to its
 * edge and corner. What is left out of the picture because it can't be seen can't: it is the same with all drawn.
 */
public class FarClientGameTest implements FabricClientGameTest {
    /** Where to look for sky in the ground in all directions. */
    private static final Set<String> AROUND = Set.of("edge", "next-face", "seam");
    private static final int NOTCH = 3;
    /** So many pixels under the sky it can be seen between the trunks of a wood on a ridge, under the leaves. */
    private static final int TRUNKS = 16;
    private static final int MARK = 0xFF00FF;
    private static final int TIMEOUT = 2_400;
    /** Quads in a picture: twice as many triangles. */
    static final int MOST_QUADS = 1_000_000;
    static final int MOST_DRAWS = 400;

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
        new View("seam", 10_300, 110, -8_100, 135, 20),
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
                // What the chat says fades away in between two pictures.
                if (!minecraft.gui.hud.isHidden()) {
                    minecraft.gui.hud.toggle();
                }
                minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                if (CameraRoll.at(1) != 0) {
                    throw new AssertionError("the camera still leans over as it did in the world before");
                }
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
                BitSet gaps = holes(marked(context, view.name), view.pitch < 90, view.x < MOON_X / 2);
                if (!gaps.isEmpty() && view.name.equals("rain")) {
                    // A thick drop may cut a corner of the sky off. It falls on, and a hole stays where it is.
                    context.waitTicks(10);
                    gaps.and(holes(marked(context, view.name + "-again"), true, true));
                }
                int holes = gaps.cardinality();
                WorldEngineMod.LOGGER.info("Far terrain {}: {} pixels of sky in the ground", view.name, holes);
                if (holes > 0) {
                    throw new AssertionError(view.name + ": the sky shows through the ground, " + holes + " pixels");
                }
                if (view.pitch == 90 || view.name.equals("rain")) {
                    // Drops fall on: no two pictures are the same.
                    continue;
                }
                context.runOnClient(minecraft -> FarRenderer.all = true);
                Path all = context.takeScreenshot("worldengine-far-" + view.name + "-all");
                context.runOnClient(minecraft -> FarRenderer.all = false);
                int different = different(seen, all);
                WorldEngineMod.LOGGER.info("Far terrain {}: {} pixels differ", view.name, different);
                if (different > 60) {
                    throw new AssertionError(view.name + ": " + different + " pixels are different with all drawn");
                }
                if (AROUND.contains(view.name)) {
                    lookAround(context, view.name);
                }
            }
        }
    }

    /** A picture in which all that nothing is drawn at has {@link #MARK} for a colour. */
    static Path marked(ClientGameTestContext context, String where) {
        context.runOnClient(minecraft -> AirRenderer.marked = true);
        Path picture = context.takeScreenshot("worldengine-far-" + where + "-marked");
        context.runOnClient(minecraft -> AirRenderer.marked = false);
        return picture;
    }

    /** Waits until the client has all it needs, and nothing changes any more. */
    static void settle(ClientGameTestContext context, String where) {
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
        if (drawn[1] > MOST_QUADS || drawn[1] < 1_000 || drawn[2] > MOST_DRAWS) {
            throw new AssertionError(where + ": " + drawn[1] + " quads in " + drawn[2] + " draws");
        }
    }

    /** Looks for sky in the ground in all directions, from where the client is. */
    private static void lookAround(ClientGameTestContext context, String where) {
        for (int i = 0; i < 12; i++) {
            float yaw = 30 * i + 7;
            float pitch = 3 + 7 * (i % 4);
            context.runOnClient(minecraft -> {
                minecraft.player.setYRot(yaw);
                minecraft.player.setXRot(pitch);
                minecraft.player.yRotO = yaw;
                minecraft.player.xRotO = pitch;
            });
            context.waitTicks(2);
            int holes = holes(marked(context, where + "-" + (int) yaw), true, !where.startsWith("moon"))
                    .cardinality();
            if (holes > 0) {
                throw new AssertionError(where + ", " + yaw + " round, " + pitch + " down: the sky shows through the "
                        + "ground, " + holes + " pixels");
            }
        }
        WorldEngineMod.LOGGER.info("Far terrain {}: no sky in the ground all around", where);
    }

    /**
     * Pixels of sky that aren't part of the one above, if that is in the picture. What is within {@link #NOTCH} of it is:
     * a gap in a ridge may be narrower than a pixel, and be seen in some rows only. Where there are {@code trees}, so is
     * what is close under it. Raindrops in front of the sky don't end it.
     */
    private static BitSet holes(Path picture, boolean above, boolean trees) {
        BufferedImage image = read(picture);
        int width = image.getWidth();
        int height = image.getHeight();
        boolean[] seen = new boolean[width * height];
        ArrayDeque<Integer> next = new ArrayDeque<>();
        for (int x = 0; above && x < width; x++) {
            next.add(x);
        }
        while (!next.isEmpty()) {
            int at = next.remove();
            int x = at % width;
            int y = at / width;
            if (seen[at] || !sky(image, x, y) && !drop(image.getRGB(x, y))) {
                continue;
            }
            seen[at] = true;
            for (int besideY = Math.max(y - NOTCH, 0); besideY <= Math.min(y + NOTCH, height - 1); besideY++) {
                for (int besideX = Math.max(x - NOTCH, 0); besideX <= Math.min(x + NOTCH, width - 1); besideX++) {
                    if (!seen[besideY * width + besideX]) {
                        next.add(besideY * width + besideX);
                    }
                }
            }
        }
        BitSet holes = new BitSet(seen.length);
        for (int at = 0; at < seen.length; at++) {
            if (seen[at] || !sky(image, at % width, at / width)) {
                continue;
            }
            boolean ridge = false;
            for (int up = 1; trees && up <= TRUNKS && at >= up * width; up++) {
                ridge |= seen[at - up * width];
            }
            holes.set(at, !ridge);
        }
        return holes;
    }

    /** Whether a pixel of a {@link #marked} picture has much of {@link #MARK} in it, behind something clear. */
    private static boolean drop(int color) {
        return Math.min(color >> 16 & 0xFF, color & 0xFF) > (color >> 8 & 0xFF) + 48;
    }

    /** Whether nothing is drawn at a pixel of a {@link #marked} picture. */
    static boolean sky(BufferedImage image, int x, int y) {
        return (image.getRGB(x, y) & 0xFFFFFF) == MARK;
    }

    static BufferedImage read(Path picture) {
        try {
            return ImageIO.read(picture.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Pixels in which two pictures differ by more than the eye would notice. */
    static int different(Path first, Path second) {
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
