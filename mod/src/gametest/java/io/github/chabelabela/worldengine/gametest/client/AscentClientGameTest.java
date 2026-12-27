package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.far.FarRenderer;
import io.github.chabelabela.worldengine.client.far.FarSettings;
import io.github.chabelabela.worldengine.client.far.FarTerrain;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * M4's exit test: a player stands on the deck of a ship that climbs from the ground to 10 km, through the change to
 * orbit, and records what they see. Nothing pops up on the way, and there is no seam ({@link Recording}).
 *
 * <p>With {@code WORLDENGINE_RECORDING} set in the environment the frames are kept in that folder, and with
 * {@code WORLDENGINE_CLOUDS} there are clouds in them.
 */
public class AscentClientGameTest extends AboardClientGameTest {
    /** How much higher the ship gets in a tick, as a part of its height, and in a frame once it slows down. */
    private static final double GROWTH = 0.01;
    /** So fast it climbs through the air at most, in m/s: any faster, and its deck would glow and burn. */
    private static final double FASTEST = 90;
    /** In orbit it is pushed every so many ticks: until the physics has gone on from there, it is where it was put. */
    private static final int PUSH_TICKS = 5;
    /** Above the air it gets so much faster each time, in m/s, until it is fast enough to coast to more than 10 km. */
    private static final double FASTER = 20;
    private static final double THROWN = 285;
    private static final double AIRLESS = 2_500;
    /** Higher up it coasts. */
    private static final double THROWN_AT = 4_500;
    private static final double TOP = 10_000;
    /** Above this many metres all of Minecraft's own chunks have given way to tiles, at this render distance. */
    private static final double CHUNKS_GONE = 200;
    /**
     * The most (of 255) that a square of the picture may change at once. A hole changes it by more than 100. Chunks
     * dissolve into tiles, but vines and leaves that hang from trees are there until the chunk goes, and how the trees
     * have grown differs a little from world to world. So near the ground a few squares of a frame may change by more
     * than that; a hole as large as a chunk is some twenty.
     */
    private static final double MOST_NEAR = 40;
    private static final int LEAVES = 8;
    private static final double MOST_FAR = 12;
    /** The most that all of the picture may change at once, on average. */
    private static final double MOST_AT_ONCE = 1;
    /** By what part of it the way someone aboard goes in one tick may differ from the tick before; and metres anyway. */
    private static final double UNEVEN = 0.12;
    private static final double UNEVEN_ANYWAY = 0.1;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = context.worldBuilder()
                .adjustSettings(creator -> {
                    creator.setSeed("worldengine");
                    creator.setWorldType(creator.getNormalPresetList().stream()
                            .filter(type -> type.preset() != null
                                    && type.preset().is(Identifier.fromNamespaceAndPath("worldengine", "universe")))
                            .findFirst().orElseThrow());
                })
                .create()) {
            server = singleplayer.getServer();
            command("gamerule send_command_feedback false");
            command("gamerule advance_time false");
            command("gamerule random_tick_speed 0");
            command("gamerule spawn_mobs false");
            // Walls of gold on a deck of wood on a single block: it would break in two where it lies.
            command("gamerule worldengine:ship_damage false");
            context.runOnClient(minecraft -> {
                minecraft.options.renderDistance().set(8);
                minecraft.options.cloudStatus().set(System.getenv("WORLDENGINE_CLOUDS") == null ? CloudStatus.OFF
                        : CloudStatus.FANCY);
                minecraft.options.bobView().set(false);
                minecraft.options.fovEffectScale().set(0.0);
                FarSettings.set(FarSettings.NORMAL);
            });
            command("gamemode spectator @a");
            command("tp @a 0 120 0");
            context.waitTicks(100);
            BlockPos pad = server.computeOnServer(s -> clearing(s.overworld()));
            WorldEngineMod.LOGGER.info("Ascent from {}", pad);
            // Tall grass would reach up to the ship, and join it to the ground.
            command("fill %d %d %d %d %d %d minecraft:air", pad.getX() - 7, pad.getY() + 1, pad.getZ() - 7,
                    pad.getX() + 7, pad.getY() + 6, pad.getZ() + 7);
            buildShip(pad.getX(), pad.getY() + 3, pad.getZ(), () -> {
                command("setblock %d %d %d worldengine:artificial_gravity", pad.getX() + 1, pad.getY() + 1, pad.getZ());
                command("setblock %d %d %d minecraft:redstone_block", pad.getX() + 2, pad.getY() + 1, pad.getZ());
            });
            suitUp();
            command("time set 4000");
            command("kill @e[type=!player]");
            context.runOnClient(minecraft -> {
                if (!minecraft.gui.hud.isHidden()) {
                    minecraft.gui.hud.toggle();
                }
            });
            // At the deck's edge, looking out over it to the horizon and down.
            put(new Vec3(0.5, 2, -4.7), "180 35");
            context.waitTicks(100);
            FarClientGameTest.settle(context, "ascent");
            thereAndBack();
            climb(pad);
        }
    }

    /** A place near the middle of the level where 13 by 13 columns are even, and neither wood nor water. */
    private static BlockPos clearing(ServerLevel level) {
        for (int reach = 0; reach <= 100; reach += 2) {
            for (int z = -reach; z <= reach; z += 2) {
                for (int x = -reach; x <= reach; x += Math.abs(z) == reach ? 2 : Math.max(2 * reach, 2)) {
                    if (even(level, x, z)) {
                        return new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z), z);
                    }
                }
            }
        }
        throw new AssertionError("no clearing");
    }

    private static boolean even(ServerLevel level, int middleX, int middleZ) {
        int lowest = Integer.MAX_VALUE;
        int highest = Integer.MIN_VALUE;
        for (int z = middleZ - 6; z <= middleZ + 6; z++) {
            for (int x = middleX - 6; x <= middleX + 6; x++) {
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                lowest = Math.min(lowest, y);
                highest = Math.max(highest, y);
                BlockState top = level.getBlockState(new BlockPos(x, y - 1, z));
                if (highest - lowest > 1 || top.is(BlockTags.LEAVES) || top.is(BlockTags.LOGS)
                        || !top.getFluidState().isEmpty()) {
                    return false;
                }
            }
        }
        return true;
    }

    /** The ship goes to orbit slowly, falls and comes back: whoever is aboard moves evenly all the way. */
    private void thereAndBack() {
        ShipMotion start = server.computeOnServer(s -> ship(s).motion());
        context.runOnClient(minecraft -> FarRenderer.paused = true);
        throwUp(start, LevelShape.SEA_LEVEL + ShipHost.ORBIT_FROM - 40, 60);
        List<Double> heights = new ArrayList<>();
        List<Boolean> orbits = new ArrayList<>();
        int back = 0; // ticks since it came back
        while (back < 20) {
            if (heights.size() > 1_500) {
                throw new AssertionError("it doesn't come back: " + heights.getLast() + " m up");
            }
            context.waitTick();
            heights.add(context.computeOnClient(AscentClientGameTest::height));
            orbits.add(server.computeOnServer(s -> ship(s).orbit() != null));
            back += orbits.contains(true) && !orbits.getLast() ? 1 : 0;
        }
        double most = 0;
        // It takes a few ticks to be thrown.
        for (int i = 12; i < heights.size(); i++) {
            double way = heights.get(i - 1) - heights.get(i - 2);
            double change = heights.get(i) - heights.get(i - 1) - way;
            double uneven = Math.max(Math.abs(change) - UNEVEN_ANYWAY, 0) / Math.max(Math.abs(way), 0.01);
            most = Math.max(most, uneven);
            if (orbits.get(i) != orbits.get(i - 1) || uneven > UNEVEN) {
                WorldEngineMod.LOGGER.info("There and back: tick {}, orbit {}, heights {}", i, orbits.get(i),
                        heights.subList(i - 4, Math.min(i + 6, heights.size())).stream()
                                .map(height -> String.format(Locale.ROOT, "%.2f", height)).toList());
            }
        }
        WorldEngineMod.LOGGER.info("There and back: {} ticks, up to {} m, a tick's way changes by at most {} of it",
                heights.size(), heights.stream().max(Double::compare).orElseThrow(), most);
        throwUp(start, start.y(), 0);
        context.waitTicks(40);
        context.runOnClient(minecraft -> FarRenderer.paused = false);
        if (most > UNEVEN) {
            throw new AssertionError("whoever is aboard is jolted by " + most + " of a tick's way");
        }
        FarClientGameTest.settle(context, "ascent-back");
    }

    private void throwUp(ShipMotion from, double y, double speed) {
        ShipMotion motion = new ShipMotion(from.x(), y, from.z(), from.qx(), from.qy(), from.qz(), from.qw(),
                0, speed, 0, 0, 0, 0);
        server.runOnServer(s -> ShipHost.of(s.overworld()).setMotion(id, motion));
    }

    /** The ship, once it is in orbit, goes straight up as fast as it may. */
    private void push(MinecraftServer server) {
        ShipRecord ship = ship(server);
        ShipMotion now = ship.inOrbit();
        if (now == null) {
            return;
        }
        Vec3 place = new Vec3(now.x(), now.y(), now.z());
        Vec3 up = place.normalize();
        Vec3 velocity = new Vec3(now.vx(), now.vy(), now.vz());
        double climbs = velocity.dot(up);
        double above = place.length() - Planets.HOME.radius();
        Vec3 pushed = velocity.add(up.scale((above < AIRLESS ? FASTEST : Math.min(climbs + FASTER, THROWN)) - climbs));
        ShipHost.of(server.overworld()).putInOrbit(id, ship.orbit().body(), new ShipMotion(now.x(), now.y(), now.z(),
                now.qx(), now.qy(), now.qz(), now.qw(), pushed.x, pushed.y, pushed.z, now.wx(), now.wy(), now.wz()));
    }

    /** How high the player's eyes are above the datum, in metres. */
    private static double height(Minecraft minecraft) {
        SpaceView view = SpaceView.at(minecraft.level, minecraft.player.getEyePosition(1), 1);
        int home = Planets.ALL.indexOf(Planets.HOME);
        return view.sights().get(home).eye().length() - Planets.HOME.radius();
    }

    private void climb(BlockPos pad) {
        String folder = System.getenv("WORLDENGINE_RECORDING");
        Recording recording = new Recording(context, Planets.HOME, pad.getY() - LevelShape.SEA_LEVEL,
                folder == null ? null : Path.of(folder));
        ShipMotion start = server.computeOnServer(s -> ship(s).motion());
        double y = start.y();
        recording.take(false);
        int[] most = new int[4];
        double last = recording.altitude();
        boolean orbit = false;
        for (int t = 0; last < TOP; t++) {
            if (t > 4_000) {
                throw new AssertionError("still only " + last + " m up");
            }
            double height = y - LevelShape.SEA_LEVEL;
            if (height < ShipHost.ORBIT_FROM - 5) {
                double speed = Math.min(20 * GROWTH * height, FASTEST);
                y += speed / 20;
                ShipMotion motion = new ShipMotion(start.x(), y, start.z(), start.qx(), start.qy(), start.qz(),
                        start.qw(), 0, speed, 0, 0, 0, 0);
                server.runOnServer(s -> ShipHost.of(s.overworld()).setMotion(id, motion));
            } else if (last < THROWN_AT && t % PUSH_TICKS == 0) {
                server.runOnServer(this::push);
            }
            recording.tick();
            double altitude = recording.altitude();
            if (altitude > last * (1 + 0.8 * GROWTH) || t < 20) {
                orbit = server.computeOnServer(s -> ship(s).orbit() != null);
                recording.take(orbit);
                last = altitude;
                int[] drawn = context.computeOnClient(minecraft -> FarRenderer.drawn());
                int[] counts = context.computeOnClient(minecraft -> FarTerrain.counts());
                most[0] = Math.max(most[0], drawn[1]);
                most[1] = Math.max(most[1], drawn[2]);
                most[2] = Math.max(most[2], counts[1]);
                most[3] = Math.max(most[3], counts[2]);
            }
        }
        recording.end();
        context.takeScreenshot("worldengine-ascent-top");
        if (!orbit) {
            throw new AssertionError("the ship isn't in orbit");
        }
        List<Recording.Pop> pops = recording.pops(false);
        List<Recording.Pop> details = recording.pops(true);
        WorldEngineMod.LOGGER.info("Ascent: {} frames, at most {} quads in {} draws, {} tiles missing and {} unmade",
                recording.frames.size(), most[0], most[1], most[2], most[3]);
        for (int size = 2; size <= 20; size += 2) {
            int least = size;
            WorldEngineMod.LOGGER.info("Ascent: {} squares pop by more than {} of 255, {} in detail",
                    pops.stream().filter(pop -> pop.size() > least).count(), size,
                    details.stream().filter(pop -> pop.size() > least).count());
        }
        details.stream().filter(pop -> pop.frame().altitude() >= CHUNKS_GONE).limit(20)
                .forEach(pop -> WorldEngineMod.LOGGER.info("Ascent: higher up, in detail, a pop of {}", pop));
        pops.stream().filter(pop -> pop.frame().altitude() >= CHUNKS_GONE).limit(20)
                .forEach(pop -> WorldEngineMod.LOGGER.info("Ascent: higher up, a pop of {}", pop));
        pops.stream().limit(40).forEach(pop -> WorldEngineMod.LOGGER.info("Ascent: a pop of {}", pop));
        List<Recording.Frame> jumps = recording.frames.stream()
                .sorted(Comparator.comparingDouble((Recording.Frame frame) -> -recording.jump(frame.number()))).toList();
        jumps.stream().limit(8).forEach(frame -> WorldEngineMod.LOGGER.info(
                "Ascent: all of the picture changes by {} of 255 in frame {} at {} m", recording.jump(frame.number()),
                frame.number(), frame.altitude()));
        if (recording.jump(jumps.getFirst().number()) > MOST_AT_ONCE && System.getenv("WORLDENGINE_CLOUDS") == null) {
            throw new AssertionError("all of the picture changes at once in frame " + jumps.getFirst().number());
        }
        // Clouds pass by faster than the ground beyond them, which the measure can't tell from a pop.
        if (System.getenv("WORLDENGINE_CLOUDS") == null) {
            pops.stream().filter(pop -> pop.frame().altitude() >= CHUNKS_GONE && pop.size() > MOST_FAR).findFirst()
                    .ifPresent(pop -> {
                        throw new AssertionError("something pops up: " + pop);
                    });
            pops.stream().filter(pop -> pop.frame().altitude() < CHUNKS_GONE && pop.size() > MOST_NEAR)
                    .collect(Collectors.groupingBy(Recording.Pop::frame)).values().stream()
                    .peek(all -> WorldEngineMod.LOGGER.info("Ascent: {} squares pop near the ground in frame {}",
                            all.size(), all.getFirst().frame().number()))
                    .filter(all -> all.size() > LEAVES).findFirst().ifPresent(all -> {
                        throw new AssertionError(all.size() + " squares pop up at once: " + all.getFirst());
                    });
        }
        if (most[0] > FarClientGameTest.MOST_QUADS || most[1] > FarClientGameTest.MOST_DRAWS) {
            throw new AssertionError(most[0] + " quads in " + most[1] + " draws");
        }
    }
}
