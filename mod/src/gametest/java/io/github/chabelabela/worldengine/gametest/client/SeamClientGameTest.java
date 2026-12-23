package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetLayout;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.RideShips;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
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
    /** What a player aboard has of the ship: where they are, where they look, and where the pig is. */
    private record View(Vec3 world, Vec3 place, Vec3 look, Vec3 pig) {
    }

    private int pig;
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
            command("tp @a %.1f %d %.1f 150 18", x + 2.5, over, z - 2.5);
            context.waitTicks(40);
            waitAboard();
            fly("deck", new Vec3(-45, 20, 0));
            land();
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
            if (now.world.distanceTo(last.world) > 1_000) {
                if (crossed >= 0) {
                    throw new AssertionError(when + ": over a seam again, from " + last.world + " to " + now.world);
                }
                crossed = t;
                context.takeScreenshot("worldengine-seam-" + name + "-2-just-over");
            } else if (now.world.distanceTo(last.world) > 30) {
                throw new AssertionError(when + ": moved from " + last.world + " to " + now.world);
            }
            near(now.place, before.place, 0.02, when + ": the player's place");
            near(now.look, before.look, 0.01, when + ": the player's look");
            near(now.pig, before.pig, 0.02, when + ": the pig's place");
            Vec3 there = serverPlace();
            near(there, before.place, 0.05, when + ": the player's place on the server");
            last = now;
            if (t == 8) {
                context.takeScreenshot("worldengine-seam-" + name + "-1-before");
            }
        }
        if (crossed < 0) {
            throw new AssertionError(name + ": it didn't cross: " + last.world);
        }
        int drawn = context.computeOnClient(minecraft -> minecraft.levelExtractor.countRenderedSections());
        if (drawn < 10) {
            throw new AssertionError(name + ": 20 ticks after the seam only " + drawn + " parts of the land are drawn");
        }
        context.takeScreenshot("worldengine-seam-" + name + "-3-beyond");
    }

    private View view(String when) {
        View view = context.computeOnClient(minecraft -> {
            LocalPlayer player = minecraft.player;
            Entity other = minecraft.level.getEntity(pig);
            if (Riding.ship(player) != id || other == null || Riding.ship(other) != id) {
                return null;
            }
            ShipFrame frame = frame(minecraft);
            Vec3 eye = player.getEyePosition();
            return new View(player.position(), frame.toShip(player.position()),
                    frame.toShip(eye.add(player.getLookAngle())).subtract(frame.toShip(eye)),
                    frame.toShip(other.position()));
        });
        if (view == null) {
            throw new AssertionError(when + ": the player or the pig isn't aboard: " + context.computeOnClient(
                    minecraft -> Riding.ship(minecraft.player) + ", " + minecraft.level.getEntity(pig)));
        }
        return view;
    }

    private ShipFrame frame(Minecraft minecraft) {
        return RideShips.get(minecraft.level, id).frame();
    }

    /** Holds the ship where it is, over the land, until it is thrown again. */
    private void land() {
        server.runOnServer(s -> {
            ShipMotion m = ship(s).motion();
            Vec3 at = ship(s).frame().toWorld(Vec3.ZERO);
            int top = s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, Mth.floor(at.x), Mth.floor(at.z));
            ShipHost.of(s.overworld()).setMotion(id, new ShipMotion(m.x(), Math.max(m.y(), top + 25), m.z(), 0, m.qy(),
                    0, m.qw(), 0, 12, 0, 0, 0, 0));
        });
    }

    private void sitDown() {
        server.runOnServer(s -> {
            ShipFrame frame = ship(s).frame();
            Entity player = player(s);
            Vec3 at = frame.toWorld(new Vec3(1.5, 2, 1.4));
            s.getCommands().performPrefixedCommand(s.createCommandSourceStack(), String.format(Locale.ROOT,
                    "tp %s %.3f %.3f %.3f", player.getScoreboardName(), at.x, at.y, at.z));
        });
        waitAboard();
        for (int t = 0; t < 4; t++) {
            context.runOnClient(minecraft -> {
                Vec3 target = frame(minecraft).toWorld(new Vec3(1.5, 2.4, 2.5));
                Vec3 way = target.subtract(minecraft.player.getEyePosition()).normalize();
                minecraft.player.setYRot((float) Math.toDegrees(Math.atan2(-way.x, way.z)));
                minecraft.player.setXRot((float) -Math.toDegrees(Math.asin(way.y)));
            });
            context.waitTick();
        }
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitFor(minecraft -> SeatEntity.of(minecraft.player) != null, TIMEOUT);
        context.waitTicks(3);
    }
}
