package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.air.SpaceSuit;
import io.github.chabelabela.worldengine.client.far.FarSettings;
import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.nativebridge.PlanetBiome;
import io.github.chabelabela.worldengine.nativebridge.TerrainColumns;
import io.github.chabelabela.worldengine.planet.FaceCell;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.Planets;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

/**
 * A player on the moon in a real client (M5g): craters and dark plains, how high they jump, running out of air, the suit,
 * and a room that holds air until its door is opened.
 */
public class MoonClientGameTest extends AboardClientGameTest {
    private static final int TIMEOUT = 2_400;

    /** A column of the moon's face E1. */
    private record Spot(int x, int z, int y) {
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            command("gamerule send_command_feedback false");
            command("gamerule advance_time false");
            command("time set 5000");
            command("gamemode spectator @a");
            context.runOnClient(minecraft -> {
                minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                FarSettings.set(FarSettings.NORMAL);
                minecraft.options.cloudStatus().set(CloudStatus.OFF);
                minecraft.options.renderDistance().set(8);
            });
            Spot rim = server.computeOnServer(s -> rim(s.overworld().getSeed()));
            Spot plain = server.computeOnServer(s -> plain(s.overworld().getSeed()));
            WorldEngineMod.LOGGER.info("The moon: a crater's rim at {}, a plain at {}", rim, plain);
            view("over", rim.x - 60, rim.y + 170, rim.z, -90, 30);
            view("rim", rim.x, rim.y + 5, rim.z, -90, 14);
            command("time set 9000"); // the sun is up there too, then
            view("plain", plain.x, plain.y + 40, plain.z, -90, 14);

