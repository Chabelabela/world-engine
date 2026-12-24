package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.Shipyard;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.phys.Vec3;

/**
 * A ship climbs into orbit and comes back down with a player and a pig aboard: first the player stands on deck, then
 * they sit in the seat (M3b). To those aboard nothing may happen but that what is around them is another.
 */
public class OrbitClientGameTest extends AboardClientGameTest {
    /** Over the middle of a face of home. */
    private static final int OVER_X = Planets.HOME.layout().faceOriginX(PlanetFace.E1) + 6_000;
    private static final int OVER_Z = Planets.HOME.layout().faceOriginZ(PlanetFace.E1) + 5_000;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            command("gamerule send_command_feedback false");
            context.runOnClient(minecraft -> minecraft.options.renderDistance().set(8));
            buildShip(OVER_X, 260, OVER_Z, () -> {
                command("setblock %d %d %d worldengine:control_seat[facing=west]", OVER_X + 1, 260, OVER_Z + 2);
                command("setblock %d %d %d worldengine:artificial_gravity", OVER_X + 1, 258, OVER_Z);
                command("setblock %d %d %d minecraft:redstone_block", OVER_X + 2, 258, OVER_Z);
                pig = server.computeOnServer(s -> {
                    Pig animal = EntityTypes.PIG.create(s.overworld(), EntitySpawnReason.COMMAND);
                    animal.snapTo(OVER_X + 0.5, 260, OVER_Z - 3.5, 90, 0);
                    animal.removeFreeWill();
                    s.overworld().addFreshEntity(animal);
                    return animal.getId();
                });
            });
            command("tp @a %.1f %d %.1f 150 18", OVER_X + 2.5, 260, OVER_Z - 2.5);
            hold(400);
            waitAboard();
            context.waitTicks(20);
            up("deck");
            walk();
            down("deck");
            hold(400);
            context.waitTicks(40);
            sitDown();
            up("seat");
            down("seat");
            context.runOnClient(minecraft -> {
                if (SeatEntity.of(minecraft.player) == null || !Riding.of(minecraft.player).seated()) {
                    throw new AssertionError("the pilot isn't in their seat");
                }
            });
        }
    }

    /** Puts the ship upright {@code altitude} metres over the sea, rising a little so that it is a while in falling. */
    private void hold(double altitude) {
        server.runOnServer(s -> ShipHost.of(s.overworld()).setMotion(id, new ShipMotion(OVER_X,
                LevelShape.SEA_LEVEL + altitude, OVER_Z, 0, 0, 0, 1, 0, 14, 0, 0, 0, 0)));
    }

    /** Throws the ship up into orbit, tilted and turning, and looks at every tick of it. */
    private void up(String name) {
        double half = Math.toRadians(25) / 2;
        server.runOnServer(s -> ShipHost.of(s.overworld()).setMotion(id, new ShipMotion(OVER_X,
                LevelShape.SEA_LEVEL + 1_400, OVER_Z, Math.sin(half), 0, 0, Math.cos(half), 40, 90, 0, 0, 0.1, 0)));
        watch(name + "-1-up", true);
        context.waitFor(minecraft -> minecraft.level.hasChunkAt(minecraft.player.blockPosition()), TIMEOUT);
        if (!context.computeOnClient(minecraft -> ClientShips.drawnHash(id).isPresent())) {
            throw new AssertionError(name + ": the ship isn't drawn in orbit");
        }
    }

    /** Has the ship come down out of orbit, and looks at every tick of it. */
    private void down(String name) {
        server.runOnServer(s -> {
            ShipMotion m = ship(s).inOrbit();
            Vec3 out = new Vec3(m.x(), m.y(), m.z()).normalize();
            Vec3 at = out.scale(Planets.HOME.radius() + 1_290);
            Vec3 v = new Vec3(m.vx(), m.vy(), m.vz());
            v = v.subtract(out.scale(v.dot(out) + 80));
            ShipHost.of(s.overworld()).putInOrbit(id, 0, new ShipMotion(at.x, at.y, at.z, m.qx(), m.qy(), m.qz(),
                    m.qw(), v.x, v.y, v.z, 0, 0, 0));
        });
        watch(name + "-2-down", false);
    }

    private void watch(String name, boolean up) {
        context.waitTicks(4);
        View before = view(name);
        View last = before;
        int over = -1;
        for (int t = 0; t < 110 && (over < 0 || t < over + 20); t++) {
            context.waitTick();
            String when = name + ", tick " + t + (over < 0 ? "" : ", " + (t - over) + " after the switch");
            View now = view(when);
            if (now.world().distanceTo(last.world()) > 1_000) {
                if (over >= 0) {
                    throw new AssertionError(when + ": again, from " + last.world() + " to " + now.world());
                }
                over = t;
                context.takeScreenshot("worldengine-orbit-" + name + "-just-over");
            }
            near(now.place(), before.place(), 0.03, when + ": the player's place");
            near(now.look(), before.look(), 0.02, when + ": the player's look");
            near(now.pig(), before.pig(), 0.03, when + ": the pig's place");
            near(serverPlace(), now.place(), 0.05, when + ": the player's place on the server");
            last = now;
        }
        if (over < 0) {
            throw new AssertionError(name + ": it didn't switch: " + last.world());
        }
        boolean inPlot = Shipyard.plotAt(Mth.floor(last.world().x), Mth.floor(last.world().z)) >= 0;
        if (inPlot != up) {
            throw new AssertionError(name + ": the player is at " + last.world());
        }
        context.takeScreenshot("worldengine-orbit-" + name + "-later");
    }

    /** In orbit, with artificial gravity, a player walks about the deck as ever; away from the pig, or they would push each other. */
    private void walk() {
        Vec3 from = place("before a walk");
        context.getInput().holdKeyFor(options -> options.keyDown, 8);
        context.waitTicks(10);
        Vec3 to = place("after a walk");
        if (to.distanceTo(from) < 0.8 || Math.abs(to.y - from.y) > 0.01) {
            throw new AssertionError("walked in orbit from " + from + " to " + to);
        }
        near(serverPlace(), to, 0.01, "the server knows");
    }
}
