package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.client.ship.PilotSeat;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.RideShips;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import java.util.Comparator;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * A player builds a rocket on the home planet, sits down in it, and flies it with the keyboard and mouse (M2e). The seat
 * faces north and is at (0, 3, 0) of the ship; the rocket's core is at (0, 0, 0).
 */
public class FlightClientGameTest extends AboardClientGameTest {
    private BlockPos core;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            buildRocket();
            sitsDown();
            takesOff();
            looksAround();
            leans();
            cutsAndGetsUp();
        }
    }

    private static void check(boolean right, String what) {
        if (!right) {
            throw new AssertionError(what);
        }
    }

    /** A five-wide rocket with ballast, a thruster under each corner. */
    private void buildRocket() {
        command("gamerule log_admin_commands false");
        command("weather clear");
        command("time set 4000");
        command("gamerule send_command_feedback false");
        command("gamemode creative @a");
        context.waitTicks(20);
        core = server.computeOnServer(s -> {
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
        context.waitTicks(20);
        command("tp @a %.1f %d %.1f", x + 7.5, y, z - 5.5);
        context.runOnClient(minecraft -> {
            minecraft.player.setYRot(53);
            minecraft.player.setXRot(-8);
        });
        context.waitTicks(20);
        context.takeScreenshot("worldengine-flight-1-pad");
        board(1, 1, 0);
    }

    private SeatEntity seat(Minecraft minecraft) {
        return SeatEntity.of(minecraft.player);
    }

    private void sitsDown() {
        // A look at the seat, and a click.
        for (int t = 0; t < 5; t++) {
            context.runOnClient(minecraft -> {
                Vec3 target = RideShips.get(minecraft.level, id).frame().toWorld(new Vec3(0.5, 3.4, 0.5));
                Vec3 way = target.subtract(minecraft.player.getEyePosition()).normalize();
                minecraft.player.setYRot((float) Math.toDegrees(Math.atan2(-way.x, way.z)));
                minecraft.player.setXRot((float) -Math.toDegrees(Math.asin(way.y)));
            });
            context.waitTick();
        }
        context.takeScreenshot("worldengine-flight-2-seat");
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitFor(minecraft -> seat(minecraft) != null, TIMEOUT);
        context.waitTicks(5);
        context.runOnClient(minecraft -> {
            check(Riding.of(minecraft.player).seated(), "sits in the ship");
            near(RideShips.get(minecraft.level, id).frame().toShip(minecraft.player.position()),
                    new Vec3(0.5, 2.9, 0.5), 1.0E-3, "on the cushion");
            near(new Vec3(minecraft.gameRenderer.mainCamera().forwardVector()), new Vec3(0, 0, -1), 0.01,
                    "looks ahead: north");
        });
        context.takeScreenshot("worldengine-flight-3-sitting");
    }

    private void takesOff() {
        double before = server.computeOnServer(s -> ship(s).motion().y());
        context.getInput().holdKeyFor(options -> options.keyJump, 24);
        context.waitTicks(5);
        check(server.computeOnServer(s -> ship(s).throttle()) == 1, "the throttle is open");
        outside("worldengine-flight-4-lift-off");
        context.waitTicks(30);
        double after = server.computeOnServer(s -> ship(s).motion().y());
        check(after > before + 5, "it takes off: from " + before + " to " + after);
        context.takeScreenshot("worldengine-flight-5-climbing");
        command("time set 14500");
        context.waitTicks(30);
        outside("worldengine-flight-6-dusk");
        command("time set 4000");
    }

    private void outside(String name) {
        context.runOnClient(minecraft -> minecraft.options.setCameraType(CameraType.THIRD_PERSON_BACK));
        context.waitTicks(5);
        context.takeScreenshot(name);
        context.runOnClient(minecraft -> minecraft.options.setCameraType(CameraType.FIRST_PERSON));
        context.waitTicks(2);
    }

    /** The mouse turns the pilot's head in the ship: as it would, as a test's window isn't one a mouse can be in. */
    private void looksAround() {
        context.runOnClient(minecraft -> check(PilotSeat.turn(minecraft.player, 300, 100), "turns their head"));
        context.waitTicks(3);
        Vec3 there = context.computeOnClient(minecraft -> new Vec3(minecraft.gameRenderer.mainCamera()
                .forwardVector()));
        check(there.x > 0.2 && there.y < -0.05, "looks right and down: " + there);
        context.runOnClient(minecraft -> PilotSeat.turn(minecraft.player, -300, -100));
        context.waitTicks(3);
    }

    private void leans() {
        context.getInput().holdKey(options -> options.keyUp);
        context.waitTicks(10);
        context.getInput().holdKey(InputConstants.KEY_C);
        context.waitTicks(6);
        // What the pilot sees turns with the ship, exactly.
        for (int i = 0; i < 5; i++) {
            context.runOnClient(minecraft -> {
                ShipFrame frame = RideShips.get(minecraft.level, id).frame();
                var camera = minecraft.gameRenderer.mainCamera();
                near(new Vec3(camera.forwardVector()), frame.turnToWorld(new Vec3(0, 0, -1)), 0.12, "ahead");
                near(new Vec3(camera.upVector()), frame.turnToWorld(new Vec3(0, 1, 0)), 0.12, "up");
                near(minecraft.player.getLookAngle(), frame.turnToWorld(new Vec3(0, 0, -1)), 1.0E-3,
                        "the player's look");
            });
            context.waitTick();
        }
        context.takeScreenshot("worldengine-flight-7-leaning");
        context.getInput().releaseKey(InputConstants.KEY_C);
        context.getInput().releaseKey(options -> options.keyUp);
        context.waitTicks(30);
        ShipMotion motion = server.computeOnServer(s -> ship(s).motion());
        double spin = new Vector3f((float) motion.wx(), (float) motion.wy(), (float) motion.wz()).length();
        check(spin < 0.02, "assist stops it: " + spin);
        outside("worldengine-flight-8-tilted");
        // From above, with its trail and the ground.
        context.runOnClient(minecraft -> PilotSeat.turn(minecraft.player, 0, 55 / 0.15));
        outside("worldengine-flight-9-trail");
        context.runOnClient(minecraft -> PilotSeat.turn(minecraft.player, 0, -55 / 0.15));
        // On its side, the camera is still where it should be.
        near(context.computeOnClient(minecraft -> RideShips.get(minecraft.level, id).frame()
                .toShip(minecraft.player.position())), new Vec3(0.5, 2.9, 0.5), 1.0E-3, "still in the seat");
    }

    private void cutsAndGetsUp() {
        context.getInput().pressKey(InputConstants.KEY_X);
        context.getInput().pressKey(InputConstants.KEY_R);
        context.waitTicks(5);
        check(server.computeOnServer(s -> ship(s).throttle()) == 0, "the throttle is cut");
        check(!server.computeOnServer(s -> ship(s).assist()), "assist is off");
        // Upright again, as a pilot would before they get up.
        server.runOnServer(s -> {
            ShipMotion m = ship(s).motion();
            ShipHost.of(s.overworld()).setMotion(id, new ShipMotion(m.x(), m.y(), m.z(), 0, 0, 0, 1, 3, 8, 0, 0, 0,
                    0));
        });
        context.waitTicks(3);
        context.getInput().holdKeyFor(options -> options.keyShift, 3);
        context.waitFor(minecraft -> seat(minecraft) == null, TIMEOUT);
        waitAboard();
        Vec3 place = place("after getting up");
        near(place, new Vec3(1.5, 3, 0.5), 0.05, "beside the seat");
        near(serverPlace(), place, 0.1, "there on the server too");
        check(server.computeOnServer(s -> s.overworld().getEntitiesOfClass(SeatEntity.class, ship(s).worldBox())
                .isEmpty()), "nobody's seat is gone");
        context.takeScreenshot("worldengine-flight-10-up");
    }
}
