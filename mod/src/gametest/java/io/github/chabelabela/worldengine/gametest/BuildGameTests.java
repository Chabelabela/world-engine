package io.github.chabelabela.worldengine.gametest;

import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.gametest.RideGameTests.Deck;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import io.github.chabelabela.worldengine.ship.ride.ShipHit;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Building aboard ships, and using their blocks, on a real server (M2d): on {@link RideGameTests}' decks. */
public class BuildGameTests {
    /** A turn about y, then a roll about the ship's length. */
    private static double[] turned(double yaw, double roll) {
        double y = Math.toRadians(yaw) / 2;
        double z = Math.toRadians(roll) / 2;
        // (0, sin y, 0, cos y) * (0, 0, sin z, cos z)
        return new double[] {Math.sin(y) * Math.sin(z), Math.sin(y) * Math.cos(z), Math.cos(y) * Math.sin(z),
            Math.cos(y) * Math.cos(z)};
    }

    private static Vec3 centre(Deck deck) {
        return new Vec3(deck.ship.mass().cx(), deck.ship.mass().cy(), deck.ship.mass().cz());
    }

    /** The velocity of the point {@code at} of a ship that has {@code motion} and its centre of mass at {@code centre}. */
    private static Vec3 velocity(ShipMotion motion, Vec3 centre, Vec3 at) {
        Vec3 way = new ShipFrame(0, 0, 0, motion.qx(), motion.qy(), motion.qz(), motion.qw())
                .turnToWorld(at.subtract(centre));
        return new Vec3(motion.vx(), motion.vy(), motion.vz())
                .add(new Vec3(motion.wx(), motion.wy(), motion.wz()).cross(way));
    }

    private static BlockPos plot(Deck deck, int x, int y, int z) {
        return deck.ship.anchor().offset(x, y, z);
    }

    private static BlockState block(Deck deck, int x, int y, int z) {
        return deck.level.getBlockState(plot(deck, x, y, z));
    }

    /** A player aboard at {@code place}, as their client would have told. */
    private static ServerPlayer aboard(Deck deck, Vec3 place) {
        ServerPlayer player = RideGameTests.player(deck.helper, deck.at(place.x, place.y, place.z));
        RideGameTests.send(player, deck.ship.id(), place, player.position());
        deck.helper.assertTrue(Riding.ship(player) == deck.ship.id(), "aboard");
        return player;
    }

    private static void leave(ServerPlayer player) {
        player.level().getServer().getPlayerList().remove(player);
    }

    /** {@code player} turns to {@code target}, a place in the ship, and looks at what is there. */
    private static BlockHitResult look(Deck deck, ServerPlayer player, Vec3 target) {
        Vec3 eyes = player.getEyePosition();
        Vec3 way = deck.at(target.x, target.y, target.z).subtract(eyes).normalize();
        player.setYRot((float) Math.toDegrees(Math.atan2(-way.x, way.z)));
        player.setXRot((float) -Math.toDegrees(Math.asin(way.y)));
        player.setYHeadRot(player.getYRot());
        return (BlockHitResult) player.pick(player.blockInteractionRange(), 1, false);
    }

