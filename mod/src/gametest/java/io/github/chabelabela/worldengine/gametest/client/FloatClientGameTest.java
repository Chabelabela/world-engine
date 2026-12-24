package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.nativebridge.ShipHolds;
import io.github.chabelabela.worldengine.ship.ride.HoldWater;
import io.github.chabelabela.worldengine.ship.ride.RideShips;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.FogType;

/** A player in ships in the water (M2f): an open boat, dry and then with a hole in it, and a submarine under water. */
public class FloatClientGameTest extends AfloatClientGameTest {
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
        look(7, 6, 7, 135, 35, "float-1-boat");
        look(0, 7, 5, 180, 60, "float-2-into-the-boat");
        // The eyes 3 cm above the sea outside: none of it is seen in here.
        look(0, 8 / 9.0 + 0.03, 3, 180, 25, "float-2b-eyes-at-the-surface");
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
        look(5, 5, 5, 135, 40, "float-5-swamped");
        double deep = server.computeOnServer(s -> ship(s).afloat().aboard());
        // The bulkhead keeps the other half dry.
        check(deep > 7 && deep < 11, "half the boat is swamped: " + deep);
        stand(0.5, 1.5, 3.5, 180, 10);
        context.runOnClient(minecraft -> check(minecraft.player.isInWater(), "the player is in the water aboard"));
        check(server.computeOnServer(s -> player(s).isInWater()), "on the server, too");
        context.takeScreenshot("worldengine-float-6-in-the-swamped-boat");
        look(5, -2, 5, 135, -25, "float-7-from-below");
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
        look(8, -5, -9, 40, 25, "float-11-from-the-sea");
        check(fluidInCamera() == FogType.WATER, "outside, the camera is in the sea: " + fluidInCamera());
    }
}
