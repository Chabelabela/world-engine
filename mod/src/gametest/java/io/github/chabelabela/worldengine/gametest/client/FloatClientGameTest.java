package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.nativebridge.ShipHolds;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.ride.HoldWater;
import io.github.chabelabela.worldengine.ship.ride.RideShips;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import java.util.Comparator;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;

/**
 * A player in ships in the water (M2f): an open boat, dry and then with a hole in it, and a submarine under water. In a
 * pool above the home planet, 33 blocks wide and 12 deep, whose surface is in the blocks of height {@link #y}.
 */
public class FloatClientGameTest extends AboardClientGameTest {
    private static final int HALF = 16;
    private static final int DEEP = 12;
    private int x;
    private int y;
    private int z;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            fillPool();
            aBoatIsDryInside();
            aHoleLetsTheSeaIn();
            aSubmarineIsDryUnderWater();
        }
    }

    private static void check(boolean right, String what) {
        if (!right) {
            throw new AssertionError(what);
        }
    }

    private void fillPool() {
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

    private void fill(int x0, int y0, int z0, int x1, int y1, int z1, String what) {
        command("fill %d %d %d %d %d %d %s", x + x0, y + y0, z + z0, x + x1, y + y1, z + z1, what);
    }

    private void assemble(int dx, int dy, int dz) {
        command("worldengine ship assemble %d %d %d", x + dx, y + dy, z + dz);
        id = server.computeOnServer(s -> ShipHost.of(s.overworld()).ships().all().stream()
                .max(Comparator.comparingInt(ShipRecord::id)).orElseThrow().id());
        context.waitFor(minecraft -> ClientShips.drawnHash(id).isPresent(), TIMEOUT);
    }

    /** A picture from (dx, dy, dz) of the pool's middle. */
    private void look(double dx, double dy, double dz, float yaw, float pitch, String name) {
        command("gamemode spectator @a");
        command("tp @a %.2f %.2f %.2f %.1f %.1f", x + 0.5 + dx, y + dy - 1.62, z + 0.5 + dz, yaw, pitch);
        context.waitTicks(15);
        context.takeScreenshot("worldengine-float-" + name);
    }

    /** Puts the player at a place in the ship. */
    private void stand(double sx, double sy, double sz, float yaw, float pitch) {
        Vec3 at = server.computeOnServer(s -> ship(s).frame().toWorld(new Vec3(sx, sy, sz)));
        command("gamemode survival @a");
        command("tp @a %.3f %.3f %.3f %.1f %.1f", at.x, at.y, at.z, yaw, pitch);
        context.waitFor(minecraft -> Riding.ship(minecraft.player) == id, TIMEOUT);
        context.waitTicks(20);
    }

    private ShipHolds holds() {
        return context.computeOnClient(minecraft -> RideShips.get(minecraft.level, id).holds());
    }

    private FogType fluidInCamera() {
        return context.computeOnClient(minecraft -> minecraft.gameRenderer.mainCamera().getFluidInCamera());
    }

    private void aBoatIsDryInside() {
        // 5 wide, 9 long and 4 high, with a bulkhead: its floor will be 0.7 below the surface's blocks.
        fill(-2, -1, -4, 2, 2, 4, "minecraft:oak_planks");
        fill(-1, 0, -3, 1, 2, 3, "minecraft:air");
        fill(-1, 0, 0, 1, 0, 0, "minecraft:spruce_planks");
        fill(0, -1, 0, 0, -1, 0, "worldengine:ship_core");
        assemble(0, -1, 0);
        context.waitFor(minecraft -> RideShips.get(minecraft.level, id).holds().size() > 0, TIMEOUT);
        context.waitTicks(200);
        check(holds().isDry(), "the boat is dry: " + holds());
        look(7, 6, 7, 135, 35, "1-boat");
        look(0, 7, 5, 180, 60, "2-into-the-boat");
        stand(0.5, 1, 3.5, 180, 20);
        context.runOnClient(minecraft -> check(!minecraft.player.isInWater() && minecraft.player.onGround()
                && HoldWater.inHold(minecraft.player), "the player stands in a dry boat"));
        context.takeScreenshot("worldengine-float-3-in-the-boat");
    }

    private void aHoleLetsTheSeaIn() {
        server.runOnServer(s -> s.overworld().setBlock(ship(s).anchor().offset(2, 1, 2),
                Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
        context.waitFor(minecraft -> !RideShips.get(minecraft.level, id).holds().isDry(), TIMEOUT);
        context.waitTicks(30);
        context.takeScreenshot("worldengine-float-4-water-comes-in");
        context.waitTicks(400);
        look(5, 5, 5, 135, 40, "5-swamped");
        double deep = server.computeOnServer(s -> ship(s).afloat().aboard());
        // The bulkhead keeps the other half dry.
        check(deep > 7 && deep < 11, "half the boat is swamped: " + deep);
        stand(0.5, 1.5, 3.5, 180, 10);
        context.runOnClient(minecraft -> check(minecraft.player.isInWater(), "the player is in the water aboard"));
        check(server.computeOnServer(s -> player(s).isInWater()), "on the server, too");
        context.takeScreenshot("worldengine-float-6-in-the-swamped-boat");
        look(5, -2, 5, 135, -25, "7-from-below");
        command("worldengine ship remove %d", id);
        context.waitTicks(20);
    }

    private void aSubmarineIsDryUnderWater() {
        // Of stone, so that it stays on the ground.
        fill(-3, 1 - DEEP, -5, 3, 5 - DEEP, 5, "minecraft:stone_bricks");
        fill(-2, 2 - DEEP, -4, 2, 4 - DEEP, 4, "minecraft:air");
        fill(-1, 3 - DEEP, -5, 1, 4 - DEEP, -5, "minecraft:glass");
        fill(3, 3 - DEEP, -2, 3, 3 - DEEP, 2, "minecraft:glass");
        fill(0, 5 - DEEP, -2, 0, 5 - DEEP, -2, "minecraft:glass");
        fill(-3, 4 - DEEP, 0, -3, 4 - DEEP, 0, "minecraft:sea_lantern");
        fill(4, 1 - DEEP, -12, 6, 3 - DEEP, -9, "minecraft:mossy_cobblestone");
        assemble(0, 1 - DEEP, 0);
        context.waitFor(minecraft -> RideShips.get(minecraft.level, id).holds().size() > 0, TIMEOUT);
        stand(0.5, 1, 3.5, 180, 0);
        check(holds().isDry(), "the submarine is dry: " + holds());
        check(fluidInCamera() == FogType.NONE, "the camera is dry: " + fluidInCamera());
        context.runOnClient(minecraft -> check(!minecraft.player.isInWater() && !minecraft.player.isUnderWater(),
                "the player is dry"));
        context.takeScreenshot("worldengine-float-8-in-the-submarine");
        stand(0.5, 1, -2.5, 180, 0);
        context.takeScreenshot("worldengine-float-9-window");
        context.runOnClient(minecraft -> minecraft.player.setXRot(-80));
        context.waitTicks(3);
        context.takeScreenshot("worldengine-float-10-up");
        look(8, -5, -9, 40, 25, "11-from-the-sea");
        check(fluidInCamera() == FogType.WATER, "outside, the camera is in the sea: " + fluidInCamera());
    }
}
