package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import java.util.Comparator;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** What the client tests of a player aboard a ship share: a universe, a ship far from every planet, and who is on it. */
abstract class AboardClientGameTest implements FabricClientGameTest {
    static final int TIMEOUT = 400;
    /** Empty space: no planet, and no gravity for ships. */
    static final int X = 70_000;
    static final int Y = 150;
    static final int Z = 0;

    ClientGameTestContext context;
    TestServerContext server;
    int id;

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

    void command(String format, Object... args) {
        server.runCommand(String.format(Locale.ROOT, format, args));
    }

    /** Teleports the player onto the deck, (x, y, z) from its middle, and waits until they are aboard. */
    void board(double x, double y, double z) {
        Vec3 at = server.computeOnServer(s -> ship(s).frame().toWorld(new Vec3(0.5 + x, y + 2, 0.5 + z)));
        command("tp @a %.3f %.3f %.3f -90 10", at.x, at.y, at.z);
        waitAboard();
        context.waitTicks(10);
    }

    void waitAboard() {
        context.waitFor(minecraft -> minecraft.player != null && Riding.ship(minecraft.player) == id
                && minecraft.player.onGround(), TIMEOUT);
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

    static void near(Vec3 is, Vec3 wanted, double tolerance, String what) {
        if (is.distanceTo(wanted) > tolerance) {
            throw new AssertionError(what + ": " + is + ", wanted " + wanted);
        }
    }
}