    /** {@code player} uses {@code stack} on what they see towards {@code target}, as their client would tell. */
    private static BlockHitResult use(Deck deck, ServerPlayer player, ItemStack stack, Vec3 target) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockHitResult hit = look(deck, player, target);
        player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,
                ShipHit.toUse(hit), 1));
        return hit;
    }

    @GameTest
    public void aRayHitsWhatIsNearestInTheWorldOrAShip(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            deck.motion(turned(35, 25), 0, 0, 0, 0);
            deck.tick(2);
            Vec3 from = deck.at(-2.4, 5, 1.6);
            Vec3 to = deck.at(-2.4, -5, 1.6);
            var ray = new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE,
                    CollisionContext.empty());
            BlockHitResult hit = deck.level.clip(ray);
            helper.assertTrue(hit instanceof ShipHit, "a ship is hit: " + hit);
            helper.assertTrue(hit.getBlockPos().equals(plot(deck, -3, -1, 1)), "that block: " + hit.getBlockPos());
            helper.assertTrue(hit.getDirection() == Direction.UP, "from above, as the ship has it");
            deck.near(hit.getLocation(), deck.at(-2.4, 0, 1.6), 1.0E-6, "where it is in the world");
            deck.near(ShipHit.toUse(hit).getLocation(), Vec3.atLowerCornerOf(deck.ship.anchor()).add(-2.4, 0, 1.6),
                    1.0E-6, "and in the plot");

            // A block of the world in front of it is hit first; one behind it isn't.
            BlockPos before = BlockPos.containing(from.lerp(to, 0.25));
            deck.level.setBlock(before, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            hit = deck.level.clip(ray);
            helper.assertTrue(!(hit instanceof ShipHit) && hit.getBlockPos().equals(before), "the world's: " + hit);
            deck.level.setBlock(before, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            BlockPos behind = BlockPos.containing(from.lerp(to, 0.9));
            deck.level.setBlock(behind, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            helper.assertTrue(deck.level.clip(ray) instanceof ShipHit, "the ship's again");
            deck.level.setBlock(behind, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);

            // Past the ship.
            hit = deck.level.clip(new ClipContext(deck.at(-9, 5, 0), deck.at(-9, -5, 0), ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.NONE, CollisionContext.empty()));
            helper.assertTrue(hit.getType() == HitResult.Type.MISS, "nothing beside it: " + hit);
        }
        helper.succeed();
    }

    @GameTest
    public void aPlayerBuildsOnATurnedMovingShip(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            deck.motion(turned(100, 20), 6, 1, -3, Math.toRadians(30));
            ServerPlayer player = aboard(deck, new Vec3(-0.5, 0, -2.5));
            try {
                deck.tick(5);
                int blocks = deck.ship.blockCount();
                double mass = deck.ship.mass().mass();
                Vec3 real = player.position();

                // Towards +z and a little down, as the ship has it: whatever the world's directions are.
                BlockHitResult hit = use(deck, player, new ItemStack(Items.OAK_STAIRS, 5), new Vec3(-0.5, 0, -0.4));
                helper.assertTrue(hit.getBlockPos().equals(plot(deck, -1, -1, -1)), "looks at " + hit);
                BlockState stairs = block(deck, -1, 0, -1);
                helper.assertTrue(stairs.is(Blocks.OAK_STAIRS), "stairs on the deck: " + stairs);
                helper.assertTrue(stairs.getValue(StairBlock.FACING) == Direction.SOUTH,
                        "they lead away from the player in the ship: " + stairs);
                helper.assertTrue(player.getMainHandItem().getCount() == 4, "one is used up");
                helper.assertTrue(player.position().equals(real), "the player is where they were");
                helper.assertTrue(deck.ship.blockCount() == blocks + 1, "one block more");
                deck.tick(2);
                helper.assertTrue(deck.ship.mass().mass() > mass + 100, "and heavier: " + deck.ship.mass().mass());
                helper.assertTrue(Riding.ship(player) == deck.ship.id(), "still aboard");

                // Too far: 6 blocks away in the ship.
                ServerPlayer far = aboard(deck, new Vec3(2.5, 0, 3.4));
                try {
                    far.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 5));
                    far.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,
                            new BlockHitResult(Vec3.atLowerCornerOf(plot(deck, -3, 0, -3)).add(0.5, 0, 0.5),
                                    Direction.UP, plot(deck, -3, -1, -3), false), 2));
                    helper.assertTrue(block(deck, -3, 0, -3).isAir(), "out of reach");
                } finally {
                    leave(far);
                }
            } finally {
                leave(player);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void aShipGrowsAndMovesOnAsItDid(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            var viewer = new ShipSyncGameTests.Viewer(deck.level, deck.at(0, 3, 0));
            deck.viewers.add(viewer);
            deck.motion(null, 2, 0, 0, 1);
            deck.tick(12);
            Vec3 centre = centre(deck);

            // A row of iron out over the edge, beyond the ship's box.
            for (int x = -4; x >= -9; x--) {
                deck.level.setBlock(plot(deck, x, -1, -3), Blocks.IRON_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
            }
            helper.assertTrue(deck.ship.min()[0] == -9, "the box reaches there at once");
            deck.tick(1); // its body is built again from the motion this takes, and shown moving a tick later
            Vec3 newCentre = centre(deck);
            helper.assertTrue(newCentre.x < centre.x - 1, "the centre of mass moved: " + newCentre);
            ShipMotion before = deck.ship.motion();
            Vec3 corner = velocity(before, centre, new Vec3(-3, 0, -3));
            Vec3 there = velocity(before, centre, newCentre);
            helper.assertTrue(there.distanceTo(new Vec3(before.vx(), before.vy(), before.vz())) > 2,
                    "which moves otherwise than the old one: " + there);
            deck.tick(1);
            ShipMotion after = deck.ship.motion();
            deck.near(new Vec3(after.vx(), after.vy(), after.vz()), there, 1.0E-3, "as that point did");
            deck.near(velocity(after, newCentre, new Vec3(-3, 0, -3)),
                    corner.subtract(there).yRot((float) before.wy() / 20).add(there), 0.05,
                    "and the corner turns about it");
            deck.near(new Vec3(after.wx(), after.wy(), after.wz()), new Vec3(before.wx(), before.wy(), before.wz()),
                    0.05, "as fast as before");

            deck.tick(3);
            var copy = viewer.copies.get(deck.ship.id());
            helper.assertTrue(copy.get(-9, -1, -3).is(Blocks.IRON_BLOCK), "the viewer sees it");
            helper.assertTrue(copy.hash() == viewer.expected.get(deck.ship.id()), "the copies match");
            var edits = viewer.received(ShipPayloads.Edits.class);
            helper.assertTrue(edits.getLast().min()[0] == -9, "with the new box");

            // Taken away again, the box shrinks.
            for (int x = -4; x >= -9; x--) {
                deck.level.setBlock(plot(deck, x, -1, -3), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }
            deck.host.tick();
            helper.assertTrue(deck.ship.min()[0] == -3, "as small as before: " + deck.ship.min()[0]);
            helper.assertTrue(Math.abs(deck.ship.mass().cx() - centre.x) < 1.0E-6, "the same centre of mass");
        }
        helper.succeed();
    }

    @GameTest
    public void nothingIsBuiltIntoThoseAboard(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            deck.motion(turned(45, 15), 0, 0, 0, 0);
            deck.tick(2);
            ServerPlayer player = aboard(deck, new Vec3(-0.5, 0, -2.5));
            var pig = deck.pig(deck.at(-1.5, 0.3, -0.5));
            try {
                deck.tick(20, pig);
                helper.assertTrue(Riding.ship(pig) == deck.ship.id(), "the pig is aboard");
                BlockHitResult hit = use(deck, player, new ItemStack(Items.STONE, 5), new Vec3(-1.5, 0, -1.1));
                helper.assertTrue(block(deck, -2, 0, -2).is(Blocks.STONE), "beside the pig at " + deck.place(pig)
                        + ": " + hit.getDirection() + " of " + hit.getBlockPos().subtract(deck.ship.anchor())
                        + " at " + deck.ship.frame().toShip(hit.getLocation()));
                Vec3 at = Vec3.atLowerCornerOf(plot(deck, -2, 0, -1)).add(0.5, 0, 0.5);
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 5));
                player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,
                        new BlockHitResult(at, Direction.UP, plot(deck, -2, -1, -1), false), 3));
                helper.assertTrue(block(deck, -2, 0, -1).isAir(), "not where the pig stands");
                use(deck, player, new ItemStack(Items.STONE, 5), new Vec3(-0.5, 0, -2.45));
                helper.assertTrue(block(deck, -1, 0, -3).isAir(), "nor where the player does");
                use(deck, player, new ItemStack(Items.TORCH, 5), new Vec3(-0.5, 0, -2.45));
                helper.assertTrue(block(deck, -1, 0, -3).is(Blocks.TORCH), "but a torch is in nobody's way");
            } finally {
                pig.discard();
                leave(player);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void whatAPlayerBreaksFallsOnTheDeck(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            deck.motion(turned(60, 0), 4, 0, 4, Math.toRadians(40));
            deck.level.setBlock(plot(deck, -1, 1, 0), Blocks.OAK_PLANKS.defaultBlockState(), Block.UPDATE_ALL);
            ServerPlayer player = aboard(deck, new Vec3(1.5, 0, 0.5));
            try {
                deck.tick(3);
                int blocks = deck.ship.blockCount();
                BlockHitResult hit = look(deck, player, new Vec3(0, 1.5, 0.5));
                helper.assertTrue(hit.getBlockPos().equals(plot(deck, -1, 1, 0)), "looks over the core: " + hit);
                player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, hit.getBlockPos(),
                        hit.getDirection(), 1));
                helper.assertTrue(!block(deck, -1, 1, 0).isAir(), "planks take a while by hand");
                for (int t = 0; t < 70; t++) {
                    player.gameMode.tick();
                }
                player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, hit.getBlockPos(),
                        hit.getDirection(), 2));
                helper.assertTrue(block(deck, -1, 1, 0).isAir(), "broken");
                helper.assertTrue(deck.ship.blockCount() == blocks - 1, "one block less");
                List<ItemEntity> drops = deck.level.getEntitiesOfClass(ItemEntity.class,
                        new AABB(deck.at(-0.5, 1.5, 0.5), deck.at(-0.5, 1.5, 0.5)).inflate(1.5));
                helper.assertTrue(drops.size() == 1 && drops.getFirst().getItem().is(Items.OAK_PLANKS),
                        "it dropped at the ship: " + drops);
                ItemEntity drop = drops.getFirst();
                deck.tick(60, drop);
                helper.assertTrue(Riding.ship(drop) == deck.ship.id() && drop.onGround(), "and lies aboard: "
                        + deck.place(drop));
                drop.discard();
            } finally {
                leave(player);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void aShipWithNothingLeftIsGone(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            int id = deck.ship.id();
            ServerPlayer player = aboard(deck, new Vec3(-0.5, 0, -2.5));
            try {
                deck.motion(null, 5, 0, 0, 0);
                deck.tick(2);
                for (BlockPos pos : BlockPos.betweenClosed(plot(deck, -3, -1, -3), plot(deck, 3, 2, 3))) {
                    if (!pos.equals(deck.ship.anchor())) {
                        deck.level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    }
                }
                deck.tick(3);
                helper.assertTrue(deck.host.ships().get(id) != null && deck.ship.blockCount() == 1,
                        "the core alone is a ship");
                // A torch alone holds nothing up: it falls off, and the ship is gone.
                deck.level.setBlock(plot(deck, 0, 1, 0), Blocks.TORCH.defaultBlockState(), Block.UPDATE_ALL);
                deck.level.setBlock(deck.ship.anchor(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                deck.tick(3);
                helper.assertTrue(deck.host.ships().get(id) == null, "no ship any more");
                helper.assertTrue(block(deck, 0, 1, 0).isAir(), "nor anything in its plot");
                helper.assertTrue(Riding.ship(player) == 0, "nobody is aboard");
            } finally {
                deck.level.getEntitiesOfClass(ItemEntity.class, new AABB(player.position(), player.position())
                        .inflate(20)).forEach(ItemEntity::discard);
                leave(player);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void liquidsStayOffShips(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            BlockPos pos = plot(deck, -2, 0, -2);
            boolean poured = ((BucketItem) Items.WATER_BUCKET).emptyContents(null, deck.level, pos, null);
            helper.assertTrue(!poured && deck.level.getBlockState(pos).isAir(), "no water from a bucket");
            deck.level.setBlock(pos, Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
            deck.host.tick();
            helper.assertTrue(deck.level.getBlockState(pos).isAir(), "nor from anywhere else");
            helper.assertTrue(deck.ship.max()[1] == 2 && deck.ship.min()[1] == -1, "the box is as it was");
        }
        helper.succeed();
    }

    @GameTest
    public void sandFallsOntoAShip(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            deck.motion(turned(30, 0), 3, 0, 1, Math.toRadians(20));
            deck.tick(2);
            int blocks = deck.ship.blockCount();
            BlockPos high = plot(deck, -2, 4, 1);
            deck.level.setBlock(high, Blocks.SAND.defaultBlockState(), Block.UPDATE_CLIENTS);
            FallingBlockEntity sand = FallingBlockEntity.fall(deck.level, high, Blocks.SAND.defaultBlockState());
            deck.near(deck.place(sand), new Vec3(-1.5, 4, 1.5), 1.0E-6, "it falls at the ship");
            deck.tick(40, sand);
            helper.assertTrue(sand.isRemoved(), "it landed: " + deck.place(sand));
            helper.assertTrue(block(deck, -2, 0, 1).is(Blocks.SAND), "as a block of the ship");
            helper.assertTrue(deck.ship.blockCount() == blocks + 1, "which is one more");
        }
        helper.succeed();
    }

    @GameTest
    public void arrowsStickInShips(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            deck.motion(turned(20, 10), 8, 0, 0, Math.toRadians(45));
            deck.tick(2);
            Vec3 from = deck.at(0.5, 1.5, 1.5);
            Arrow arrow = new Arrow(deck.level, from.x, from.y, from.z, new ItemStack(Items.ARROW), null);
            Vec3 way = deck.at(3, 1.5, 1.5).subtract(from).normalize();
            arrow.shoot(way.x, way.y, way.z, 2, 0);
            deck.level.addFreshEntity(arrow);
            deck.tick(5, arrow);
            helper.assertTrue(Riding.ship(arrow) == deck.ship.id(), "it sticks: " + deck.place(arrow));
            Vec3 place = deck.place(arrow);
            helper.assertTrue(Math.abs(place.x - 3) < 0.2, "in the wall: " + place);
            deck.tick(80, arrow);
            deck.near(deck.place(arrow), place, 1.0E-3, "and goes along");
            // The wall moved while it flew: whichever block of it was hit.
            for (BlockPos pos : BlockPos.betweenClosed(plot(deck, 3, 0, -3), plot(deck, 3, 2, 3))) {
                deck.level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }
            deck.tick(3, arrow);
            helper.assertTrue(deck.place(arrow).distanceTo(place) > 1.0E-3, "until its block is gone");
            arrow.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void aChestAboardStaysOpenWhileTheShipMoves(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            BlockPos chest = plot(deck, -2, 0, 1);
            deck.level.setBlock(chest, Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
            deck.motion(turned(70, 10), 20, 0, 0, Math.toRadians(30));
            ServerPlayer player = aboard(deck, new Vec3(-1.5, 0, -0.5));
            try {
                deck.tick(2);
                use(deck, player, ItemStack.EMPTY, new Vec3(-1.5, 0.5, 1.2));
                helper.assertTrue(player.containerMenu instanceof ChestMenu, "it opens");
                deck.tick(40);
                helper.assertTrue(player.containerMenu.stillValid(player), "it stays open while the ship moves");
                ((ChestBlockEntity) deck.level.getBlockEntity(chest)).recheckOpen();
                helper.assertTrue(ChestBlockEntity.getOpenCount(deck.level, chest) == 1, "someone has it open");
                player.closeContainer();
                helper.assertTrue(ChestBlockEntity.getOpenCount(deck.level, chest) == 0, "nobody has any more");

                // Beds and pictures are refused; the core tells about the ship.
                deck.level.setBlock(chest, Blocks.BED.pick(DyeColor.RED).defaultBlockState(), Block.UPDATE_CLIENTS);
                use(deck, player, ItemStack.EMPTY, new Vec3(-1.5, 0.4, 1.2));
                helper.assertTrue(!player.isSleeping() && block(deck, -2, 0, 1).is(Blocks.BED.pick(DyeColor.RED)),
                        "nobody sleeps, nothing explodes");
                use(deck, player, new ItemStack(Items.PAINTING), new Vec3(3, 1.5, -0.5));
                helper.assertTrue(player.getMainHandItem().getCount() == 1, "no pictures");
                use(deck, player, ItemStack.EMPTY, new Vec3(0, 0.5, 0.5));
                helper.assertTrue(block(deck, 0, 0, 0).is(WorldEngineBlocks.shipCore()), "the core is still there");
            } finally {
                leave(player);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void whatAPlayerThrowsOrShootsHasTheShipsSpeed(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            deck.motion(null, 50, 0, 0, 0);
            ServerPlayer player = aboard(deck, new Vec3(-1.5, 0, -0.5));
            player.setGameMode(GameType.SURVIVAL);
            try {
                deck.tick(3);
                ItemEntity thrown = player.drop(new ItemStack(Items.DIAMOND), true,
                        Prediction.SERVER_ONLY);
                helper.assertTrue(Riding.ship(thrown) == deck.ship.id(), "a thrown item is aboard");
                deck.tick(40, thrown);
                helper.assertTrue(Riding.ship(thrown) == deck.ship.id() && thrown.onGround(), "and lands there: "
                        + deck.place(thrown));
                thrown.discard();

                Vec3 eyes = player.getEyePosition();
                Arrow arrow = new Arrow(deck.level, player, new ItemStack(Items.ARROW), null);
                arrow.setPos(eyes);
                arrow.shoot(0, 1, 0, 1, 0);
                deck.level.addFreshEntity(arrow);
                Vec3 speed = arrow.getDeltaMovement();
                deck.near(speed, new Vec3(2.5, speed.y, 0), 0.05, "an arrow shot upwards keeps up with the ship");
                arrow.discard();
            } finally {
                leave(player);
            }
        }
        helper.succeed();
    }
}
