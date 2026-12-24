package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.RideShips;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** A player drives a boat and a submarine with the keyboard (M2f). */
public class SailClientGameTest extends AfloatClientGameTest {
    private static final String PLATING = "worldengine:hull_plating";
    private static final String AIR = "minecraft:air";

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            fillPool();
            aBoat();
            aSubmarine();
        }
    }

    private void sit(int sx, int sy, int sz) {
        command("gamemode survival @a");
        server.runOnServer(s -> check(SeatEntity.sit((ServerPlayer) player(s), ship(s),
                ship(s).anchor().offset(sx, sy, sz)), "sits down"));
        context.waitFor(minecraft -> SeatEntity.of(minecraft.player) != null
                && SeatEntity.of(minecraft.player).ship() != null, TIMEOUT);
        context.waitTicks(10);
    }

    private void outside(String name) {
        context.runOnClient(minecraft -> minecraft.options.setCameraType(CameraType.THIRD_PERSON_BACK));
        context.waitTicks(3);
        context.takeScreenshot(name);
        context.runOnClient(minecraft -> minecraft.options.setCameraType(CameraType.FIRST_PERSON));
        context.waitTicks(2);
    }

    /** 5 wide, 11 long and 4 high, and floats 2 deep. It looks north; its seat is at (0, 1, 1) of the ship. */
    private void aBoat() {
        int aft = 13;
        fill(-2, -2, aft - 11, 2, 1, aft - 1, PLATING);
        fill(-1, -1, aft - 10, 1, 1, aft - 2, AIR);
        fill(-2, -2, aft - 11, 2, -2, aft - 11, "worldengine:pump");
        fill(0, -1, aft - 6, 0, -1, aft - 6, "worldengine:control_seat[facing=north]");
        fill(-1, -2, aft, -1, -2, aft, "worldengine:propeller[facing=south]");
        fill(1, -2, aft, 1, -2, aft, "worldengine:propeller[facing=south]");
        fill(0, -2, aft, 0, -1, aft, PLATING);
        fill(0, -2, aft + 1, 0, -1, aft + 1, "worldengine:rudder[axis=x]");
        assemble(0, -2, aft - 6);
        context.waitTicks(60);
        look(4, -2.5, aft + 1.5, 130, 0, "sail-1-stern");
        sit(0, 1, 0);
        context.takeScreenshot("worldengine-sail-2-seat");
        double before = server.computeOnServer(s -> ship(s).motion().z());
        context.getInput().holdKeyFor(options -> options.keyJump, 24);
        context.getInput().holdKey(options -> options.keyLeft);
        context.waitTicks(20);
        outside("worldengine-sail-3-under-way");
        context.runOnClient(minecraft -> io.github.chabelabela.worldengine.client.ship.PilotSeat
                .turn(minecraft.player, 0, -200));
        outside("worldengine-sail-4-from-below");
        context.runOnClient(minecraft -> io.github.chabelabela.worldengine.client.ship.PilotSeat
                .turn(minecraft.player, 0, 200));
        context.getInput().releaseKey(options -> options.keyLeft);
        check(server.computeOnServer(s -> ship(s).throttle()) == 1, "full ahead");
        check(server.computeOnServer(s -> ship(s).motion().z()) < before - 4, "it goes north");
        double spin = server.computeOnServer(s -> ship(s).motion().wy());
        check(spin > 0.03, "and turns left: " + spin);
        context.getInput().pressKey(InputConstants.KEY_X);
        context.getInput().holdKeyFor(options -> options.keySprint, 5);
        context.waitTicks(3);
        float astern = server.computeOnServer(s -> ship(s).throttle());
        check(astern < -0.1, "astern: " + astern);
        context.takeScreenshot("worldengine-sail-5-astern");
        context.getInput().holdKeyFor(options -> options.keyShift, 3);
        context.waitFor(minecraft -> SeatEntity.of(minecraft.player) == null, TIMEOUT);
        command("gamemode spectator @a");
        command("worldengine ship remove %d", id);
        context.waitTicks(10);
    }

    /** 5x5x7, with a room of 3x3x5 that has tanks under its floor; it looks north. */
    private void aSubmarine() {
        fill(-2, -4, -3, 2, 0, 3, PLATING);
        fill(-1, -3, -2, 1, -1, 2, AIR);
        fill(-1, -3, -2, 1, -3, 2, "worldengine:ballast_tank");
        fill(-1, -4, 0, 1, -4, 0, "minecraft:iron_block");
        fill(0, -4, -1, 0, -4, 1, "minecraft:iron_block");
        fill(-1, -2, -3, 1, -1, -3, "minecraft:glass");
        fill(-1, -2, 2, 1, -2, 2, "worldengine:pump");
        fill(0, -2, 0, 0, -2, 0, "worldengine:control_seat[facing=north]");
        fill(0, -2, 4, 0, -2, 4, "worldengine:propeller[facing=south]");
        fill(-3, -2, 3, -3, -2, 3, "worldengine:rudder[axis=y]");
        fill(3, -2, 3, 3, -2, 3, "worldengine:rudder[axis=y]");
        assemble(0, -4, 0);
        context.waitTicks(100);
        look(6, 3, 6, 135, 35, "sail-6-submarine");
        sit(0, 2, 0);
        context.takeScreenshot("worldengine-sail-7-afloat");
        double floats = server.computeOnServer(s -> ship(s).motion().y());
        context.getInput().holdKey(InputConstants.KEY_N);
        server.waitFor(s -> ship(s).motion().y() < floats - 2, 2 * TIMEOUT);
        context.getInput().releaseKey(InputConstants.KEY_N);
        context.waitTicks(100);
        context.takeScreenshot("worldengine-sail-8-submerged");
        outside("worldengine-sail-9-submerged-outside");
        context.runOnClient(minecraft -> check(!minecraft.player.isUnderWater()
                && RideShips.get(minecraft.level, id).holds().isDry(), "the pilot is dry"));
        context.getInput().holdKeyFor(InputConstants.KEY_H, 40);
        double tanks = server.computeOnServer(s -> ship(s).ballast());
        check(tanks < 13_500, "the pumps empty the tanks: " + tanks);
    }
}
