package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.RideShips;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipHit;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A player who builds aboard a ship in a real client (M2d), with the keys and the mouse, while the ship flies, turns
 * and is tilted: places and breaks blocks, builds up under themselves and out over the edge, and opens a chest.
 */
public class BuildClientGameTest extends AboardClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            buildShip();
            board(0, 0.2, 0);
            motion(20, 5, 1, -3, 25);
            context.waitTicks(20);
            places();
            breaks();
            opensAChest();
            cracksAChest();
            shoots();
            guessesWrong();
            motion(0, 3, 0, 0, 10);
            context.waitTicks(20);
            buildsUp();
            buildsOut();
            buildsFast();
            glowsAtNight();
        }
    }

    private void hold(String item) {
        command("item replace entity @a hotbar.0 with %s", item);
        context.waitFor(minecraft -> !minecraft.player.getMainHandItem().isEmpty(), TIMEOUT);
    }

    private BlockState block(int x, int y, int z) {
        return context.computeOnClient(minecraft -> minecraft.level.getBlockState(plot(minecraft.player, x, y, z)));
    }

    private BlockState serverBlock(int x, int y, int z) {
        return server.computeOnServer(s -> s.overworld().getBlockState(ship(s).anchor().offset(x, y, z)));
    }

    private BlockPos plot(LocalPlayer player, int x, int y, int z) {
        return RideShips.get(player.level(), id).anchor().offset(x, y, z);
    }

    /** The player turns to {@code target}, a place in the ship. */
    private void aim(Vec3 target) {
        context.runOnClient(minecraft -> {
            LocalPlayer player = minecraft.player;
            RideShip ship = RideShips.get(player.level(), id);
            Vec3 way = ship.frame().toWorld(target).subtract(player.getEyePosition()).normalize();
            player.setYRot((float) Math.toDegrees(Math.atan2(-way.x, way.z)));
            player.setXRot((float) -Math.toDegrees(Math.asin(way.y)));
            player.yRotO = player.getYRot();
            player.xRotO = player.getXRot();
        });
    }

    /** Aims at {@code target} and clicks, and lets a tick pass. */
    private void click(Vec3 target, int button) {
        aim(target);
        context.getInput().pressMouse(button);
        context.waitTick();
    }

    private void check(boolean right, String what) {
        if (!right) {
            throw new AssertionError(what);
        }
    }

    /** Waits until the server and what is drawn here agree. */
    private void agrees(String what) {
        context.waitFor(minecraft -> ClientShips.guesses(id) == 0 && ClientShips.drawnHash(id).isPresent(), TIMEOUT);
        context.waitTicks(5);
        check(context.computeOnClient(minecraft -> ClientShips.guesses(id)) == 0, what + ": nothing is guessed");
        BlockPos min = server.computeOnServer(s -> ship(s).anchor().offset(ship(s).min()[0], ship(s).min()[1],
                ship(s).min()[2]));
        BlockPos max = server.computeOnServer(s -> ship(s).anchor().offset(ship(s).max()[0], ship(s).max()[1],
                ship(s).max()[2]));
        List<BlockState> there = server.computeOnServer(s -> BlockPos.betweenClosedStream(min, max)
                .map(pos -> s.overworld().getBlockState(pos)).toList());
        List<BlockState> here = context.computeOnClient(minecraft -> BlockPos.betweenClosedStream(min, max)
                .map(pos -> minecraft.level.getBlockState(pos)).toList());
        check(there.equals(here), what + ": the same blocks here and on the server");
        AABB box = context.computeOnClient(minecraft -> RideShips.get(minecraft.level, id).box());
        AABB theirs = server.computeOnServer(s -> ship(s).box());
        check(box.equals(theirs), what + ": the same box: " + box + ", " + theirs);
    }

    private void places() {
        hold("minecraft:oak_stairs 16");
        for (int t = 0; t < 10; t++) {
            aim(new Vec3(0.5, 2, 2.5));
            context.waitTick();
        }
        context.runOnClient(minecraft -> {
            HitResult hit = minecraft.hitResult;
            check(hit instanceof ShipHit ship && ship.getBlockPos().equals(plot(minecraft.player, 0, 1, 2)),
                    "the player looks at the deck: " + hit);
        });
        aim(new Vec3(0.5, 2, 2.5));
        context.takeScreenshot("worldengine-build-1-outline");
        click(new Vec3(0.5, 2, 2.5), InputConstants.MOUSE_BUTTON_RIGHT);
        // There at once, before the server has heard of it; facing away from the player, in the ship.
        BlockState stairs = block(0, 2, 2);
        check(stairs.is(Blocks.OAK_STAIRS) && stairs.getValue(StairBlock.FACING) == Direction.SOUTH,
                "stairs at once: " + stairs);
        agrees("stairs");
        check(serverBlock(0, 2, 2).equals(stairs), "the same stairs on the server: " + serverBlock(0, 2, 2));
        context.takeScreenshot("worldengine-build-2-placed");
    }

    private void breaks() {
        context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
        for (int t = 0; t < 30; t++) {
            aim(new Vec3(0.5, 2.3, 2.4));
            context.waitTick();
        }
        context.takeScreenshot("worldengine-build-3-cracks");
        check(context.computeOnClient(minecraft -> !minecraft.level.destructionProgress().isEmpty()),
                "it shows cracks");
        for (int t = 0; t < 80 && !block(0, 2, 2).isAir(); t++) {
            aim(new Vec3(0.5, 2.3, 2.4));
            context.waitTick();
        }
        context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
        check(block(0, 2, 2).isAir(), "broken");
        context.takeScreenshot("worldengine-build-4-broken");
        agrees("broken stairs");
        context.waitFor(minecraft -> {
            List<ItemEntity> drops = minecraft.level.getEntitiesOfClass(ItemEntity.class,
                    minecraft.player.getBoundingBox().inflate(8));
            // Picked up already, or lying aboard.
            return drops.isEmpty() ? minecraft.player.getInventory().countItem(Blocks.OAK_STAIRS.asItem()) == 16
                    : drops.stream().allMatch(drop -> Riding.ship(drop) == id);
        }, 100);
    }

    private void opensAChest() {
        hold("minecraft:chest");
        click(new Vec3(0.5, 2, 2.5), InputConstants.MOUSE_BUTTON_RIGHT);
        check(block(0, 2, 2).is(Blocks.CHEST), "a chest: " + block(0, 2, 2));
        agrees("a chest");
        context.waitTicks(5);
        click(new Vec3(0.5, 2.5, 2.2), InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitForScreen(ContainerScreen.class);
        context.waitTicks(30);
        check(context.computeOnClient(minecraft -> minecraft.gui.screen() instanceof ContainerScreen),
                "it stays open while the ship flies");
        check(lid() > 0.9, "its lid is open: " + lid());
        context.runOnClient(minecraft -> minecraft.player.closeContainer());
        context.waitTick();
        context.takeScreenshot("worldengine-build-5-chest");
        context.waitTicks(20);
        check(lid() < 0.1, "and closes: " + lid());
        context.runOnClient(minecraft -> {
            BlockPos chest = plot(minecraft.player, 0, 2, 2);
            var sound = new SimpleSoundInstance(SoundEvents.CHEST_CLOSE, SoundSource.BLOCKS, 1, 1,
                    minecraft.level.getRandom(), chest);
            Vec3 heard = new Vec3(sound.getX(), sound.getY(), sound.getZ());
            check(heard.distanceTo(minecraft.player.position()) < 4, "it is heard from where it is: " + heard);
        });
    }

    /** A chest is drawn by its own renderer, cracks and all; it is left standing. */
    private void cracksAChest() {
        context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
        for (int t = 0; t < 40; t++) {
            aim(new Vec3(0.5, 2.5, 2.2));
            context.waitTick();
        }
        context.takeScreenshot("worldengine-build-5-chest-cracks");
        context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(3);
        check(block(0, 2, 2).is(Blocks.CHEST), "the chest still stands");
    }

    private float lid() {
        return context.computeOnClient(minecraft -> ((ChestBlockEntity) minecraft.level.getBlockEntity(
                plot(minecraft.player, 0, 2, 2))).getOpenNess(1));
    }

    /** An arrow in the wall stays there while the ship flies on. */
    private void shoots() {
        server.runOnServer(s -> {
            Vec3 from = ship(s).frame().toWorld(new Vec3(2.5, 3.5, -1.5));
            Vec3 way = ship(s).frame().turnToWorld(new Vec3(1, 0, 0));
            Arrow arrow = new Arrow(s.overworld(), from.x, from.y, from.z,
                    new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ARROW), null);
            arrow.shoot(way.x, way.y, way.z, 2, 0);
            s.overworld().addFreshEntity(arrow);
        });
        context.waitTicks(20);
        Vec3 stuck = arrow();
        check(Math.abs(stuck.x - 5) < 0.3, "the arrow is in the wall: " + stuck);
        for (int t = 0; t < 20; t++) {
            context.waitTick();
            near(arrow(), stuck, 0.01, "the arrow stays there");
        }
    }

    private Vec3 arrow() {
        return context.computeOnClient(minecraft -> {
            for (Entity entity : minecraft.level.entitiesForRendering()) {
                if (entity instanceof Arrow && Riding.ship(entity) == id) {
                    return RideShips.get(minecraft.level, id).frame().toShip(entity.position());
                }
            }
            throw new AssertionError("no arrow aboard");
        });
    }

    /** What this client alone believes doesn't last. */
    private void guessesWrong() {
        context.runOnClient(minecraft -> minecraft.level.setBlock(plot(minecraft.player, -2, 7, 0),
                Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL));
        check(context.computeOnClient(minecraft -> ClientShips.guesses(id)) == 1, "one guess");
        check(context.computeOnClient(minecraft -> RideShips.get(minecraft.level, id).box().maxY) == 8,
                "the ship's box reaches it");
        context.waitFor(minecraft -> ClientShips.guesses(id) == 0, 150);
        check(block(-2, 7, 0).isAir(), "it is gone again");
        agrees("after a wrong guess");
    }

    /** Jumps and places blocks underneath, as players do. */
    private void buildsUp() {
        board(-2, 0.2, -2);
        pillar();
        context.takeScreenshot("worldengine-build-6-pillar");
    }

    private void pillar() {
        hold("minecraft:cobblestone 64");
        Vec3 from = place("before building up");
        context.getInput().holdKey(options -> options.keyJump);
        context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        for (int t = 0; t < 80; t++) {
            Vec3 at = place("building up");
            aim(new Vec3(at.x, at.y - 1, at.z + 0.01));
            context.waitTick();
        }
        context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        context.getInput().releaseKey(options -> options.keyJump);
        context.waitTicks(20);
        Vec3 up = place("built up");
        check(up.y - from.y >= 4, "the player stands on what they built: " + (up.y - from.y));
        near(serverPlace(), up, 0.01, "on the server too");
        agrees("a pillar");
    }

    /** Sneaks backwards over the edge, building on. */
    private void buildsOut() {
        board(0, 0.2, 4.5);
        hold("minecraft:cobblestone 64");
        context.getInput().holdKey(options -> options.keyShift);
        context.waitTicks(3);
        for (int k = 0; k < 4; k++) {
            int edge = 6 + k; // the first block over the edge is at z = 6
            // Out over the edge, as far as sneaking lets them, facing back at the ship.
            aim(new Vec3(0.5, 3.62, -20));
            context.getInput().holdKey(options -> options.keyDown);
            for (int t = 0; t < 25; t++) {
                aim(new Vec3(0.5, 3.62, -20));
                context.waitTick();
            }
            context.getInput().releaseKey(options -> options.keyDown);
            context.waitTicks(3);
            click(new Vec3(0.5, 1.5, edge), InputConstants.MOUSE_BUTTON_RIGHT);
            check(block(0, 1, edge).is(Blocks.COBBLESTONE), "a block out over the edge, " + k + ": "
                    + block(0, 1, edge) + ", the player at " + place("building out"));
            context.waitTicks(5);
        }
        context.getInput().releaseKey(options -> options.keyShift);
        agrees("a bridge");
        check(server.computeOnServer(s -> ship(s).max()[2]) == 9, "the ship is longer");
        check(place("out there").z > 8, "the player stands out there: " + place("out there"));
        aim(new Vec3(0.5, 1, 3));
        context.waitTicks(3);
        context.takeScreenshot("worldengine-build-7-bridge");
    }

    /** At 100 m/s, a row of blocks, and a pillar; but no block where the player stands. */
    private void buildsFast() {
        board(0, 0.2, 0);
        hold("minecraft:glass 16");
        motion(0, 100, 0, 0, 0);
        context.waitTicks(10);
        for (int x = -1; x <= 2; x++) {
            click(new Vec3(x + 0.5, 2, -2.5), InputConstants.MOUSE_BUTTON_RIGHT);
            check(block(x, 2, -3).is(Blocks.GLASS), "glass at " + x + " while flying fast: " + block(x, 2, -3));
            context.waitTicks(4);
        }
        agrees("fast");
        context.takeScreenshot("worldengine-build-8-fast");
        motion(0, 0, 0, 0, 0);
        context.waitTicks(5);
        board(3, 0.2, 3);
        motion(0, 100, 0, 0, 0);
        context.waitTicks(10);
        for (int t = 0; t < 10; t++) {
            Vec3 at = place("while flying fast");
            click(new Vec3(at.x, at.y, at.z + 0.01), InputConstants.MOUSE_BUTTON_RIGHT);
            check(context.computeOnClient(minecraft -> ClientShips.guesses(id)) == 0,
                    "no block where the player stands");
        }
        pillar();
        motion(0, 0, 0, 0, 0);
        context.waitTicks(5);
    }

    /** Torches light the ship, and burn. */
    private void glowsAtNight() {
        command("time set 18000");
        board(0, 0.2, -2);
        hold("minecraft:torch 16");
        motion(15, 3, 0, 0, 10);
        context.waitTicks(20);
        click(new Vec3(0.5, 2, 0.5), InputConstants.MOUSE_BUTTON_RIGHT);
        context.waitTicks(5);
        click(new Vec3(2.5, 2, 0.5), InputConstants.MOUSE_BUTTON_RIGHT);
        agrees("torches");
        check(block(0, 2, 0).is(Blocks.TORCH) && block(2, 2, 0).is(Blocks.TORCH), "two torches");
        context.waitTicks(40);
        aim(new Vec3(1.5, 2.3, 0.5));
        context.waitTicks(2);
        context.takeScreenshot("worldengine-build-9-torches");
    }
}
