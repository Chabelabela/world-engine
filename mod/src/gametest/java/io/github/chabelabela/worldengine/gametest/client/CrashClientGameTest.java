package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * Two planes that end badly (M5e): one that is watched from the ground as it flies into it and comes apart, and one whose
 * pilot is told how it strains in a roll, and sits in it when it comes down too hard.
 */
public class CrashClientGameTest extends AboardClientGameTest {
    /** The top of the stone that they come down on. */
    private int ground;
    private BlockPos field;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            context.runOnClient(minecraft -> minecraft.options.renderDistance().set(8));
            level();
            watchOneCrash();
            crashInOne();
        }
    }

    private static void check(boolean right, String what) {
        if (!right) {
            throw new AssertionError(what);
        }
    }

    /** A field of stone, 60 blocks each way, with nothing over it. */
    private void level() {
        command("gamerule log_admin_commands false");
        command("gamerule send_command_feedback false");
        command("gamerule fall_damage false");
        command("weather clear");
        command("time set 4000");
        command("gamemode creative @a");
        context.waitTicks(20);
        field = server.computeOnServer(s -> s.overworld().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,
                player(s).blockPosition()));
        ground = field.getY();
        for (int x = -30; x < 30; x += 20) {
            for (int z = -30; z < 30; z += 20) {
                command("fill %d %d %d %d %d %d minecraft:air", field.getX() + x, ground, field.getZ() + z,
                        field.getX() + x + 19, ground + 19, field.getZ() + z + 19);
                command("fill %d %d %d %d %d %d minecraft:smooth_stone", field.getX() + x, ground - 1, field.getZ() + z,
                        field.getX() + x + 19, ground - 1, field.getZ() + z + 19);
            }
        }
    }

    /** A plane with a hull of airframe and wings of wood, so many blocks over the field; its nose points north. */
    private void plane(int up) {
        BlockPos core = field.above(up);
        fill(core, -1, -1, -6, 1, 1, 6, "worldengine:airframe");
        fill(core, 0, 0, -5, 0, 0, 5, "minecraft:air");
        fill(core, -1, 0, -6, 1, 1, -6, "minecraft:glass");
        fill(core, -8, 0, -1, -2, 0, 1, "minecraft:spruce_planks");
        fill(core, 2, 0, -1, 8, 0, 1, "minecraft:spruce_planks");
        fill(core, -3, 1, 6, 3, 1, 6, "minecraft:spruce_planks");
        fill(core, 0, 2, 5, 0, 4, 6, "minecraft:spruce_planks");
        fill(core, 0, -1, 0, 0, -1, 0, "worldengine:ship_core");
        fill(core, 0, 1, -3, 0, 2, -3, "minecraft:air");
        fill(core, 0, 1, -3, 0, 1, -3, "worldengine:control_seat[facing=north]");
        command("worldengine ship assemble %d %d %d", core.getX(), core.getY() - 1, core.getZ());
        id = server.computeOnServer(s -> ships(s).stream().max(Comparator.comparingInt(ShipRecord::id)).orElseThrow()
                .id());
        context.waitFor(minecraft -> ClientShips.drawnHash(id).isPresent(), TIMEOUT);
    }

    private void fill(BlockPos core, int x0, int y0, int z0, int x1, int y1, int z1, String block) {
        command("fill %d %d %d %d %d %d %s", core.getX() + x0, core.getY() + y0, core.getZ() + z0, core.getX() + x1,
                core.getY() + y1, core.getZ() + z1, block);
    }

    private static List<ShipRecord> ships(MinecraftServer s) {
        return List.copyOf(ShipHost.of(s.overworld()).ships().all());
    }

    private int blocks() {
        return server.computeOnServer(s -> ships(s).stream().mapToInt(ShipRecord::blockCount).sum());
    }

    /** The ship is at ({@code x}, {@code up}, {@code z}) of the field, turned by {@code q}, and moves so. */
    private void send(double x, double up, double z, double[] q, Vec3 v, Vec3 spin) {
        server.runOnServer(s -> ShipHost.of(s.overworld()).setMotion(id, new ShipMotion(field.getX() + x, ground + up,
                field.getZ() + z, q[0], q[1], q[2], q[3], v.x, v.y, v.z, spin.x, spin.y, spin.z)));
    }

    private void watchOneCrash() {
        plane(12);
        command("kill @e[type=item]");
        command("tp @a %d %d %d 90 14", field.getX() + 21, ground + 6, field.getZ() - 9);
        command("effect give @a minecraft:night_vision infinite 0 true");
        int whole = blocks();
        double half = Math.toRadians(-14) / 2; // nose down
        send(0, 9, 18, new double[] {Math.sin(half), 0, 0, Math.cos(half)}, new Vec3(0, -9, -30), Vec3.ZERO);
        for (int t = 0; t < 120; t++) {
            if (t >= 12 && t < 36 && t % 2 == 0 || t == 60 || t == 119) {
                context.takeScreenshot("worldengine-crash-1-watch-" + (t < 100 ? "0" : "") + t);
            }
            context.waitTick();
        }
        int left = blocks();
        int[] known = server.computeOnServer(s -> ships(s).stream().mapToInt(ShipRecord::id).sorted().toArray());
        int[] seen = context.computeOnClient(minecraft -> Arrays.stream(ClientShips.ids()).sorted().toArray());
        WorldEngineMod.LOGGER.info("Crash: {} of {} blocks are left, in {} pieces", left, whole, known.length);
        check(left < whole - 10 && left > whole / 4, "it breaks, but not to dust: " + left + " of " + whole);
        check(known.length > 1 && known.length < 12, "into pieces: " + known.length);
        check(Arrays.equals(known, seen), "the client has the same: " + Arrays.toString(seen) + ", "
                + Arrays.toString(known));
        for (int ship : known) {
            context.waitFor(minecraft -> ClientShips.drawnHash(ship).isPresent(), TIMEOUT);
        }
        fine();
        server.runOnServer(s -> ships(s).forEach(ship -> ShipHost.of(s.overworld()).remove(ship.id())));
        context.waitTicks(10);
    }

    private void crashInOne() {
        command("effect clear @a");
        plane(12);
        put(new Vec3(0.5, 1, -1.5), "180 40"); // on the roof, behind the seat
        waitAboard();
        for (int t = 0; t < 5; t++) {
            context.runOnClient(minecraft -> {
                Vec3 way = frame(minecraft).toWorld(new Vec3(0.5, 2.2, -2.5)).subtract(minecraft.player
                        .getEyePosition()).normalize();
                minecraft.player.setYRot((float) Math.toDegrees(Math.atan2(-way.x, way.z)));
                minecraft.player.setXRot((float) -Math.toDegrees(Math.asin(way.y)));
            });
            context.waitTick();
        }
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitFor(minecraft -> SeatEntity.of(minecraft.player) != null, TIMEOUT);
        command("gamemode survival @a");
        double told = 0;
        double roll = 1;
        for (; told < 0.8; roll += 0.1) {
            check(roll < 12, "it strains: " + told);
            send(0, 40, 0, new double[] {0, 0, 0, 1}, Vec3.ZERO, new Vec3(0, 0, roll));
            context.waitTicks(3);
            told = server.computeOnServer(s -> ship(s).strain());
        }
        context.waitTicks(2);
        context.takeScreenshot("worldengine-crash-2-strain");
        WorldEngineMod.LOGGER.info("Crash: rolling at {} rad/s asks for {} of what its weakest joint holds", roll, told);
        check(server.computeOnServer(s -> ships(s).size()) == 1, "it holds");
        int whole = blocks();
        send(0, 5, 0, new double[] {0, 0, 0, 1}, new Vec3(0, -14, -6), Vec3.ZERO);
        for (int t = 0; t < 40; t++) {
            if (t >= 2 && t < 12 && t % 2 == 0) {
                context.takeScreenshot("worldengine-crash-3-inside-" + (t < 10 ? "0" : "") + t);
            }
            context.waitTick();
        }
        context.takeScreenshot("worldengine-crash-3-inside-40");
        float health = context.computeOnClient(minecraft -> minecraft.player.getHealth());
        WorldEngineMod.LOGGER.info("Crash: the pilot has {} half hearts left, the plane {} of {} blocks", health,
                blocks(), whole);
        check(blocks() < whole, "it breaks");
        check(health > 0 && health < 19, "the pilot feels it: " + health);
        check(context.computeOnClient(minecraft -> SeatEntity.of(minecraft.player) != null), "and still sits there");
        fine();
    }

    private void fine() {
        check(server.computeOnServer(s -> ShipHost.of(s.overworld()).failure() == null), "physics runs");
    }
}
