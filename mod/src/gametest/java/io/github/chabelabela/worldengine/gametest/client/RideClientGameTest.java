package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import java.util.Arrays;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * A player aboard a ship in a real client (M2d). The ship flies far from every planet, where nothing pulls it down
 * (the player and the pig aboard still fall, as ever): the player stands, walks, jumps, sneaks at the edge, runs into
 * a wall and is carried at 100 m/s, on a level deck and on a tilted one, then falls off, and at last leaves the game
 * aboard and comes back.
 */
public class RideClientGameTest extends AboardClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        TestWorldSave save;
        Vec3 left;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            buildShip();
            board(-1, 0.2, 0);
            standsStill();
            walksAndIsStopped();
            jumps();
            sneaksAtTheEdge();
            isCarriedFast();
            standsOnATiltedDeck();
            fallsOff();
            arrivesFromFarAway();
            motion(0, 2, 0, 0, 0);
            context.waitTicks(20);
            left = place("before leaving the game");
            save = singleplayer.getWorldSave();
        }
        try (TestSingleplayerContext reopened = save.open()) {
            server = reopened.getServer();
            waitAboard();
            context.waitTicks(40);
            near(place("after coming back"), left, 0.01, "the player is back where they left the game");
            context.takeScreenshot("worldengine-ride-6-back");
        }
    }

    /** The player keeps their place in the ship for {@code ticks} ticks, on both sides, standing on it. */
    private void stays(int ticks, double tolerance, String when) {
        Vec3 before = place(when);
        double[] shown = shown(1);
        for (int t = 0; t < ticks; t++) {
            context.waitTick();
            // What is drawn as this tick begins is what was as the last one ended.
            double[] first = shown(0);
            for (int i = 0; i < first.length; i++) {
                if (Math.abs(first[i] - shown[i]) > 0.01) {
                    throw new AssertionError(when + ": the view jumps after " + t + " ticks, from "
                            + Arrays.toString(shown) + " to " + Arrays.toString(first));
                }
            }
            shown = shown(1);
            near(place(when), before, tolerance, when + ", after " + t + " ticks");
            if (!context.computeOnClient(minecraft -> minecraft.player.onGround())) {
                throw new AssertionError(when + ": not on the ground after " + t + " ticks");
            }
        }
        near(serverPlace(), before, tolerance + 1.0E-4, when + ", on the server");
    }

    /** The player's eyes, and their view's, head's and body's yaw, as drawn {@code partialTick} into a tick. */
    private double[] shown(float partialTick) {
        return context.computeOnClient(minecraft -> {
            LocalPlayer player = minecraft.player;
            Vec3 eyes = player.getEyePosition(partialTick);
            return new double[] {eyes.x, eyes.y, eyes.z, player.getViewYRot(partialTick),
                Mth.lerp(partialTick, player.yHeadRotO, player.yHeadRot),
                Mth.lerp(partialTick, player.yBodyRotO, player.yBodyRot)};
        });
    }

    private void standsStill() {
        stays(20, 1.0E-6, "a ship at rest");
        motion(0, 6, 1, -3, 40);
        context.waitTicks(5);
        Vec3 from = context.computeOnClient(minecraft -> minecraft.player.position());
        float yaw = context.computeOnClient(minecraft -> minecraft.player.getYRot());
        stays(60, 1.0E-6, "a ship that flies and turns");
        double went = context.computeOnClient(minecraft -> minecraft.player.position()).distanceTo(from);
        float turned = context.computeOnClient(minecraft -> minecraft.player.getYRot()) - yaw;
        if (went < 10 || turned > -80) {
            throw new AssertionError("the player should have travelled and turned with it: " + went + " blocks, "
                    + turned + " degrees");
        }
        context.takeScreenshot("worldengine-ride-1-turned");
    }

    /** Walks towards the wall, which stops them, while the ship goes on turning. */
    private void walksAndIsStopped() {
        Vec3 from = place("before walking");
        // The way to the wall is +x in the ship.
        context.runOnClient(minecraft -> {
            Vec3 east = ShipRides.shipOf(minecraft.player).frame().turnToWorld(new Vec3(1, 0, 0));
            minecraft.player.setYRot((float) Math.toDegrees(Math.atan2(-east.x, east.z)));
        });
        context.getInput().holdKey(options -> options.keyUp);
        context.waitTicks(8);
        Vec3 walked = place("walking").subtract(from);
        if (walked.x < 0.8 || Math.abs(walked.y) > 1.0E-6 || Math.abs(walked.z) > 0.2) {
            throw new AssertionError("the player should walk along the deck: " + walked);
        }
        context.waitTicks(40);
        context.getInput().releaseKey(options -> options.keyUp);
        context.waitTicks(10);
        Vec3 at = place("at the wall");
        // The wall's face is at x = 5, and the player is 0.6 wide.
        if (Math.abs(at.x - 4.7) > 1.0E-4 || Math.abs(at.y - 2) > 1.0E-6) {
            throw new AssertionError("the wall should stop the player: " + at);
        }
        near(serverPlace(), at, 1.0E-3, "at the wall, on the server");
        context.takeScreenshot("worldengine-ride-2-wall");
    }

    private void jumps() {
        Vec3 from = place("before jumping");
        context.getInput().holdKeyFor(options -> options.keyJump, 2);
        double highest = 0;
        for (int t = 0; t < 20; t++) {
            context.waitTick();
            highest = Math.max(highest, place("jumping").y);
        }
        if (Math.abs(highest - from.y - 1.25) > 0.02) {
            throw new AssertionError("a jump is 1.25 blocks high in the ship: " + (highest - from.y));
        }
        near(place("landed"), from, 0.01, "the player lands where they jumped");
    }

    private void sneaksAtTheEdge() {
        // The north edge is to the left of one who looks east, at the wall.
        context.getInput().holdKey(options -> options.keyShift);
        context.getInput().holdKey(options -> options.keyLeft);
        context.waitTicks(150);
        context.getInput().releaseKey(options -> options.keyLeft);
        context.waitTicks(5);
        Vec3 at = place("at the edge");
        context.getInput().releaseKey(options -> options.keyShift);
        // The deck's edge is at z = -5; half a player fits over it.
        if (Math.abs(at.y - 2) > 1.0E-6 || at.z > -5 || at.z < -5.3) {
            throw new AssertionError("sneaking should stop the player at the edge: " + at);
        }
        context.takeScreenshot("worldengine-ride-3-edge");
    }

    private void isCarriedFast() {
        board(0, -0.02, 0); // a little inside the deck, which must hold them nonetheless
        motion(0, 100, 0, 0, 0);
        context.waitTicks(5);
        stays(40, 1.0E-5, "a ship at 100 m/s");
        motion(0, 0, 0, 0, 0);
        context.waitTicks(10);
    }

    private void standsOnATiltedDeck() {
        motion(25, 1, 0, 0, 20);
        context.waitTicks(30);
        stays(40, 1.0E-5, "a tilted ship");
        context.takeScreenshot("worldengine-ride-4-tilted");
        motion(0, 1, 0, 0, 0);
        context.waitTicks(20);
        stays(10, 1.0E-5, "a level ship again");
    }

    /** Teleported aboard from where the ship isn't sent, the player is held until it is. */
    private void arrivesFromFarAway() {
        command("tp @a %d %d %d", X, Y + 20, Z + 2_000);
        context.waitFor(minecraft -> ClientShips.ids().length == 0, TIMEOUT);
        board(1, 0, -2);
    }

    /** Walks off the north edge of the moving ship, and falls beside it, with its speed. */
    private void fallsOff() {
        board(0, 0.2, -4);
        motion(0, 4, 0, 0, 0);
        context.waitTicks(20);
        context.runOnClient(minecraft -> minecraft.player.setYRot(180));
        context.getInput().holdKeyFor(options -> options.keyUp, 15);
        context.waitFor(minecraft -> Riding.ship(minecraft.player) == 0, 100);
        double speed = context.computeOnClient(minecraft -> minecraft.player.getDeltaMovement().x);
        if (speed < 0.12) {
            throw new AssertionError("the player should keep the ship's 0.2 blocks a tick: " + speed);
        }
        context.takeScreenshot("worldengine-ride-5-fallen");
        context.waitTicks(5);
        if (server.computeOnServer(s -> Riding.ship(player(s))) != 0) {
            throw new AssertionError("the server should know the player left");
        }
        Vec3 here = context.computeOnClient(minecraft -> minecraft.player.position());
        near(server.computeOnServer(s -> player(s).position()), here, 6, "on the server, where the client says");
    }
}
