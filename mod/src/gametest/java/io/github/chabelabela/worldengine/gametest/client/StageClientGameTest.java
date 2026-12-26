package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.fly.ShipFlight;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.RideShips;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * A rocket of three stages, as its crew sees it come apart (M5c): the pilot drops the first on the way up, and sees it
 * fall behind while one of them is in orbit already and the other is not; in orbit the second is dropped with someone on
 * it, who sees the rocket from there.
 */
public class StageClientGameTest extends AboardClientGameTest {
    /** Where the seam between the first two stages is, in the ship, and that between the others. */
    private static final Vec3 LOWER = new Vec3(0.5, -6, 0.5);
    private static final Vec3 UPPER = new Vec3(0.5, -2, 0.5);

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            context.runOnClient(minecraft -> minecraft.options.renderDistance().set(8));
            build();
            sit();
            context.takeScreenshot("worldengine-stage-1-pad");
            launch();
            dropOnTheWayUp();
            dropInOrbit();
        }
    }

    private static void check(boolean right, String what) {
        if (!right) {
            throw new AssertionError(what);
        }
    }

    /** Three wide and three stages high, on four engines, then one, then one for space; standing on them. */
    private void build() {
        command("gamerule log_admin_commands false");
        command("gamerule send_command_feedback false");
        command("weather clear");
        command("time set 4000");
        command("gamemode creative @a");
        context.waitTicks(20);
        BlockPos core = server.computeOnServer(s -> s.overworld().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,
                player(s).blockPosition()).above(14));
        fill(core, -12, "minecraft:stone", 5);
        for (int[] tanks : new int[][] {{-10, -8}, {-5, -4}, {-1, -1}}) {
            for (int y = tanks[0]; y <= tanks[1]; y++) {
                fill(core, y, "worldengine:fuel_tank", 1);
                for (int[] at : new int[][] {{0, 0}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}}) {
                    set(core, at[0], y, at[1], "worldengine:oxidizer_tank");
                }
            }
        }
        for (int y : new int[] {-11, -6, -2, 0}) {
            fill(core, y, "worldengine:airframe", 1);
        }
        for (int[] at : new int[][] {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}, {0, 0}}) {
            set(core, at[0], -11, at[1], "worldengine:thruster[facing=down]");
        }
        fill(core, -7, "worldengine:decoupler[facing=up]", 1);
        fill(core, -3, "worldengine:decoupler[facing=up]", 1);
        set(core, 0, -6, 0, "worldengine:thruster[facing=down]");
        set(core, 0, -2, 0, "worldengine:vacuum_engine[facing=down]");
        set(core, 0, 0, 0, "worldengine:ship_core");
        set(core, 1, 0, 0, "worldengine:reaction_wheel");
        set(core, -1, 0, 0, "worldengine:reaction_wheel");
        set(core, 0, 1, 0, "worldengine:control_seat[facing=north]");
        command("tp @a %.1f %d %.1f 90 40", core.getX() + 1.5, core.getY() + 1, core.getZ() + 0.5);
        context.waitTicks(10);
        command("worldengine ship assemble %d %d %d", core.getX(), core.getY(), core.getZ());
        id = newest();
        context.waitFor(minecraft -> ClientShips.drawnHash(id).isPresent(), TIMEOUT);
        waitAboard();
    }

    private void fill(BlockPos core, int y, String block, int wide) {
        command("fill %d %d %d %d %d %d %s", core.getX() - wide, core.getY() + y, core.getZ() - wide,
                core.getX() + wide, core.getY() + y, core.getZ() + wide, block);
    }

    private void set(BlockPos core, int x, int y, int z, String block) {
        command("setblock %d %d %d %s", core.getX() + x, core.getY() + y, core.getZ() + z, block);
    }

    /** The id of the ship that came last. */
    private int newest() {
        return server.computeOnServer(s -> ships(s).stream().max(Comparator.comparingInt(ShipRecord::id)).orElseThrow()
                .id());
    }

    private static List<ShipRecord> ships(MinecraftServer s) {
        return List.copyOf(ShipHost.of(s.overworld()).ships().all());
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

    private void camera(CameraType type) {
        context.runOnClient(minecraft -> minecraft.options.setCameraType(type));
        context.waitTicks(2);
    }

    private void launch() {
        camera(CameraType.THIRD_PERSON_BACK);
        double high = server.computeOnServer(s -> ship(s).motion().y());
        context.getInput().holdKeyFor(InputConstants.KEY_SPACE, 45);
        context.waitTicks(20);
        context.takeScreenshot("worldengine-stage-2-launch");
        double higher = server.computeOnServer(s -> ship(s).motion().y());
        check(higher > high + 5, "it lifts off: from " + high + " to " + higher);
        check(server.computeOnServer(s -> ship(s).parts().lit().size()) == 5, "on the lowest engines");
    }

    /** Where the {@code seam} of ship {@code other} is seen from the player's eyes, as a place in their ship. */
    private Vec3 seen(int other, Vec3 seam, float partialTick) {
        return context.computeOnClient(minecraft -> ClientShips.seenIn(other, seam, id, eye(minecraft), partialTick));
    }

    /** What the server and the client know of the player's ship and {@code other}, to say why one isn't seen. */
    private String known(int other) {
        return "the client has " + context.computeOnClient(minecraft -> Arrays.toString(ClientShips.ids())
                + " and is at " + eye(minecraft)) + "; the server has " + server.computeOnServer(s -> ships(s).stream()
                        .map(ship -> ship.id() + " of " + ship.blockCount() + " blocks at " + ship.motion() + ", "
                                + ship.inOrbit()).toList()) + "; wanted " + other + " from " + id;
    }

    private static Vec3 eye(Minecraft minecraft) {
        return minecraft.player.getEyePosition();
    }

    /** The first stage goes at 1,330 m, so that the two then get into orbit one after the other. */
    private void dropOnTheWayUp() {
        server.runOnServer(s -> {
            ShipMotion m = ship(s).motion();
            ShipHost.of(s.overworld()).setMotion(id, new ShipMotion(m.x(), LevelShape.SEA_LEVEL + 1_330, m.z(), 0, 0,
                    0, 1, 20, 60, 5, 0, 0, 0));
        });
        context.waitTicks(10);
        double thrust = server.computeOnServer(s -> (double) ship(s).throttle());
        check(thrust > 0.9, "at full throttle: " + thrust);
        Vec3 pilot = place("before");
        context.takeScreenshot("worldengine-stage-3-before");
        int before = newest();
        context.getInput().pressKey(InputConstants.KEY_V);
        for (int t = 0; newest() == before || seen(newest(), LOWER, 1) == null; t++) {
            check(t < 10, "the stage is a ship of its own");
            near(place("still whole"), pilot, 0.001, "the pilot's place");
            context.waitTick();
        }
        int stage = newest();
        List<Vec3> way = new ArrayList<>();
        int both = 0;
        boolean[] orbit = new boolean[2];
        for (int t = 0; t < 130; t++) {
            Vec3 now = seen(stage, LOWER, 1);
            check(now != null, "the stage is in sight, tick " + t + ": " + known(stage));
            way.add(now);
            near(place("tick " + t), pilot, 0.001, "the pilot's place, tick " + t);
            if (t == 45) {
                context.getInput().pressKey(InputConstants.KEY_X);
            }
            if (t < 6 || t == 45 || t == 80 || t == 129) {
                context.takeScreenshot("worldengine-stage-4-drop-" + (t < 10 ? "00" : t < 100 ? "0" : "") + t);
            }
            if (both == 0 && context.computeOnClient(minecraft -> ClientShips.drawnHash(id).isPresent()
                    && ClientShips.drawnHash(stage).isPresent())) {
                both = t;
            }
            boolean[] is = server.computeOnServer(s -> new boolean[] {ship(s).orbit() != null,
                ShipHost.of(s.overworld()).ships().get(stage).orbit() != null});
            if (is[0] != orbit[0] || is[1] != orbit[1]) {
                WorldEngineMod.LOGGER.info("Stage: tick {}: the rocket is {}, the stage {}", t, is[0] ? "in orbit"
                        : "over the ground", is[1] ? "in orbit" : "over the ground");
                orbit = is;
            }
            context.waitTick();
        }
        check(orbit[0], "the rocket is in orbit");
        WorldEngineMod.LOGGER.info("Stage: both have meshes of their own after {} ticks; the gap is {} then {} then {}",
                both, way.get(0), way.get(20), way.get(129));
        check(both < 25, "both are drawn by themselves: " + both);
        near(way.get(0), LOWER, 0.3, "it is seen to go from where it was");
        // A picture takes the client some ticks, so from after the first of them to before the next; that is when both
        // get into orbit.
        smooth(way.subList(9, 45), 0.35);
        check(way.get(129).distanceTo(LOWER) > 20, "it is left behind: " + way.get(129));
        check(server.computeOnServer(s -> ship(s).parts().stages().left()) == 1, "one is left to drop");
        camera(CameraType.FIRST_PERSON);
    }

    /** From tick to tick, nothing jumps by more than {@code most} from where it was going. */
    private static void smooth(List<Vec3> way, double most) {
        double worst = 0;
        int when = 0;
        for (int t = 2; t < way.size(); t++) {
            double off = way.get(t).subtract(way.get(t - 1).scale(2)).add(way.get(t - 2)).length();
            if (off > worst) {
                worst = off;
                when = t;
            }
        }
        WorldEngineMod.LOGGER.info("Stage: it jumps by {} m at most, in tick {}", worst, when);
        check(worst < most, "it jumps by " + worst + " m in tick " + when + ": " + way.subList(Math.max(0, when - 4),
                Math.min(way.size(), when + 4)));
    }

    /** Someone holds on to the second stage while it is dropped. */
    private void dropInOrbit() {
        server.runOnServer(s -> {
            double r = Planets.HOME.radius() + 4_000;
            ShipHost.of(s.overworld()).putInOrbit(id, 0, new ShipMotion(-r * 0.6, 0, r * 0.8, 0.1, 0.2, 0, Math.sqrt(0.95),
                    Math.sqrt(1.0683e9 / r) * 0.8, 0, Math.sqrt(1.0683e9 / r) * 0.6, 0.01, 0.02, 0));
        });
        context.waitTicks(20);
        put(new Vec3(3.4, -5.5, 0.5), "115 -25"); // beside it, without touching it
        context.waitFor(minecraft -> minecraft.player.position().x > 1_000_000, TIMEOUT);
        context.waitTicks(10);
        context.takeScreenshot("worldengine-stage-5-beside");
        int whole = id;
        Vec3 before = floating();
        server.runOnServer(s -> ShipFlight.fire(s.overworld(), ship(s), ship(s).parts().stages().next()));
        List<Vec3> way = new ArrayList<>();
        for (int t = 0; newest() == id || !inPlotOf(newest()); t++) {
            check(t < 8, "whoever is beside the stage goes with it: " + known(newest()));
            context.waitTick();
        }
        id = newest();
        for (int t = 0; t < 80; t++) {
            near(floating(), before, 0.05, "the player's place, tick " + t);
            near(serverPlace(), before, 0.05, "and on the server, tick " + t);
            way.add(seen(whole, UPPER, 1));
            check(way.getLast() != null, "the rocket is in sight, tick " + t + ": " + known(whole));
            if (t < 4 || t == 60 || t == 79) {
                context.takeScreenshot("worldengine-stage-6-orbit-0" + (t < 10 ? "0" : "") + t);
            }
            context.waitTick();
        }
        WorldEngineMod.LOGGER.info("Stage: in orbit the gap is {} then {} then {}", way.get(0), way.get(20),
                way.getLast());
        near(way.getFirst(), UPPER, 0.25, "it is seen to go from where it was");
        smooth(way.subList(7, 60), 0.05);
        // As it really is, but for the ticks in between.
        Vec3 real = server.computeOnServer(s -> inSpace(ship(s)).toShip(inSpace(ShipHost.of(s.overworld()).ships()
                .get(whole)).toWorld(UPPER)));
        near(seen(whole, UPPER, 1), real, 0.3, "the rocket is seen where it is");
        // Once more from the other side.
        int stage = id;
        id = whole;
        put(new Vec3(0.5, 1.2, 2.8), "180 60");
        context.waitFor(minecraft -> inPlotOf(minecraft, whole), TIMEOUT);
        context.waitTicks(15);
        context.takeScreenshot("worldengine-stage-7-from-the-rocket");
        check(seen(stage, UPPER, 1) != null, "the stage is in sight from the rocket");
        check(server.computeOnServer(s -> ShipHost.of(s.overworld()).failure() == null), "physics runs");
    }

    private boolean inPlotOf(int ship) {
        return context.computeOnClient(minecraft -> inPlotOf(minecraft, ship));
    }

    /** Whether the client has its player in the plot of ship {@code ship}. */
    private static boolean inPlotOf(Minecraft minecraft, int ship) {
        RideShip there = RideShips.get(minecraft.level, ship);
        return there != null && there.frame() != null && there.berthed()
                && there.box().inflate(20).contains(there.frame().toShip(minecraft.player.position()));
    }

    /** Where in the ship the player floats, whether or not they are aboard. */
    private Vec3 floating() {
        return context.computeOnClient(minecraft -> frame(minecraft).toShip(minecraft.player.position()));
    }

    /** What takes places in {@code ship}, in orbit, to space. */
    private static ShipFrame inSpace(ShipRecord ship) {
        ShipMotion m = ship.inOrbit();
        Vec3 corner = new ShipFrame(m.x(), m.y(), m.z(), m.qx(), m.qy(), m.qz(), m.qw()).toWorld(new Vec3(
                -ship.mass().cx(), -ship.mass().cy(), -ship.mass().cz()));
        return new ShipFrame(corner.x, corner.y, corner.z, m.qx(), m.qy(), m.qz(), m.qw());
    }
}
