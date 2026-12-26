package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.client.ship.PilotSeat;
import io.github.chabelabela.worldengine.content.ParachuteBlock;
import io.github.chabelabela.worldengine.content.ParachuteBlock.Canopy;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.nativebridge.ShipAir;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import java.util.Arrays;
import java.util.Comparator;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * A capsule comes home (M5d): out of a low orbit into the air, which glows around it while its heat shield takes the heat;
 * then down on parachutes, and into the sea, where it floats. The pilot does no more than press a key once.
 */
public class HomeClientGameTest extends AboardClientGameTest {
    /** The way the pilot looks, in degrees from ahead and down. */
    private float lookYaw;
    private float lookPitch;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            context.runOnClient(minecraft -> minecraft.options.renderDistance().set(8));
            build();
            sit();
            comeDown();
            land();
            burn();
        }
    }

    private static void check(boolean right, String what) {
        if (!right) {
            throw new AssertionError(what);
        }
    }

    /** Five wide: a heat shield, a floor with the core in it, a cabin with windows, a pointed roof and three parachutes. */
    private void build() {
        command("gamerule log_admin_commands false");
        command("gamerule send_command_feedback false");
        command("weather clear");
        command("time set 4000");
        command("gamemode creative @a");
        context.waitTicks(20);
        BlockPos core = server.computeOnServer(s -> s.overworld().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,
                player(s).blockPosition()).above(6));
        disc(core, -1, "worldengine:heat_shield");
        disc(core, 0, "worldengine:airframe");
        set(core, 0, 0, 0, "worldengine:ship_core");
        for (int y = 1; y <= 2; y++) {
            for (int i = -1; i <= 1; i++) {
                String wall = y == 2 && i == 0 ? "minecraft:glass" : "worldengine:airframe";
                set(core, i, y, -2, wall);
                set(core, i, y, 2, wall);
                set(core, -2, y, i, wall);
                set(core, 2, y, i, wall);
            }
        }
        for (int[] corner : new int[][] {{-1, -1}, {-1, 1}, {1, -1}, {1, 1}}) {
            for (int y = 1; y <= 2; y++) {
                set(core, 2 * corner[0], y, corner[1], "worldengine:airframe");
                set(core, corner[0], y, 2 * corner[1], "worldengine:airframe");
            }
        }
        for (int i = -1; i <= 1; i++) {
            set(core, i, 3, -2, "worldengine:airframe_stairs[facing=south]");
            set(core, i, 3, 2, "worldengine:airframe_stairs[facing=north]");
            set(core, -2, 3, i, "worldengine:airframe_stairs[facing=east]");
            set(core, 2, 3, i, "worldengine:airframe_stairs[facing=west]");
            for (int j = -1; j <= 1; j++) {
                set(core, i, 3, j, "worldengine:airframe");
            }
        }
        for (int[] at : new int[][] {{0, -1}, {-1, 1}, {1, 1}}) {
            set(core, at[0], 4, at[1], "worldengine:parachute");
        }
        set(core, 0, 1, 0, "worldengine:control_seat[facing=north]");
        command("tp @a %.1f %d %.1f 90 40", core.getX() + 1.5, core.getY() + 1, core.getZ() + 0.5);
        context.waitTicks(10);
        command("worldengine ship assemble %d %d %d", core.getX(), core.getY(), core.getZ());
        id = server.computeOnServer(s -> ShipHost.of(s.overworld()).ships().all().stream()
                .max(Comparator.comparingInt(ShipRecord::id)).orElseThrow().id());
        context.waitFor(minecraft -> ClientShips.drawnHash(id).isPresent(), TIMEOUT);
        waitAboard();
    }

    private void disc(BlockPos core, int y, String block) {
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                if (Math.abs(x) + Math.abs(z) < 4) {
                    set(core, x, y, z, block);
                }
            }
        }
    }

    private void set(BlockPos core, int x, int y, int z, String block) {
        command("setblock %d %d %d %s", core.getX() + x, core.getY() + y, core.getZ() + z, block);
    }

    private void sit() {
        for (int t = 0; t < 5; t++) {
            context.runOnClient(minecraft -> {
                Vec3 way = frame(minecraft).toWorld(new Vec3(0.5, 1.4, 0.5))
                        .subtract(minecraft.player.getEyePosition()).normalize();
                minecraft.player.setYRot((float) Math.toDegrees(Math.atan2(-way.x, way.z)));
                minecraft.player.setXRot((float) -Math.toDegrees(Math.asin(way.y)));
            });
            context.waitTick();
        }
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitFor(minecraft -> SeatEntity.of(minecraft.player) != null, TIMEOUT);
        context.waitTicks(3);
    }

    /** Turns the pilot's head, or the camera outside, {@code yaw} to the right of ahead and {@code pitch} down. */
    private void look(CameraType type, float yaw, float pitch) {
        context.runOnClient(minecraft -> {
            minecraft.options.setCameraType(type);
            PilotSeat.turn(minecraft.player, (yaw - lookYaw) / 0.15, (pitch - lookPitch) / 0.15);
        });
        lookYaw = yaw;
        lookPitch = pitch;
        context.waitTicks(3);
    }

    /** What the server has of the ship now. */
    private record Now(boolean orbit, double altitude, double hottest, double strain, ShipAir air, int blocks,
            boolean open) {
    }

    private Now now() {
        return server.computeOnServer(s -> {
            ShipRecord ship = ship(s);
            return new Now(ship.orbit() != null, ShipHost.altitude(ship), ship.skin().hottest(), ship.skin().strain(),
                    ship.air(), ship.blockCount(), ship.parts().parachutes(Canopy.OPEN) > 0);
        });
    }

    /** Out of an orbit that dips into the air, bottom first. */
    private void comeDown() {
        int blocks = now().blocks;
        server.runOnServer(s -> {
            double r = Planets.HOME.radius() + 1_750;
            Vector3d out = new Vector3d(-0.6, 0, 0.8);
            Vector3d way = new Vector3d(0.8, 0, 0.6).mul(Math.cos(0.17)).sub(new Vector3d(out).mul(Math.sin(0.17)));
            Quaterniond turn = new Quaterniond().rotationTo(new Vector3d(0, 1, 0), new Vector3d(way).negate());
            double v = 320;
            ShipHost.of(s.overworld()).putInOrbit(id, 0, new ShipMotion(out.x * r, out.y * r, out.z * r, turn.x, turn.y,
                    turn.z, turn.w, way.x * v, way.y * v, way.z * v, 0, 0, 0));
        });
        context.waitFor(minecraft -> minecraft.player.position().x > 1_000_000, TIMEOUT);
        double hottest = 0;
        double strain = 0;
        int pictures = 0;
        boolean seated = true;
        Now now = now();
        for (int t = 0; now.altitude > 700; t++) {
            check(t < 1_200, "it comes down: " + now);
            if (now.hottest > hottest) {
                hottest = now.hottest;
            }
            strain = Math.max(strain, now.strain);
            if (t % 100 == 50 && now.air.density() > 0) {
                WorldEngineMod.LOGGER.info("Home: tick {}: {}", t, now);
            }
            double[] at = {1_700, 1_500, 1_350, 1_230, 1_000, 850};
            if (pictures < at.length && now.altitude < at[pictures]) {
                look(CameraType.THIRD_PERSON_BACK, 40, 10);
                context.takeScreenshot("worldengine-home-1-outside-" + pictures);
                if (pictures == 2 || pictures == 5) {
                    look(CameraType.THIRD_PERSON_BACK, -140, -35);
                    context.takeScreenshot("worldengine-home-2-below-" + pictures);
                    look(CameraType.FIRST_PERSON, 0, 0);
                    context.takeScreenshot("worldengine-home-3-inside-" + pictures);
                }
                pictures++;
            }
            context.waitTick();
            now = now();
            seated &= context.computeOnClient(minecraft -> SeatEntity.of(minecraft.player) != null);
        }
        WorldEngineMod.LOGGER.info("Home: {} K at most, {} of what it stands; now {}", hottest, strain, now);
        check(seated, "the pilot sits all the way");
        check(now.blocks == blocks, "nothing has burnt: " + now.blocks + " of " + blocks + " blocks are left");
        check(hottest > 1_100, "it was hot outside: " + hottest);
    }

    /** Down on the parachute, and into the sea. */
    private void land() {
        context.getInput().pressKey(InputConstants.KEY_V);
        context.waitTicks(5);
        check(server.computeOnServer(s -> ship(s).parts().parachutes(Canopy.PACKED)) == 0, "the parachutes are wanted");
        look(CameraType.THIRD_PERSON_BACK, 40, -5);
        context.takeScreenshot("worldengine-home-4-waiting");
        BlockPos sea = server.computeOnServer(s -> sea(s.overworld()));
        Now now = now();
        for (int t = 0; !now.open; t++) {
            check(t < 300 && now.altitude > 60, "the parachutes open: " + now);
            context.waitTick();
            now = now();
        }
        WorldEngineMod.LOGGER.info("Home: open at {}", now);
        context.waitTicks(15);
        context.takeScreenshot("worldengine-home-5-opens");
        for (int t = 0; now().air.speed() > 25; t++) {
            check(t < 200 && now().altitude > 250, "that slows it down well above the hills: " + now());
            context.waitTick();
        }
        WorldEngineMod.LOGGER.info("Home: slow at {}", now());
        // On the way down over the sea.
        server.runOnServer(s -> {
            ShipMotion m = ship(s).motion();
            ShipHost.of(s.overworld()).setMotion(id, new ShipMotion(sea.getX(), LevelShape.SEA_LEVEL + 110, sea.getZ(),
                    m.qx(), m.qy(), m.qz(), m.qw(), 0, -15, 0, 0, 0, 0));
        });
        context.waitTicks(80);
        look(CameraType.THIRD_PERSON_BACK, 40, -20);
        context.takeScreenshot("worldengine-home-6-canopy");
        look(CameraType.THIRD_PERSON_BACK, 140, 35);
        context.takeScreenshot("worldengine-home-7-over-the-sea");
        look(CameraType.FIRST_PERSON, 0, -70);
        context.takeScreenshot("worldengine-home-8-inside");
        look(CameraType.THIRD_PERSON_BACK, 40, 15);
        double fastest = 0;
        now = now();
        for (int t = 0; now.altitude > 3; t++) {
            check(t < 900, "it gets down: " + now);
            fastest = -server.computeOnServer(s -> ship(s).motion().vy());
            context.waitTick();
            now = now();
        }
        WorldEngineMod.LOGGER.info("Home: down at {} m/s, {}", fastest, now);
        check(fastest > 3 && fastest < 11, "gently: " + fastest + " m/s");
        context.takeScreenshot("worldengine-home-9-splash");
        context.waitTicks(160);
        context.takeScreenshot("worldengine-home-10-afloat");
        double[] rests = server.computeOnServer(s -> new double[] {ship(s).afloat().displaced(),
            ShipHost.altitude(ship(s)), ship(s).motion().vy(), ship(s).blockCount()});
        check(rests[0] > 5 && rests[1] > -4 && Math.abs(rests[2]) < 0.5, "it floats: "
                + Arrays.toString(rests));
        check(context.computeOnClient(minecraft -> SeatEntity.of(minecraft.player) != null), "the pilot is well");
    }

    /** The same capsule with wood in place of its shield doesn't make it. */
    private void burn() {
        server.runOnServer(s -> {
            ShipRecord ship = ship(s);
            ServerLevel level = s.overworld();
            for (BlockPos pos : BlockPos.betweenClosed(ship.anchor().offset(-2, -1, -2), ship.anchor().offset(2, 4, 2))) {
                BlockState state = level.getBlockState(pos);
                if (state.is(WorldEngineBlocks.heatShield())) {
                    level.setBlockAndUpdate(pos, Blocks.OAK_PLANKS.defaultBlockState());
                } else if (state.is(WorldEngineBlocks.parachute())) {
                    level.setBlockAndUpdate(pos, state.setValue(ParachuteBlock.CANOPY, Canopy.PACKED));
                }
            }
            ShipHost.of(level).setMotion(id, new ShipMotion(0, LevelShape.SEA_LEVEL + 900, 0, 0, 0, Math.sqrt(0.5),
                    Math.sqrt(0.5), 300, 0, 0, 0, 0, 0));
        });
        int blocks = now().blocks;
        look(CameraType.THIRD_PERSON_BACK, -70, 10);
        for (int i = 0; i < 6; i++) {
            context.waitTicks(16);
            context.takeScreenshot("worldengine-home-11-burns-" + i);
        }
        int left = now().blocks;
        WorldEngineMod.LOGGER.info("Home: {} of {} blocks are left without a shield", left, blocks);
        check(left < blocks, "wood burns away: " + left + " of " + blocks);
        check(server.computeOnServer(s -> ShipHost.of(s.overworld()).failure() == null), "physics runs");
    }

    /** Somewhere in the open sea. */
    private static BlockPos sea(ServerLevel level) {
        var chunks = level.getChunkSource();
        for (int reach = 200; reach < 7_000; reach += 200) {
            for (int[] way : new int[][] {{1, 0}, {0, 1}, {-1, 0}, {0, -1}, {1, 1}, {-1, 1}, {1, -1}, {-1, -1}}) {
                int x = way[0] * reach;
                int z = way[1] * reach;
                boolean deep = true;
                for (int i = 0; i < 9 && deep; i++) {
                    deep = chunks.getGenerator().getBaseHeight(x + (i % 3 - 1) * 60, z + (i / 3 - 1) * 60,
                            Heightmap.Types.OCEAN_FLOOR_WG, level, chunks.randomState()) < LevelShape.SEA_LEVEL - 12;
                }
                if (deep) {
                    return new BlockPos(x, LevelShape.SEA_LEVEL, z);
                }
            }
        }
        throw new AssertionError("no sea");
    }
}
