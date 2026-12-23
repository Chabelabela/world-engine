package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.sync.ShipCopy;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import java.util.TreeMap;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Ships in a real client (M2c): a gold structure is built on the ground of a World Engine world and assembled, and
 * the test checks that the client gets a copy that matches the server's, that the ship is drawn where the structure
 * was (screenshots, counting gold pixels), that an edit in its plot reaches the client, that its plot is not drawn as
 * terrain, and that a ship comes back, lit, to a player who returns. A second ship is dropped beside the first to fall
 * and tip over onto it. At the end the world is saved, closed and opened again, and both ships must be where they were.
 * The screenshots are also for a person to look at (CI uploads them).
 * Runs with {@code ./gradlew runClientGameTest}; it needs a display (CI uses a virtual one).
 */
public class ShipClientGameTest implements FabricClientGameTest {
    /** Ticks to wait for something the client should see within a few seconds. */
    private static final int TIMEOUT = 400;

    @Override
    public void runTest(ClientGameTestContext context) {
        TestWorldSave save;
        Map<Integer, double[]> saved;
        int goldBefore;
        try (TestSingleplayerContext singleplayer = context.worldBuilder()
                .adjustSettings(creator -> creator.setWorldType(creator.getNormalPresetList().stream()
                        .filter(type -> type.preset() != null
                                && type.preset().is(Identifier.fromNamespaceAndPath("worldengine", "universe")))
                        .findFirst().orElseThrow()))
                .create()) {
            TestServerContext server = singleplayer.getServer();
            server.runCommand("gamemode spectator @a");
            server.runCommand("weather clear");
            server.runCommand("time set 6000");
            int x = 0;
            int z = 40;
            // The player's chunks are loaded with tickets, so commands can change blocks there.
            server.runCommand(String.format(Locale.ROOT, "tp @a %.1f 200 %.1f 0 17", x + 0.5, z - 9.5));
            server.waitFor(s -> s.overworld().isLoaded(new BlockPos(x - 6, 0, z - 6))
                    && s.overworld().isLoaded(new BlockPos(x + 12, 0, z + 6))
                    && s.overworld().isLoaded(new BlockPos(x - 6, 0, z + 6))
                    && s.overworld().isLoaded(new BlockPos(x + 12, 0, z - 6)), TIMEOUT);
            int ground = server.computeOnServer(
                    s -> s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, x, z));
            int y = ground + 1; // the structure's floor
            server.runCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:stone", x - 4, ground,
                    z - 4, x + 10, ground, z + 4));
            server.runCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:gold_block", x - 2, y,
                    z - 2, x + 2, y + 1, z + 2));
            server.runCommand(String.format(Locale.ROOT, "setblock %d %d %d minecraft:glass", x - 1, y + 2, z - 1));
            server.runCommand(String.format(Locale.ROOT, "setblock %d %d %d minecraft:torch", x + 1, y + 2, z + 1));
            server.runCommand(String.format(Locale.ROOT, "setblock %d %d %d minecraft:chest", x - 1, y + 2, z + 1));
            server.runCommand(String.format(Locale.ROOT, "setblock %d %d %d worldengine:ship_core", x, y + 2, z));
            String view = String.format(Locale.ROOT, "tp @a %.1f %d %.1f 0 17", x + 0.5, y + 4, z - 9.5);
            server.runCommand(view);
            context.waitTicks(100);
            int before = goldIn(context.takeScreenshot("worldengine-ship-1-before-assembly"));
            if (before < 2_000) {
                throw new AssertionError("the structure should fill the view before assembly: " + before
                        + " gold pixels");
            }

            server.runCommand(String.format(Locale.ROOT, "worldengine ship assemble %d %d %d", x, y + 2, z));
            int id = server.computeOnServer(s -> newest(s).id());
            long hash = expectInSync(context, server, id, "after assembly");
            context.waitTicks(10);
            int after = goldIn(context.takeScreenshot("worldengine-ship-2-assembled"));
            if (after < before / 2) {
                throw new AssertionError("the ship should be drawn where the structure was: " + after
                        + " gold pixels, " + before + " before");
            }
            if (context.computeOnClient(minecraft -> ClientShips.meshedSections(id)) == 0) {
                throw new AssertionError("the ship has no meshes");
            }

            // An edit in the plot reaches the client.
            server.runOnServer(s -> {
                BlockPos anchor = ship(s, id).anchor();
                s.overworld().setBlock(anchor.offset(0, -1, -2), Blocks.DIAMOND_BLOCK.defaultBlockState(),
                        Block.UPDATE_ALL);
            });
            server.waitFor(s -> {
                Long now = serverHash(s, id);
                return now != null && now != hash;
            }, TIMEOUT);
            expectInSync(context, server, id, "after an edit");
            context.waitTicks(10);
            context.takeScreenshot("worldengine-ship-3-edited");

            // A second ship, an upside-down L dropped beside the first with its arm over it: it lands on its foot and
            // tips over onto the first.
            int high = y + 7;
            server.runCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:gold_block", x + 6, high,
                    z, x + 6, high + 3, z));
            server.runCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:gold_block", x + 3, high + 3,
                    z, x + 5, high + 3, z));
            server.runCommand(String.format(Locale.ROOT, "setblock %d %d %d worldengine:ship_core", x + 6, high + 4,
                    z));
            server.runCommand(String.format(Locale.ROOT, "tp @a %.1f %d %.1f 0 15", x + 3.5, y + 7, z - 14.5));
            server.runCommand(String.format(Locale.ROOT, "worldengine ship assemble %d %d %d", x + 6, high + 4, z));
            int second = server.computeOnServer(s -> newest(s).id());
            if (second == id) {
                throw new AssertionError("the second structure should be assembled");
            }
            expectInSync(context, server, second, "the second ship");
            context.takeScreenshot("worldengine-ship-4-falling");
            server.waitFor(s -> {
                ShipHost host = ShipHost.of(s.overworld());
                return host != null && host.latest(second) != null && host.latest(second).sleeping();
            }, TIMEOUT);
            context.waitTicks(10);
            context.takeScreenshot("worldengine-ship-5-landed");

            // At the plot, seen as the structure was, the ship's blocks are on the client but not drawn as terrain.
            BlockPos anchor = server.computeOnServer(s -> ship(s, id).anchor());
            server.runCommand(String.format(Locale.ROOT, "tp @a %.1f %d %.1f 0 17", anchor.getX() + 0.5,
                    anchor.getY() + 2, anchor.getZ() - 9.5));
            context.waitTicks(100);
            if (!context.computeOnClient(minecraft -> minecraft.level.getBlockState(anchor.offset(0, -1, 0))
                    .is(Blocks.GOLD_BLOCK))) {
                throw new AssertionError("the client should have the plot's blocks");
            }
            int atPlot = goldIn(context.takeScreenshot("worldengine-ship-6-plot-hidden"));
            if (atPlot > before / 20) {
                throw new AssertionError("the plot should not be drawn as terrain: " + atPlot + " gold pixels");
            }
            if (context.computeOnClient(minecraft -> ClientShips.meshedSections(id)) != 0) {
                throw new AssertionError("a ship far away should be forgotten");
            }

            // Back at the ship, it comes back, lit as before.
            server.runCommand(view);
            expectInSync(context, server, id, "after coming back");
            context.waitTicks(10);
            int back = goldIn(context.takeScreenshot("worldengine-ship-7-back"));
            if (back < before / 2) {
                throw new AssertionError("the ship should be drawn again, lit: " + back + " gold pixels, " + before
                        + " before");
            }
            goldBefore = before;
            saved = server.computeOnServer(ShipClientGameTest::positions);
            save = singleplayer.getWorldSave();
        }

        // Saved, closed and opened again: the ships are read from disk, and stay where they were.
        try (TestSingleplayerContext reopened = save.open()) {
            TestServerContext server = reopened.getServer();
            for (int id : saved.keySet()) {
                expectInSync(context, server, id, "after reopening");
            }
            context.waitTicks(100); // long enough to see a ship that fell for want of its ground
            Map<Integer, double[]> now = server.computeOnServer(ShipClientGameTest::positions);
            for (Map.Entry<Integer, double[]> ship : saved.entrySet()) {
                double[] was = ship.getValue();
                double[] is = now.get(ship.getKey());
                if (is == null || Math.abs(is[0] - was[0]) > 0.5 || Math.abs(is[1] - was[1]) > 0.5
                        || Math.abs(is[2] - was[2]) > 0.5) {
                    throw new AssertionError("ship " + ship.getKey() + " was at " + Arrays.toString(was)
                            + " when saved and is at " + Arrays.toString(is));
                }
            }
            int reloaded = goldIn(context.takeScreenshot("worldengine-ship-8-reopened"));
            if (reloaded < goldBefore / 2) {
                throw new AssertionError("the ship should be drawn after reopening: " + reloaded + " gold pixels, "
                        + goldBefore + " before");
            }
        }
    }

    /** Where each ship is, by id. */
    private static Map<Integer, double[]> positions(MinecraftServer server) {
        Map<Integer, double[]> positions = new TreeMap<>();
        for (ShipRecord ship : ShipHost.of(server.overworld()).ships().all()) {
            positions.put(ship.id(), new double[] {ship.motion().x(), ship.motion().y(), ship.motion().z()});
        }
        return positions;
    }

    private static ShipRecord newest(MinecraftServer server) {
        return ShipHost.of(server.overworld()).ships().all().stream()
                .max(java.util.Comparator.comparingInt(ShipRecord::id)).orElseThrow();
    }

    private static ShipRecord ship(MinecraftServer server, int id) {
        return ShipHost.of(server.overworld()).ships().get(id);
    }

    /** The hash of the server's copy of ship {@code id}, as players are sent it, or null if no one sees the ship. */
    private static Long serverHash(MinecraftServer server, int id) {
        ShipCopy copy = ShipHost.of(server.overworld()).sync().copyOf(id);
        return copy == null ? null : copy.hash();
    }

    /** Waits until the client draws ship {@code id} from a copy that matches the server's; returns its hash. */
    private static long expectInSync(ClientGameTestContext context, TestServerContext server, int id, String when) {
        OptionalLong drawn = OptionalLong.empty();
        Long ours = null;
        for (int t = 0; t < TIMEOUT; t++) {
            drawn = context.computeOnClient(minecraft -> ClientShips.drawnHash(id));
            ours = server.computeOnServer(s -> serverHash(s, id));
            if (drawn.isPresent() && ours != null && drawn.getAsLong() == ours) {
                return ours;
            }
            context.waitTick();
        }
        throw new AssertionError("ship " + id + " " + when + ": the client draws " + drawn + ", the server has "
                + ours);
    }

    /** How many pixels of {@code screenshot} are the yellow of gold blocks, lit or in shade. */
    private static int goldIn(Path screenshot) {
        BufferedImage image;
        try {
            image = ImageIO.read(screenshot.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        int count = 0;
        for (int py = 0; py < image.getHeight(); py++) {
            for (int px = 0; px < image.getWidth(); px++) {
                int rgb = image.getRGB(px, py);
                int r = rgb >> 16 & 0xFF;
                int g = rgb >> 8 & 0xFF;
                int b = rgb & 0xFF;
                if (r > 150 && g > 110 && b < g / 2 && r - b > 100) {
                    count++;
                }
            }
        }
        return count;
    }
}
