package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.RideShips;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import io.github.chabelabela.worldengine.ship.ride.Weight;
import java.util.Comparator;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** What the client tests of a player aboard a ship share: a universe, a ship far from every planet, and who is on it. */
abstract class AboardClientGameTest implements FabricClientGameTest {
    static final int TIMEOUT = 400;
    /** Empty space: no planet, and no gravity for ships. */
    static final int X = 70_000;
    static final int Y = 150;
    static final int Z = 0;

    /** What a player aboard has of the ship: where they are, where they look, and where the pig is. */
    record View(Vec3 world, Vec3 place, Vec3 look, Vec3 pig) {
    }

    ClientGameTestContext context;
    TestServerContext server;
    int id;
    /** The entity id of a pig aboard. */
    int pig;

    /** A new universe to play in. */
    TestSingleplayerContext universe() {
        return context.worldBuilder()
                .adjustSettings(creator -> creator.setWorldType(creator.getNormalPresetList().stream()
                        .filter(type -> type.preset() != null
                                && type.preset().is(Identifier.fromNamespaceAndPath("worldengine", "universe")))
                        .findFirst().orElseThrow()))
                .create();
    }

    /**
     * An 11x11 deck with a wall along its east and west (x) edges, assembled. Its core hangs under the deck's middle,
     * so the ship turns evenly about the vertical; the deck's top is y = 2 in its frame, the core's.
     */
    void buildShip() {
        buildShip(X, Y, Z, () -> {
        });
    }

    /** As {@link #buildShip()}, its deck's middle at (x, y, z), with what {@code furnish} puts on it. */
    void buildShip(int x, int y, int z, Runnable furnish) {
        command("gamemode spectator @a");
        command("gamerule log_admin_commands false");
        command("weather clear");
        command("time set 6000");
        command("tp @a %d %d %d", x, y + 5, z);
        server.waitFor(s -> s.overworld().isLoaded(new BlockPos(x - 8, 0, z - 8))
                && s.overworld().isLoaded(new BlockPos(x + 8, 0, z + 8))
                && s.overworld().isLoaded(new BlockPos(x - 8, 0, z + 8))
                && s.overworld().isLoaded(new BlockPos(x + 8, 0, z - 8)), TIMEOUT);
        command("fill %d %d %d %d %d %d minecraft:oak_planks", x - 5, y - 1, z - 5, x + 5, y - 1, z + 5);
        command("fill %d %d %d %d %d %d minecraft:gold_block", x + 5, y, z - 5, x + 5, y + 2, z + 5);
        command("fill %d %d %d %d %d %d minecraft:gold_block", x - 5, y, z - 5, x - 5, y + 2, z + 5);
        command("setblock %d %d %d worldengine:ship_core", x, y - 2, z);
        furnish.run();
        // The player stands on it as it stops being blocks and becomes a ship.
        command("effect give @a minecraft:resistance infinite 4 true");
        command("gamemode survival @a");
        command("tp @a %.1f %d %.1f", x + 0.5, y, z + 0.5);
        context.waitFor(minecraft -> minecraft.player.onGround(), TIMEOUT);
        command("worldengine ship assemble %d %d %d", x, y - 2, z);
        id = server.computeOnServer(s -> ShipHost.of(s.overworld()).ships().all().stream()
                .max(Comparator.comparingInt(ShipRecord::id)).orElseThrow().id());
        context.waitFor(minecraft -> ClientShips.drawnHash(id).isPresent(), TIMEOUT);
        waitAboard();
        near(place("once assembled"), new Vec3(0.5, 2, 0.5), 0.01, "the player still stands there");
    }

    /** What it takes to live where there is no air, and so to stand still there: whoever chokes flinches. */
    void suitUp() {
        command("item replace entity @a armor.head with worldengine:space_helmet");
        command("item replace entity @a armor.chest with worldengine:space_suit");
        command("item replace entity @a armor.legs with worldengine:space_trousers");
        command("item replace entity @a armor.feet with worldengine:space_boots");
    }

