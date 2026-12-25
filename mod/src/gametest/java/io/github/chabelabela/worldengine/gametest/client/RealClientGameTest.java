package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.far.FarSettings;
import io.github.chabelabela.worldengine.level.RealGroundCheck;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.resources.Identifier;

/**
 * What is really there is seen from afar (M4e): trees as they grew, and a tower that somebody builds, from the ground
 * and from high above, until it is torn down, and after the world was closed and opened again.
 */
public class RealClientGameTest implements FabricClientGameTest {
    /** The tower's corner, out of the chunks' reach from where it is looked at. */
    private static final int TOWER = 608;
    private static final String FILL = "fill " + TOWER + " 60 0 " + (TOWER + 15) + " 120 15 minecraft:";

    private ClientGameTestContext context;
    private TestSingleplayerContext game;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        TestWorldSave save;
        try (TestSingleplayerContext singleplayer = context.worldBuilder()
                .adjustSettings(creator -> {
                    creator.setSeed("worldengine");
                    creator.setWorldType(creator.getNormalPresetList().stream()
                            .filter(type -> type.preset() != null
                                    && type.preset().is(Identifier.fromNamespaceAndPath("worldengine", "universe")))
                            .findFirst().orElseThrow());
                })
                .create()) {
            game = singleplayer;
            save = singleplayer.getWorldSave();
            command("gamemode spectator @a");
            command("weather clear");
            command("time set 6000");
            command("gamerule advance_time false");
            options();
            look("before", "0 130 0 -90 5", false);
            command("forceload add " + TOWER + " 0 " + (TOWER + 15) + " 15");
            context.waitTicks(40);
            command(FILL + "red_concrete");
            look("tower", "0 130 0 -90 5", true);
            look("tower-from-above", (TOWER + 8) + " 1100 8 -90 90", true);
            command(FILL + "air");
            look("torn-down", "0 130 0 -90 5", false);
            command(FILL + "red_concrete");
            command("forceload remove all");
            look("built-again", "0 130 0 -90 5", true);
            bothWays("trees", "0 140 0 -90 60", 8);
            bothWays("sea", "-88 140 -88 180 60", 5);
            noLine("-88 90 -88 180 15");
        }
        try (TestSingleplayerContext singleplayer = save.open()) {
            game = singleplayer;
            options();
            look("opened-again", "0 130 0 -90 5", true);
        }
    }

    private void command(String command) {
        game.getServer().runCommand(command);
    }

    private void options() {
        context.runOnClient(minecraft -> {
            if (!minecraft.gui.hud.isHidden()) {
                minecraft.gui.hud.toggle();
            }
            minecraft.options.setCameraType(CameraType.FIRST_PERSON);
            FarSettings.set(FarSettings.NORMAL);
            minecraft.options.cloudStatus().set(CloudStatus.OFF);
        });
    }

    /** Looks from a place, and checks whether the tower is there. */
    private void look(String name, String where, boolean tower) {
        command("tp @a " + where);
        // Until the server has looked at what has changed, and has told.
        context.waitTicks(100);
        FarClientGameTest.settle(context, "real-" + name);
        BufferedImage picture = FarClientGameTest.read(context.takeScreenshot("worldengine-real-" + name));
        int red = 0;
        // It is close to the middle: elsewhere there may be bark that is nearly as red.
        int middleX = picture.getWidth() / 2;
        int middleY = picture.getHeight() / 2;
        for (int y = middleY - 60; y < middleY + 60; y++) {
            for (int x = middleX - 40; x < middleX + 60; x++) {
                int color = picture.getRGB(x, y);
                red += (color >> 16 & 0xFF) > (color >> 8 & 0xFF) + 40 ? 1 : 0;
            }
        }
        WorldEngineMod.LOGGER.info("Real ground {}: {} red pixels", name, red);
        if (tower ? red < 15 : red > 0) {
            throw new AssertionError(name + ": " + red + " red pixels");
        }
    }

    /**
     * The finest tiles have every tree where it grew, and a wood and a shallow sea look the same drawn from them as from
     * their blocks: they are at most {@code most} of 255 apart, seen {@code from} a place that is high up.
     */
    private void bothWays(String what, String from, double most) {
        // All that is in the picture is within ten chunks, and nothing within two.
        command("tp @a " + from);
        int distance = context.computeOnClient(minecraft -> minecraft.options.renderDistance().get());
        context.runOnClient(minecraft -> minecraft.options.renderDistance().set(12));
        // Leaves decay and bamboo grows, and it is known only some time later.
        command("gamerule random_tick_speed 0");
        context.waitTicks(200);
        context.waitFor(minecraft -> minecraft.levelRenderer.hasRenderedAllSections(), 6_000);
        FarClientGameTest.settle(context, "real-" + what);
        int wrong = game.getServer().computeOnServer(server -> RealGroundCheck.wrong(server.overworld(), 0, 0, 96));
        WorldEngineMod.LOGGER.info("Real ground: {} of {} columns have the wrong height", wrong, 192 * 192);
        if (wrong > 0) {
            throw new AssertionError(wrong + " columns have the wrong height");
        }
        Path blocks = context.takeScreenshot("worldengine-real-" + what + "-as-blocks");
        context.runOnClient(minecraft -> minecraft.options.renderDistance().set(2));
        context.waitTicks(60);
        FarClientGameTest.settle(context, "real-" + what + "-far");
        Path far = context.takeScreenshot("worldengine-real-" + what + "-from-tiles");
        context.runOnClient(minecraft -> minecraft.options.renderDistance().set(distance));
        BufferedImage picture = FarClientGameTest.read(blocks);
        double textured = (double) FarClientGameTest.different(blocks, far) / (picture.getWidth() * picture.getHeight());
        double off = apart(picture, FarClientGameTest.read(far));
        WorldEngineMod.LOGGER.info("Real ground: {} as blocks and as tiles is {} of 255 apart; {} of the pixels differ",
                what, off, textured);
        if (textured < 0.15) {
            // Blocks have textures, and tiles have none. Those of sand and water are hardly seen.
            throw new AssertionError("only " + textured + " of the first picture is blocks");
        }
        if (off > most) {
            throw new AssertionError(what + " as blocks and as tiles is " + off + " of 255 apart");
        }
    }

    /** Over a shallow sea nothing shows where Minecraft's chunks end, such as a line of water seen through water. */
    private void noLine(String from) {
        command("tp @a " + from);
        int distance = context.computeOnClient(minecraft -> minecraft.options.renderDistance().get());
        context.runOnClient(minecraft -> minecraft.options.renderDistance().set(6));
        context.waitTicks(100);
        context.waitFor(minecraft -> minecraft.levelRenderer.hasRenderedAllSections(), 6_000);
        FarClientGameTest.settle(context, "real-chunks-end");
        BufferedImage picture = FarClientGameTest.read(context.takeScreenshot("worldengine-real-chunks-end"));
        context.runOnClient(minecraft -> minecraft.options.renderDistance().set(distance));
        int line = 0;
        for (int y = 5; y < picture.getHeight() - 5; y++) {
            for (int x = 0; x < picture.getWidth(); x++) {
                line += bluer(picture.getRGB(x, y), picture.getRGB(x, y - 5), picture.getRGB(x, y + 5)) ? 1 : 0;
            }
        }
        WorldEngineMod.LOGGER.info("Real ground: {} pixels of water are bluer than what is above and below", line);
        // Some of those there always are, where the sea gets deeper. A line all along the chunks' edge has 1,400.
        if (line > 400) {
            throw new AssertionError(line + " pixels of a blue line in the sea");
        }
    }

    /** Whether a pixel is of water, and of clearly bluer water than two others. */
    private static boolean bluer(int color, int above, int below) {
        int blue = color & 0xFF;
        return blue > (color >> 8 & 0xFF) + 30
                && (color >> 16 & 0xFF) + 12 < Math.min(above >> 16 & 0xFF, below >> 16 & 0xFF)
                && blue + 2 >= Math.min(above & 0xFF, below & 0xFF);
    }

    /** How different two pictures are to an eye that doesn't see squares of 8 by 8 pixels, on average. */
    private static double apart(BufferedImage a, BufferedImage b) {
        double sum = 0;
        int squares = 0;
        for (int y = 0; y + 8 <= a.getHeight(); y += 8) {
            for (int x = 0; x + 8 <= a.getWidth(); x += 8) {
                for (int shift = 0; shift <= 16; shift += 8) {
                    int off = 0;
                    for (int i = 0; i < 64; i++) {
                        off += (a.getRGB(x + i % 8, y + i / 8) >> shift & 0xFF) - (b.getRGB(x + i % 8, y + i / 8) >> shift & 0xFF);
                    }
                    sum += Math.abs(off / 64.0) / 3;
                }
                squares++;
            }
        }
        return sum / squares;
    }
}
