package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.client.ship.PilotSeat;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.ship.CircularOrbit;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import java.util.Comparator;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * What M5b adds, built and flown by hand: a plane that takes off from a runway on its wheels and wings, and a lander that
 * stands on its legs and flies with its gas jets, and in orbit with its engine for space.
 */
public class HangarClientGameTest extends AboardClientGameTest {
    /** The runway's top, its middle and its north end. */
    private int top;
    private int x;
    private int z;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            context.runOnClient(minecraft -> minecraft.options.renderDistance().set(8));
            layOut();
            lander();
            plane();
        }
    }

    private static void check(boolean right, String what) {
        if (!right) {
            throw new AssertionError(what);
        }
    }

    private void block(int dx, int dy, int dz, String block) {
        command("setblock %d %d %d %s", x + dx, top + dy, z + dz, block);
    }

    private void fill(int dx, int dy, int dz, int ex, int ey, int ez, String block) {
        command("fill %d %d %d %d %d %d %s", x + dx, top + dy, z + dz, x + ex, top + ey, z + ez, block);
    }

    /** A runway of stone, well over the land. */
    private void layOut() {
        command("gamerule log_admin_commands false");
        command("gamerule send_command_feedback false");
        command("weather clear");
        command("time set 4000");
        command("gamemode creative @a");
        context.waitTicks(20);
        BlockPos at = server.computeOnServer(s -> s.overworld().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,
                player(s).blockPosition()));
        x = at.getX();
        z = at.getZ();
        top = Math.max(at.getY(), LevelShape.SEA_LEVEL) + 30;
        command("tp @a %d %d %d 180 0", x + 6, top + 4, z + 12);
        context.waitTicks(40);
        fill(-7, -1, -100, 7, -1, 14, "minecraft:stone");
        for (int d = -96; d < 0; d += 8) {
            fill(0, -1, d, 0, -1, d + 3, "minecraft:white_concrete");
        }
    }

    /** Makes a ship of what hangs together with the core at (dx, dy, dz) of the runway, and sits down in its seat. */
    private void fly(int dx, int dy, int dz, Vec3 seat) {
        command("worldengine ship assemble %d %d %d", x + dx, top + dy, z + dz);
        id = server.computeOnServer(s -> ShipHost.of(s.overworld()).ships().all().stream()
                .max(Comparator.comparingInt(ShipRecord::id)).orElseThrow().id());
        context.waitFor(minecraft -> ClientShips.drawnHash(id).isPresent(), TIMEOUT);
        server.runOnServer(s -> check(SeatEntity.sit((ServerPlayer) player(s), ship(s),
                ship(s).anchor().offset(BlockPos.containing(seat))), "sits down"));
        context.waitFor(minecraft -> SeatEntity.of(minecraft.player) != null, TIMEOUT);
        context.waitTicks(5);
    }

    private void outside(String name, double yaw, double pitch) {
        context.runOnClient(minecraft -> {
            minecraft.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            PilotSeat.turn(minecraft.player, yaw / 0.15, pitch / 0.15);
        });
        context.waitTicks(3);
        context.takeScreenshot(name);
        context.runOnClient(minecraft -> {
            PilotSeat.turn(minecraft.player, -yaw / 0.15, -pitch / 0.15);
            minecraft.options.setCameraType(CameraType.FIRST_PERSON);
        });
        context.waitTicks(2);
    }

    private Vec3 velocity() {
        return server.computeOnServer(s -> {
            ShipMotion m = ship(s).motion();
            return new Vec3(m.vx(), m.vy(), m.vz());
        });
    }

    /** For a tick, pulls the nose up or pushes it down towards {@code wanted} degrees above the horizon. */
    private void pitch(double wanted) {
        double now = server.computeOnServer(s -> Math.toDegrees(Math.asin(ship(s).frame().axis(Direction.NORTH).y)));
        boolean pull = now < wanted - 1;
        boolean push = now > wanted + 1;
        letGo();
        if (pull) {
            context.getInput().holdKey(options -> options.keyDown);
        } else if (push) {
            context.getInput().holdKey(options -> options.keyUp);
        }
        context.waitTick();
    }

    private void letGo() {
        context.getInput().releaseKey(options -> options.keyDown);
        context.getInput().releaseKey(options -> options.keyUp);
    }

    private double height() {
        return server.computeOnServer(s -> ship(s).frame().toWorld(Vec3.ZERO).y) - top;
    }

    /** A small lander: two engines under tanks, a cabin, legs all round and gas jets on its corners. */
    private void lander() {
        fill(-1, 2, -1, 1, 2, 1, "worldengine:airframe");
        block(0, 1, 0, "worldengine:thruster[facing=down]");
        block(0, 1, 1, "worldengine:vacuum_engine[facing=down]");
        block(0, 2, 0, "worldengine:ship_core");
        for (int side = -1; side <= 1; side += 2) {
            fill(side, 3, -1, side, 3, 1, "worldengine:fuel_tank");
            fill(side, 4, -1, side, 4, 1, "worldengine:oxidizer_tank");
            block(2 * side, 4, 0, "worldengine:gas_jets[facing=" + (side < 0 ? "west" : "east") + "]");
            block(0, 4, 2 * side, "worldengine:gas_jets[facing=" + (side < 0 ? "north" : "south") + "]");
            for (int dz = -1; dz <= 1; dz += 2) {
                block(2 * side, 2, dz, "worldengine:landing_leg[facing=" + (side < 0 ? "west" : "east") + "]");
            }
        }
        fill(0, 3, -1, 0, 4, 1, "worldengine:airframe");
        fill(-1, 5, -1, 1, 5, 1, "worldengine:airframe_slab");
        block(0, 5, 0, "worldengine:control_seat[facing=north]");
        block(0, 5, 1, "worldengine:airframe_stairs[facing=south]");
        // What stands about: a wheel, a wing and the rest as blocks.
        block(4, 0, 3, "worldengine:landing_wheel[axis=x]");
        block(5, 0, 3, "worldengine:landing_wheel[axis=z]");
        block(4, 1, 3, "worldengine:airframe");
        block(5, 1, 3, "worldengine:endless_tank");
        block(6, 0, 3, "worldengine:vacuum_engine[facing=west]");
        block(6, 1, 3, "worldengine:wing[axis=y]");
        command("tp @a %.1f %.1f %.1f 40 22", x + 6.5, top + 6.5, z - 8.0);
        context.waitTicks(20);
        context.takeScreenshot("worldengine-hangar-1-blocks");

        fly(0, 2, 0, new Vec3(0, 3, 0));
        press(InputConstants.KEY_G);
        context.waitTicks(12);
        outside("worldengine-hangar-2-legs-on-their-way", 40, 15);
        context.waitTicks(60);
        double stands = height();
        double foot = 2 - 2 + ShipParts.Leg.reach() - ShipParts.HINGE_UP;
        check(Math.abs(stands - foot) < 0.4, "it stands on its legs: " + stands + ", " + foot);
        check(server.computeOnServer(s -> ship(s).parts().legs().stream().allMatch(ShipParts.Leg::out)), "legs out");
        outside("worldengine-hangar-3-on-its-legs", 40, 12);
        context.takeScreenshot("worldengine-hangar-4-panel");

        // Up on its engines, and along on its jets.
        context.getInput().holdKeyFor(options -> options.keyJump, 14);
        context.waitTicks(20);
        outside("worldengine-hangar-5-lift-off", 40, 12);
        check(height() > stands + 2, "it lifts off: " + height());
        press(InputConstants.KEY_X);
        server.runOnServer(s -> {
            ShipMotion c = CircularOrbit.of(ShipHost.of(s.overworld()), ship(s), 0, 3_000);
            check(ShipHost.of(s.overworld()).putInOrbit(id, 0, c), "in orbit");
        });
        context.waitTicks(40);
        double before = propellant();
        context.getInput().holdKey(InputConstants.KEY_UP);
        context.waitTicks(20);
        outside("worldengine-hangar-6-jets", 40, 12);
        context.getInput().releaseKey(InputConstants.KEY_UP);
        double jets = before - propellant();
        check(jets > 10 && jets < 200, "the jets run: " + jets + " kg");
        context.getInput().holdKeyFor(options -> options.keyJump, 14);
        context.waitTicks(5);
        outside("worldengine-hangar-7-in-space", 40, 12);
        press(InputConstants.KEY_X);
        double left = propellant();
        double full = 6 * (ShipParts.FUEL + ShipParts.OXIDIZER);
        check(left > 0 && left < 0.99 * full, "propellant is burnt: " + left + " of " + full);
        context.runOnClient(minecraft -> minecraft.options.setCameraType(CameraType.FIRST_PERSON));
        command("worldengine ship remove %d", id);
        context.waitTicks(5);
        command("tp @a %d %d %d 180 0", x + 6, top + 4, z + 12);
        context.waitTicks(40);
        fill(4, 0, 3, 6, 1, 3, "minecraft:air");
    }

    /** What is left to burn, in kg. */
    private double propellant() {
        return server.computeOnServer(s -> ship(s).propellant().usable());
    }

    private void press(int key) {
        context.getInput().pressKey(key);
        context.waitTick();
    }

    /**
     * A plane, its nose to the north, on three wheels at the south end of the runway. The engine at its tail is heavy and
     * the tanks ahead of its wings make up for that: its mass has to be a little ahead of its wings and its main wheels.
     */
    private void plane() {
        int wing = 9;
        fill(-1, 1, 0, 1, 1, 9, "worldengine:airframe");
        fill(0, 2, 0, 0, 2, 9, "worldengine:airframe");
        block(0, 1, -1, "worldengine:airframe_slab[type=top]");
        block(0, 2, 0, "worldengine:airframe_stairs[facing=south]");
        block(0, 1, 3, "worldengine:ship_core");
        block(0, 2, 2, "worldengine:control_seat[facing=north]");
        block(-1, 1, 3, "worldengine:fuel_tank");
        block(1, 1, 3, "worldengine:fuel_tank");
        fill(-1, 1, 1, -1, 1, 2, "worldengine:oxidizer_tank");
        fill(1, 1, 1, 1, 1, 2, "worldengine:oxidizer_tank");
        for (int side = -1; side <= 1; side += 2) {
            fill(2 * side, 1, 4, wing * side, 1, 6, "worldengine:wing[axis=y]");
            block(side, 0, 6, "worldengine:landing_wheel[axis=z]");
            fill(side, 2, 9, 3 * side, 2, 9, "worldengine:rudder[axis=y]");
        }
        block(0, 0, 0, "worldengine:landing_wheel[axis=z]");
        block(0, 1, 10, "worldengine:thruster[facing=south]");
        fill(0, 3, 8, 0, 4, 8, "worldengine:wing[axis=x]");
        fill(0, 3, 9, 0, 4, 9, "worldengine:rudder[axis=x]");
        command("tp @a %.1f %.1f %.1f -35 22", x - 6.0, top + 5.0, z - 5.0);
        context.waitTicks(20);
        context.takeScreenshot("worldengine-hangar-8-plane");

        fly(0, 1, 3, new Vec3(0, 1, -1));
        int wings = server.computeOnServer(s -> ship(s).parts().wings());
        check(wings == 50, "all its wings came along, and no others: " + wings);
        context.waitTicks(20);
        server.runOnServer(s -> WorldEngineMod.LOGGER.info("The plane weighs {}", ship(s).mass()));
        double parked = height();
        context.takeScreenshot("worldengine-hangar-9-runway");
        double north = server.computeOnServer(s -> ship(s).motion().z());
        context.getInput().holdKeyFor(options -> options.keyJump, 12);
        for (int t = 0; velocity().length() < 55; t++) {
            check(t < 100, "it gets fast: " + velocity());
            context.waitTick();
        }
        check(Math.abs(server.computeOnServer(s -> ship(s).motion().x()) - x - 0.5) < 2, "straight ahead");
        for (int t = 0; height() < parked + 3; t++) {
            check(t < 80, "it takes off: " + height() + " m, " + velocity());
            pitch(10);
        }
        double ran = north - server.computeOnServer(s -> ship(s).motion().z());
        letGo();
        outside("worldengine-hangar-10-take-off", 25, 15);
        context.getInput().holdKeyFor(options -> options.keySprint, 7); // less will do now
        for (int t = 0; t < 60; t++) {
            pitch(8);
        }
        letGo();
        outside("worldengine-hangar-11-flying", 25, 15);
        context.takeScreenshot("worldengine-hangar-12-cockpit");
        check(height() > parked + 20, "it climbs: " + height());
        Vec3 up = server.computeOnServer(s -> ship(s).frame().axis(Direction.UP));
        check(up.y > 0.95, "it flies level: " + up);
        WorldEngineMod.LOGGER.info("The plane took off after {} m, and flies {} m/s",
                ran, velocity().length());
    }
}