    /**
     * A five-wide rocket with ballast, a thruster under each corner, on a pad near where the player is, who stands on it
     * when it becomes a ship. Its control seat faces north and is at (0, 3, 0) of the ship. Returns where its core was.
     */
    BlockPos rocket() {
        command("gamerule log_admin_commands false");
        command("weather clear");
        command("time set 4000");
        command("gamerule send_command_feedback false");
        command("gamemode creative @a");
        context.waitTicks(20);
        BlockPos core = server.computeOnServer(s -> {
            BlockPos at = player(s).blockPosition();
            return s.overworld().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, at).above(6);
        });
        int x = core.getX();
        int y = core.getY();
        int z = core.getZ();
        command("fill %d %d %d %d %d %d minecraft:stone", x - 7, y - 1, z - 7, x + 7, y - 1, z + 7);
        command("setblock %d %d %d worldengine:ship_core", x, y, z);
        for (int[] at : new int[][] {{-2, -2}, {2, -2}, {-2, 2}, {2, 2}}) {
            command("setblock %d %d %d worldengine:thruster[facing=down]", x + at[0], y, z + at[1]);
        }
        command("fill %d %d %d %d %d %d worldengine:reaction_wheel", x - 1, y, z, x - 1, y, z);
        command("fill %d %d %d %d %d %d worldengine:reaction_wheel", x + 1, y, z, x + 1, y, z);
        command("fill %d %d %d %d %d %d minecraft:gold_block", x - 1, y + 1, z, x + 1, y + 1, z);
        command("setblock %d %d %d worldengine:endless_tank", x, y + 1, z + 1);
        command("fill %d %d %d %d %d %d minecraft:white_concrete replace air", x - 2, y + 1, z - 2, x + 2, y + 1,
                z + 2);
        command("fill %d %d %d %d %d %d minecraft:white_concrete", x - 2, y + 2, z - 2, x + 2, y + 2, z + 2);
        command("fill %d %d %d %d %d %d minecraft:orange_concrete", x - 2, y + 3, z + 2, x + 2, y + 5, z + 2);
        command("fill %d %d %d %d %d %d minecraft:glass", x - 2, y + 3, z - 2, x + 2, y + 3, z - 2);
        command("setblock %d %d %d worldengine:control_seat[facing=north]", x, y + 3, z);
        command("tp @a %.1f %d %.1f 90 40", x + 1.5, y + 3, z + 0.5);
        context.waitTicks(10);
        command("worldengine ship assemble %d %d %d", x, y, z);
        id = server.computeOnServer(s -> ShipHost.of(s.overworld()).ships().all().stream()
                .max(Comparator.comparingInt(ShipRecord::id)).orElseThrow().id());
        context.waitFor(minecraft -> ClientShips.drawnHash(id).isPresent(), TIMEOUT);
        waitAboard();
        return core;
    }

    void command(String format, Object... args) {
        server.runCommand(String.format(Locale.ROOT, format, args));
    }

    /** Teleports the player onto the deck, (x, y, z) from its middle, and waits until they are aboard. */
    void board(double x, double y, double z) {
        put(new Vec3(0.5 + x, y + 2, 0.5 + z), "-90 10");
        waitAboard();
        context.waitTicks(10);
    }

    /** Teleports the player to {@code place} of the ship, wherever that is in this very tick, to {@code look} there. */
    void put(Vec3 place, String look) {
        server.runOnServer(s -> {
            Vec3 at = ship(s).frame().toWorld(place);
            s.getCommands().performPrefixedCommand(s.createCommandSourceStack(), String.format(Locale.ROOT,
                    "tp %s %.3f %.3f %.3f %s", player(s).getScoreboardName(), at.x, at.y, at.z, look));
        });
    }

    /** Waits until the player stands on the ship, or floats in it if it falls. */
    void waitAboard() {
        context.waitFor(minecraft -> minecraft.player != null && Riding.ship(minecraft.player) == id
                && (minecraft.player.onGround() || Weight.floats(minecraft.player)), TIMEOUT);
        server.waitFor(s -> Riding.ship(player(s)) == id, TIMEOUT);
    }

    /** Gives the ship this velocity (m/s), this spin about the vertical (degrees a second) and this roll (degrees). */
    void motion(double roll, double vx, double vy, double vz, double spin) {
        server.runOnServer(s -> {
            ShipMotion m = ship(s).motion();
            double half = Math.toRadians(roll) / 2;
            ShipHost.of(s.overworld()).setMotion(id, new ShipMotion(m.x(), m.y(), m.z(), Math.sin(half), 0, 0,
                    Math.cos(half), vx, vy, vz, 0, Math.toRadians(spin), 0));
        });
    }

    ShipRecord ship(MinecraftServer s) {
        return ShipHost.of(s.overworld()).ships().get(id);
    }

    static Entity player(MinecraftServer s) {
        return s.getPlayerList().getPlayers().getFirst();
    }

    /** Where the client has its player in the ship; fails if they aren't aboard. */
    Vec3 place(String when) {
        Vec3 place = context.computeOnClient(minecraft -> {
            RideShip ship = ShipRides.shipOf(minecraft.player);
            return ship == null ? null : ship.frame().toShip(minecraft.player.position());
        });
        if (place == null) {
            throw new AssertionError(when + ": the player isn't aboard");
        }
        return place;
    }

    Vec3 serverPlace() {
        return server.computeOnServer(s -> ship(s).frame().toShip(player(s).position()));
    }

    /** What the client has now; fails if its player or the pig isn't aboard. */
    View view(String when) {
        View view = context.computeOnClient(minecraft -> {
            LocalPlayer player = minecraft.player;
            Entity other = minecraft.level.getEntity(pig);
            if (Riding.ship(player) != id || other == null || Riding.ship(other) != id) {
                return null;
            }
            ShipFrame frame = frame(minecraft);
            Vec3 eye = player.getEyePosition();
            return new View(player.position(), frame.toShip(player.position()),
                    frame.toShip(eye.add(player.getLookAngle())).subtract(frame.toShip(eye)),
                    frame.toShip(other.position()));
        });
        if (view == null) {
            throw new AssertionError(when + ": the player or the pig isn't aboard: " + context.computeOnClient(
                    minecraft -> Riding.ship(minecraft.player) + ", " + minecraft.level.getEntity(pig)));
        }
        return view;
    }

    ShipFrame frame(Minecraft minecraft) {
        return RideShips.get(minecraft.level, id).frame();
    }

    /** The player sits down in the seat one block east of the deck's middle and two south, as they would by hand. */
    void sitDown() {
        put(new Vec3(1.5, 2, 1.4), "0 0");
        waitAboard();
        for (int t = 0; t < 4; t++) {
            context.runOnClient(minecraft -> {
                Vec3 target = frame(minecraft).toWorld(new Vec3(1.5, 2.4, 2.5));
                Vec3 way = target.subtract(minecraft.player.getEyePosition()).normalize();
                minecraft.player.setYRot((float) Math.toDegrees(Math.atan2(-way.x, way.z)));
                minecraft.player.setXRot((float) -Math.toDegrees(Math.asin(way.y)));
            });
            context.waitTick();
        }
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitFor(minecraft -> SeatEntity.of(minecraft.player) != null, TIMEOUT);
        context.waitTicks(3);
    }

    static void near(Vec3 is, Vec3 wanted, double tolerance, String what) {
        if (is.distanceTo(wanted) > tolerance) {
            throw new AssertionError(what + ": " + is + ", wanted " + wanted);
        }
    }
}
