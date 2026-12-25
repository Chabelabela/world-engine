package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetLayout;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * A ship flies over a seam of the home planet that turns it by three quarters, and back, with a player and a pig aboard:
 * first the player stands on deck, then they sit in the seat (M2e). To those aboard nothing may happen but that the
 * land around them is another.
 */
public class SeamClientGameTest extends AboardClientGameTest {
    private int over;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            command("gamerule send_command_feedback false");
            context.runOnClient(minecraft -> minecraft.options.renderDistance().set(8));
            PlanetLayout home = Planets.HOME.layout();
            int x = home.faceOriginX(PlanetFace.NORTH) + 12;
            int z = home.faceOriginZ(PlanetFace.NORTH) + 500;
            buildShip(x, over(x, z), z, () -> {
                command("setblock %d %d %d worldengine:control_seat[facing=west]", x + 1, over, z + 2);
                pig = server.computeOnServer(s -> {
                    Pig animal = EntityTypes.PIG.create(s.overworld(), EntitySpawnReason.COMMAND);
                    animal.snapTo(x + 0.5, over, z - 3.5, 90, 0);
                    animal.removeFreeWill();
                    s.overworld().addFreshEntity(animal);
                    return animal.getId();
                });
            });
            command("time set 18000"); // day, over there
            land(5); // it was built in mid-air, and has been falling since
            put(new Vec3(2.5, 2, -2.5), "150 18");
            context.waitTicks(40); // the land beyond the seam comes in the meantime
            waitAboard();
            fly("deck", new Vec3(-45, 20, 0));
            land(25);
            sitDown();
            // Back: it came in over E0's north edge, going south.
            fly("seat", new Vec3(0, 24, -60));
            context.runOnClient(minecraft -> {
                if (SeatEntity.of(minecraft.player) == null || !Riding.of(minecraft.player).seated()) {
                    throw new AssertionError("the pilot isn't in their seat");
                }
            });
        }
    }

    /** A height well over the land at (x, z). */
    private int over(int x, int z) {
        command("gamemode spectator @a");
        command("tp @a %d %d %d", x, 200, z);
        server.waitFor(s -> s.overworld().isLoaded(new BlockPos(x, 0, z)), TIMEOUT);
        over = server.computeOnServer(s -> {
            int top = 63;
            for (int dx = -16; dx <= 16; dx += 4) {
                for (int dz = -16; dz <= 16; dz += 4) {
                    top = Math.max(top, s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, x + dx, z + dz));
                }
            }
            return top;
        }) + 22;
        return over;
    }

    /** Throws the ship over the seam, and looks at every tick of the flight. It may have been afloat: not from there. */
    private void fly(String name, Vec3 velocity) {
        server.runOnServer(s -> {
            ShipMotion m = ship(s).motion();
            double y = Math.max(m.y() + 1, LevelShape.SEA_LEVEL + 8);
            ShipHost.of(s.overworld()).setMotion(id, new ShipMotion(m.x(), y, m.z(), m.qx(), m.qy(), m.qz(),
                    m.qw(), velocity.x, velocity.y, velocity.z, 0, 0.15, 0));
        });
        context.waitTicks(6);
        View before = view(name);
        View last = before;
        int crossed = -1;
        for (int t = 0; t < 110 && (crossed < 0 || t < crossed + 20); t++) {
            context.waitTick();
            View now = view(name + " tick " + t);
            String when = name + ", tick " + t + (crossed < 0 ? "" : ", " + (t - crossed) + " after the seam");
            if (now.world().distanceTo(last.world()) > 1_000) {
                if (crossed >= 0) {
                    throw new AssertionError(when + ": over a seam again, from " + last.world() + " to " + now.world());
                }
                crossed = t;
                context.takeScreenshot("worldengine-seam-" + name + "-2-just-over");
            } else if (now.world().distanceTo(last.world()) > 30) {
                throw new AssertionError(when + ": moved from " + last.world() + " to " + now.world());
            }
            near(now.place(), before.place(), 0.02, when + ": the player's place");
            // The ship leans a little in the wind, and who stands on it looks as high as before.
            near(now.look(), last.look(), 0.01, when + ": the player's look");
            near(now.look(), before.look(), 0.08, when + ": the player's look since the start");
            near(now.pig(), before.pig(), 0.02, when + ": the pig's place");
            Vec3 there = serverPlace();
            near(there, before.place(), 0.05, when + ": the player's place on the server");
            last = now;
            if (t == 8) {
                context.takeScreenshot("worldengine-seam-" + name + "-1-before");
            }
        }
        if (crossed < 0) {
            throw new AssertionError(name + ": it didn't cross: " + last.world());
        }
        int drawn = context.computeOnClient(minecraft -> minecraft.levelExtractor.countRenderedSections());
        if (drawn < 10) {
            throw new AssertionError(name + ": 20 ticks after the seam only " + drawn + " parts of the land are drawn");
        }
        context.takeScreenshot("worldengine-seam-" + name + "-3-beyond");
    }

    /** Throws the ship up a little from {@code height} over the land: from further up, less of that is in view. */
    private void land(int height) {
        server.runOnServer(s -> {
            ShipMotion m = ship(s).motion();
            Vec3 at = ship(s).frame().toWorld(Vec3.ZERO);
            int top = s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, Mth.floor(at.x), Mth.floor(at.z));
            ShipHost.of(s.overworld()).setMotion(id, new ShipMotion(m.x(), top + height, m.z(), 0, m.qy(),
                    0, m.qw(), 0, 12, 0, 0, 0, 0));
        });
    }
}