            stand(plain);
            jump();
            breathe(plain);
            base(plain);
        }
    }

    /** Where a large crater goes down steeply to the east. */
    private static Spot rim(long seed) {
        Spot best = null;
        int deepest = 0;
        for (int x = 600; x < 3_400; x += 24) {
            for (int z = 600; z < 3_400; z += 24) {
                int fall = height(x, z, seed) - height(x + 80, z, seed);
                if (fall > deepest) {
                    deepest = fall;
                    best = spot(x, z, seed);
                }
            }
        }
        if (deepest < 25) {
            throw new AssertionError("the moon has no deep craters: " + deepest);
        }
        return best;
    }

    /** The middle of the most level stretch of dark plain. */
    private static Spot plain(long seed) {
        Spot best = null;
        int least = Integer.MAX_VALUE;
        for (int x = 600; x < 3_400; x += 40) {
            for (int z = 600; z < 3_400; z += 40) {
                int middle = height(x, z, seed);
                int rough = 0;
                for (int n = 0; n < 9; n++) {
                    rough += Math.abs(height(x + (n % 3 - 1) * 9, z + (n / 3 - 1) * 9, seed) - middle);
                }
                if (rough < least && column(x, z, seed).biome(0, 0) == PlanetBiome.MARE) {
                    least = rough;
                    best = spot(x, z, seed);
                }
            }
        }
        if (best == null) {
            throw new AssertionError("the moon has no plains");
        }
        return best;
    }

    private static TerrainColumns column(int x, int z, long seed) {
        return PlanetTerrain.column(new PlanetHit(Planets.MOON, new FaceCell(PlanetFace.E1, x, z)), seed);
    }

    private static int height(int x, int z, long seed) {
        return column(x, z, seed).height(0, 0);
    }

    private static Spot spot(int x, int z, long seed) {
        return new Spot(Planets.MOON.layout().faceOriginX(PlanetFace.E1) + x,
                Planets.MOON.layout().faceOriginZ(PlanetFace.E1) + z, LevelShape.surfaceY(height(x, z, seed)) + 1);
    }

    private void view(String name, int x, int y, int z, int yaw, int pitch) {
        command("tp @a %d %d %d %d %d", x, y, z, yaw, pitch);
        FarClientGameTest.settle(context, "moon " + name);
        context.takeScreenshot("worldengine-moon-" + name);
    }

    /** The player stands on the ground at {@code spot}, in survival. */
    private void stand(Spot spot) {
        command("tp @a %d %d %d -90 0", spot.x, spot.y + 1, spot.z);
        context.waitTicks(20);
        command("gamemode survival @a");
        dress(true);
        context.waitFor(minecraft -> minecraft.player.onGround(), TIMEOUT);
    }

    private void dress(boolean helmet) {
        command("item replace entity @a armor.head with %s", helmet ? "worldengine:space_helmet" : "minecraft:air");
        if (helmet) {
            command("item replace entity @a armor.chest with worldengine:space_suit");
            command("item replace entity @a armor.legs with worldengine:space_trousers");
            command("item replace entity @a armor.feet with worldengine:space_boots");
        }
        context.waitTicks(3);
    }

    /** One jumps about four times as high as at home, and is in the air for long. */
    private void jump() {
        double from = context.computeOnClient(minecraft -> minecraft.player.getY());
        context.getInput().holdKeyFor(options -> options.keyJump, 2);
        double top = from;
        int ticks = 0;
        do {
            context.waitTick();
            top = Math.max(top, context.computeOnClient(minecraft -> minecraft.player.getY()));
        } while (++ticks < 200 && !context.computeOnClient(minecraft -> minecraft.player.onGround()));
        WorldEngineMod.LOGGER.info("A jump on the moon: {} blocks high, {} ticks", top - from, ticks);
        if (top - from < 4 || top - from > 6 || ticks < 50 || ticks > 90) {
            throw new AssertionError("a jump " + (top - from) + " blocks high that takes " + ticks + " ticks");
        }
    }

    private record Vitals(int air, float health, int suit) {
    }

    private Vitals vitals() {
        return context.computeOnClient(minecraft -> new Vitals(minecraft.player.getAirSupply(),
                minecraft.player.getHealth(), SpaceSuit.air(SpaceSuit.tank(minecraft.player))));
    }

    /** In the suit they live on its air; without the helmet they don't for long. */
    private void breathe(Spot spot) {
        context.waitTicks(100);
        Vitals in = vitals();
        if (in.air != 300 || in.health != 20 || in.suit > SpaceSuit.AIR - 100 || in.suit < SpaceSuit.AIR - 600) {
            throw new AssertionError("in the suit: " + in);
        }
        context.runOnClient(minecraft -> minecraft.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
        command("tp @a %d %d %d -90 12", spot.x, spot.y, spot.z);
        context.waitTicks(30);
        context.takeScreenshot("worldengine-moon-suit");
        context.runOnClient(minecraft -> minecraft.options.setCameraType(CameraType.THIRD_PERSON_BACK));
        context.waitTicks(5);
        context.takeScreenshot("worldengine-moon-suit-back");
        context.runOnClient(minecraft -> minecraft.options.setCameraType(CameraType.FIRST_PERSON));

        dress(false);
        context.waitTicks(150);
        Vitals out = vitals();
        context.takeScreenshot("worldengine-moon-no-helmet");
        if (out.air > 160 || out.air < 120 || out.health != 20 || out.suit > in.suit) {
            throw new AssertionError("without the helmet: " + out);
        }
        context.waitFor(minecraft -> minecraft.player.getHealth() < 20, 400);
    }

    /** A hut with a Life Support, a window and a door. */
    private void base(Spot spot) {
        int x = spot.x + 12;
        int y = spot.y;
        int z = spot.z;
        command("fill %d %d %d %d %d %d worldengine:hull_plating hollow", x, y - 1, z - 3, x + 6, y + 3, z + 3);
        command("fill %d %d %d %d %d %d glass", x + 6, y + 1, z - 1, x + 6, y + 1, z + 1);
        command("setblock %d %d %d worldengine:life_support[facing=south]", x + 3, y + 1, z - 3);
        command("setblock %d %d %d iron_door[facing=east,half=lower]", x, y, z);
        command("setblock %d %d %d iron_door[facing=east,half=upper]", x, y + 1, z);
        command("setblock %d %d %d lantern", x + 5, y, z + 2);
        command("tp @a %d %d %d -118 10", x + 2, y, z + 1);
        command("effect give @a minecraft:instant_health 1 5");
        context.waitTicks(110);
        Vitals inside = vitals();
        context.takeScreenshot("worldengine-moon-room");
        if (inside.air != 300 || inside.health != 20 || inside.suit <= SpaceSuit.AIR - 100) {
            throw new AssertionError("in the room without a helmet: " + inside);
        }
        // Outside, the lit machine and the window can be seen.
        command("gamemode spectator @a");
        command("tp @a %d %d %d 52 14", x + 13, y + 4, z - 6);
        context.waitTicks(40);
        context.takeScreenshot("worldengine-moon-hut");
        command("tp @a %d %d %d 180 10", x + 3, y, z);
        command("gamemode survival @a");
        // The door opens, and the machine shows where the air goes.
        command("setblock %d %d %d iron_door[facing=east,half=lower,open=true]", x, y, z);
        command("setblock %d %d %d iron_door[facing=east,half=upper,open=true]", x, y + 1, z);
        context.waitTicks(10);
        context.getInput().pressKey(options -> options.keyUse);
        context.waitTicks(4);
        context.takeScreenshot("worldengine-moon-leak");
        String said = server.computeOnServer(s -> s.overworld().getBlockState(new BlockPos(x + 3, y + 1, z - 3))
                .toString());
        if (!said.contains("lit=false")) {
            throw new AssertionError("the machine still thinks that the room is whole: " + said);
        }
        context.waitTicks(60);
        Vitals open = vitals();
        if (open.air > 250) {
            throw new AssertionError("with the door open: " + open);
        }
        boolean lives = server.computeOnServer(s -> player(s) instanceof ServerPlayer player && player.isAlive());
        if (!lives) {
            throw new AssertionError("the player is dead");
        }
    }
}
