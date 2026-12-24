package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * What the client tests of ships in the water share: a pool above the home planet, 33 blocks wide and 12 deep, whose
 * surface is in the blocks of height {@link #y}.
 */
abstract class AfloatClientGameTest extends AboardClientGameTest {
    static final int HALF = 16;
    static final int DEEP = 12;
    int x;
    int y;
    int z;

    static void check(boolean right, String what) {
        if (!right) {
            throw new AssertionError(what);
        }
    }

    void fillPool() {
        command("gamerule log_admin_commands false");
        command("gamerule send_command_feedback false");
        command("weather clear");
        command("time set 4000");
        command("gamemode spectator @a");
        context.waitTicks(20);
        BlockPos at = server.computeOnServer(s -> s.overworld().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,
                player(s).blockPosition()).above(DEEP + 12));
        x = at.getX();
        y = at.getY();
        z = at.getZ();
        command("tp @a %d %d %d", x, y + 5, z);
        server.waitFor(s -> s.overworld().isLoaded(at.offset(-HALF - 8, 0, -HALF - 8))
                && s.overworld().isLoaded(at.offset(HALF + 8, 0, HALF + 8))
                && s.overworld().isLoaded(at.offset(-HALF - 8, 0, HALF + 8))
                && s.overworld().isLoaded(at.offset(HALF + 8, 0, -HALF - 8)), TIMEOUT);
        fill(-HALF - 1, -DEEP, -HALF - 1, HALF + 1, 0, HALF + 1, "minecraft:sandstone");
        fill(-HALF, 1 - DEEP, -HALF, HALF, 0, HALF, "minecraft:water");
    }

    void fill(int x0, int y0, int z0, int x1, int y1, int z1, String what) {
        command("fill %d %d %d %d %d %d %s", x + x0, y + y0, z + z0, x + x1, y + y1, z + z1, what);
    }

    void assemble(int dx, int dy, int dz) {
        command("worldengine ship assemble %d %d %d", x + dx, y + dy, z + dz);
        id = server.computeOnServer(s -> ShipHost.of(s.overworld()).ships().all().stream()
                .max(Comparator.comparingInt(ShipRecord::id)).orElseThrow().id());
        context.waitFor(minecraft -> ClientShips.drawnHash(id).isPresent(), TIMEOUT);
    }

    /** A picture from (dx, dy, dz) of the pool's middle. */
    void look(double dx, double dy, double dz, float yaw, float pitch, String name) {
        command("gamemode spectator @a");
        command("tp @a %.2f %.2f %.2f %.1f %.1f", x + 0.5 + dx, y + dy - 1.62, z + 0.5 + dz, yaw, pitch);
        context.waitTicks(15);
        context.takeScreenshot("worldengine-" + name);
    }

    /** Puts the player at a place in the ship. */
    void stand(double sx, double sy, double sz, float yaw, float pitch) {
        Vec3 at = server.computeOnServer(s -> ship(s).frame().toWorld(new Vec3(sx, sy, sz)));
        command("gamemode survival @a");
        command("tp @a %.3f %.3f %.3f %.1f %.1f", at.x, at.y, at.z, yaw, pitch);
        context.waitFor(minecraft -> Riding.ship(minecraft.player) == id, TIMEOUT);
        context.waitTicks(20);
    }
}
