package io.github.chabelabela.worldengine.gametest;

import com.mojang.serialization.JsonOps;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.nativebridge.ShipHolds;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.ShipAssembly;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.Ships;
import io.github.chabelabela.worldengine.ship.ride.HoldWater;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.github.chabelabela.worldengine.ship.sync.ShipSync;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

/**
 * Ships in the water on a real server (M2f). Each test has a pool of its own high above its area, at a height of its
 * own, and runs within one server tick, so that the world's water stands still.
 */
public class FloatGameTests {
    private static final AtomicInteger PLOTS = new AtomicInteger(500_000);
    private static final AtomicInteger LAYERS = new AtomicInteger();
    private static final int PLACE = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    /** Half the pool's inner width, and its depth, in blocks. */
    private static final int HALF = 7;
    private static final int DEEP = 7;
    /** The height each pool has for itself, if it isn't deeper. */
    private static final int LAYER = 16;
    /** So many of them stay below the world's top; after that, they start again where pools have been emptied. */
    private static final int MOST_LAYERS = 11;
    private static final BlockState WATER = Blocks.WATER.defaultBlockState();
    private static final BlockState PLANKS = Blocks.OAK_PLANKS.defaultBlockState();

    /** A glass pool full of still water, whose surface is in the blocks of height 0. */
    static final class Pool implements AutoCloseable {
        final GameTestHelper helper;
        final ServerLevel level;
        final int half;
        final int deep;
        final BlockPos middle;
        final ShipHost host;
        final List<ShipSync.Viewer> viewers = new ArrayList<>();

        Pool(GameTestHelper helper) {
            this(helper, HALF, DEEP);
        }

        /** With {@code half} its inner width, and {@code deep}. */
        Pool(GameTestHelper helper, int half, int deep) {
            this.helper = helper;
            this.half = half;
            this.deep = deep;
            level = helper.getLevel();
            int layers = (deep + 8) / LAYER + 1;
            middle = helper.absolutePos(new BlockPos(3, 0, 3)).atY(80 + deep - DEEP
                    + LAYER * (LAYERS.getAndAdd(layers) % MOST_LAYERS));
            host = ShipHost.forTest(level, PLOTS.getAndAdd(16), () -> viewers);
            for (BlockPos pos : BlockPos.betweenClosed(at(-half - 1, -deep, -half - 1), at(half + 1, 0, half + 1))) {
                BlockPos from = pos.subtract(middle);
                boolean inside = Math.abs(from.getX()) <= half && Math.abs(from.getZ()) <= half && from.getY() > -deep;
                level.setBlock(pos, inside ? WATER : Blocks.GLASS.defaultBlockState(), PLACE);
            }
        }

        BlockPos at(int x, int y, int z) {
            return middle.offset(x, y, z);
        }

        double surface() {
            return middle.getY() + 8 / 9.0;
        }

        void set(int x, int y, int z, BlockState state) {
            level.setBlock(at(x, y, z), state, PLACE);
        }

        /** An open hull, 5x5 and 4 high with its floor at height {@code floor}, and {@code inside} it. */
        ShipRecord hull(int floor, BlockState walls, BlockState inside) {
            for (BlockPos pos : BlockPos.betweenClosed(at(-2, floor, -2), at(2, floor + 3, 2))) {
                BlockPos from = pos.subtract(middle);
                boolean wall = Math.abs(from.getX()) == 2 || Math.abs(from.getZ()) == 2 || from.getY() == floor;
                level.setBlock(pos, wall ? walls : inside, PLACE);
            }
            return assemble(at(0, floor, 0));
        }

        ShipRecord assemble(BlockPos start) {
            ShipAssembly.Result result = ShipAssembly.assemble(host, start);
            helper.assertTrue(result.ok(), "assembled: " + result.error());
            return result.ship();
        }

        void tick(int count, Entity... entities) {
            for (int t = 0; t < count; t++) {
                for (Entity entity : entities) {
                    level.tickNonPassenger(entity);
                }
                host.tick();
            }
        }

        Pig pig(Vec3 at) {
            Pig pig = EntityTypes.PIG.create(level, EntitySpawnReason.COMMAND);
            pig.setPos(at);
            pig.setOldPosAndRot();
            pig.removeFreeWill();
            level.addFreshEntity(pig);
            return pig;
        }

        void near(double is, double wanted, double tolerance, String what) {
            helper.assertTrue(Math.abs(is - wanted) <= tolerance, what + ": " + is + ", wanted " + wanted);
        }

        @Override
        public void close() {
            helper.assertTrue(host.failure() == null, "physics runs: " + host.failure());
            for (ShipRecord ship : List.copyOf(host.ships().all())) {
                host.remove(ship.id());
            }
            host.close();
            for (BlockPos pos : BlockPos.betweenClosed(at(-half - 1, -deep, -half - 1), at(half + 1, 8, half + 1))) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), PLACE);
            }
        }
    }

    @GameTest
    public void aBoatFloatsAndTheSeaClosesWhereItWas(GameTestHelper helper) {
        try (Pool pool = new Pool(helper)) {
            ShipRecord ship = pool.hull(-3, PLANKS, Blocks.AIR.defaultBlockState());
            for (BlockPos pos : BlockPos.betweenClosed(pool.at(-HALF, 1 - DEEP, -HALF), pool.at(HALF, 0, HALF))) {
                helper.assertTrue(pool.level.getFluidState(pos).isSource(), "the sea is whole at " + pos);
            }
            helper.assertTrue(pool.level.getBlockState(pool.at(0, 1, 0)).isAir(), "and nothing is above it");
            pool.tick(1200);
            // 25 blocks of floor and 48 of wall, 600 kg each, over 25 m².
            pool.near(ship.motion().y(), pool.surface() - 73 * 0.6 / 25, 0.02, "it floats as deep as it weighs");
            pool.near(ship.frame().toWorld(new Vec3(3, 0, 0)).y, ship.motion().y(), 0.01, "it is level");
            helper.assertTrue(ship.holds().size() == 1 && ship.holds().isDry(), "it is dry: " + ship.holds());
            pool.near(ship.afloat().surface(), pool.surface(), 1.0E-9, "it knows where the surface is");
            pool.near(ship.afloat().displaced(), 73 * 0.6, 0.5, "it displaces its weight");
        }
        helper.succeed();
    }

    /** The exit test of M2f, with {@code WaterPartsGameTests}' submarine: one boat, loaded and unloaded as it floats. */
    @GameTest
    public void aBoatCarriesItsLoadUntilItIsAllOnOneSide(GameTestHelper helper) {
        try (Pool pool = new Pool(helper, 9, 12)) {
            // 5 wide, 9 long and 4 high: 117 planks, 70.2 t, over 45 m².
            for (BlockPos pos : BlockPos.betweenClosed(pool.at(-2, -2, -4), pool.at(2, 1, 4))) {
                BlockPos from = pos.subtract(pool.middle);
                boolean wall = Math.abs(from.getX()) == 2 || Math.abs(from.getZ()) == 4 || from.getY() == -2;
                pool.level.setBlock(pos, wall ? PLANKS : Blocks.AIR.defaultBlockState(), PLACE);
            }
            ShipRecord ship = pool.assemble(pool.at(0, -2, 0));
            pool.tick(1000);
            pool.near(up(ship), 1, 1.0E-4, "it floats level");
            pool.near(ship.motion().y(), pool.surface() - 70.2 / 45, 0.02, "as deep as it weighs");

            // 21 blocks of stone, 52.5 t, all over its floor.
            BlockPos hold = ship.anchor();
            for (int i = 0; i < 21; i++) {
                stone(pool, hold.offset(i / 7 - 1, 1, i % 7 - 3), true);
            }
            pool.tick(1000);
            pool.near(up(ship), 1, 1.0E-4, "loaded, it is still level");
            pool.near(ship.motion().y(), pool.surface() - 122.7 / 45, 0.02, "and deeper for its load");
            helper.assertTrue(ship.holds().isDry(), "and dry");
            for (int i = 0; i < 21; i++) {
                stone(pool, hold.offset(i / 7 - 1, 1, i % 7 - 3), false);
            }

            // Four of them on one side make it lean.
            for (int i = 0; i < 4; i++) {
                stone(pool, hold.offset(-1, 1, i - 2), true);
            }
            pool.tick(1000);
            double lean = Math.toDegrees(Math.acos(up(ship)));
            helper.assertTrue(lean > 8 && lean < 25 && ship.holds().isDry(), "it leans, and is dry: " + lean);
            // And all of them there turn it over.
            for (int i = 0; i < 21; i++) {
                stone(pool, hold.offset(-1, 1 + i / 7, i % 7 - 3), true);
            }
            pool.tick(1000);
            helper.assertTrue(up(ship) < 0 && ship.afloat().aboard() > 10, "it turned over: " + up(ship) + ", "
                    + ship.afloat());
        }
        helper.succeed();
    }

    private static void stone(Pool pool, BlockPos pos, boolean there) {
        pool.level.setBlock(pos, (there ? Blocks.STONE_BRICKS : Blocks.AIR).defaultBlockState(), PLACE);
    }

    /** How much of {@code ship}'s up is up in the world. */
    private static double up(ShipRecord ship) {
        return ship.frame().turnToWorld(new Vec3(0, 1, 0)).y;
    }

    @GameTest
    public void aHoleSinksAShipWithAStoneFloor(GameTestHelper helper) {
        try (Pool pool = new Pool(helper)) {
            // 81 blocks of stone bricks and 160 of planks weigh more than the water they displace, but not the hull.
            for (BlockPos pos : BlockPos.betweenClosed(pool.at(-4, -4, -4), pool.at(4, 1, 4))) {
                BlockPos from = pos.subtract(pool.middle);
                boolean wall = Math.abs(from.getX()) == 4 || Math.abs(from.getZ()) == 4;
                pool.level.setBlock(pos, from.getY() == -4 ? Blocks.STONE_BRICKS.defaultBlockState() : wall ? PLANKS
                        : Blocks.AIR.defaultBlockState(), PLACE);
            }
            ShipRecord ship = pool.assemble(pool.at(0, -4, 0));
            pool.tick(800);
            double floats = ship.motion().y();
            pool.near(floats, pool.surface() - (81 * 2.5 + 160 * 0.6) / 81, 0.1, "it floats");
            helper.assertTrue(ship.holds().isDry(), "it is dry");
            BlockPos hull = ship.anchor().offset(4, 1, 0);
            helper.assertTrue(pool.level.getBlockState(hull).is(Blocks.OAK_PLANKS), "there is a wall: "
                    + pool.level.getBlockState(hull));
            pool.level.setBlock(hull, Blocks.AIR.defaultBlockState(), PLACE);
            pool.tick(20);
            double first = ship.afloat().aboard();
            helper.assertTrue(first > 1 && first < 20, "water runs in: " + first);
            pool.tick(2000); // 245 m³ at about 3 m³/s
            helper.assertTrue(ship.motion().y() < floats - 0.5, "it went down: " + ship.motion().y());
            helper.assertTrue(ship.afloat().aboard() > 200, "it is full: " + ship.afloat());
            pool.near(ship.motion().y(), pool.at(0, 1 - DEEP, 0).getY(), 0.1, "it lies on the ground");
        }
        helper.succeed();
    }

    @GameTest
    public void waterGoesAlongWithTheShipThatHoldsIt(GameTestHelper helper) {
        try (Pool pool = new Pool(helper)) {
            // Built in the sea and never pumped out: it starts flooded, up to where the sea stands.
            ShipRecord flooded = pool.hull(-3, PLANKS, WATER);
            pool.tick(2);
            helper.assertTrue(flooded.afloat().aboard() > 25, "it is flooded: " + flooded.afloat());
            pool.host.remove(flooded.id());

            // A pond on land, with stairs that have water in them: no water stays behind.
            ShipRecord pond;
            for (BlockPos pos : BlockPos.betweenClosed(pool.at(-2, 3, -2), pool.at(2, 5, 2))) {
                BlockPos from = pos.subtract(pool.middle);
                boolean wall = Math.abs(from.getX()) == 2 || Math.abs(from.getZ()) == 2 || from.getY() == 3;
                pool.level.setBlock(pos, wall ? PLANKS : from.getY() == 4 ? WATER : Blocks.AIR.defaultBlockState(),
                        PLACE);
            }
            pool.set(1, 4, 1, Blocks.OAK_STAIRS.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true));
            pond = pool.assemble(pool.at(0, 3, 0));
            for (BlockPos pos : BlockPos.betweenClosed(pool.at(-3, 1, -3), pool.at(3, 6, 3))) {
                helper.assertTrue(pool.level.getBlockState(pos).isAir(), "nothing stays behind at " + pos);
            }
            BlockState stairs = pool.level.getBlockState(pond.anchor().offset(1, 1, 1));
            helper.assertTrue(stairs.is(Blocks.OAK_STAIRS) && stairs.getFluidState().isEmpty(), "dried: " + stairs);
            pool.tick(2);
            pool.near(pond.afloat().aboard(), 8 * 8 / 9.0 + 0.25, 0.26, "the pond is aboard");

            // Saved and loaded, it is all there again.
            double before = pond.afloat().aboard();
            var saved = Ships.CODEC.encodeStart(JsonOps.INSTANCE, pool.host.ships()).getOrThrow();
            Ships again = Ships.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
            try (ShipHost host = ShipHost.reloadForTest(pool.level, again)) {
                host.tick();
                host.tick();
                ShipRecord loaded = again.get(pond.id());
                pool.near(loaded.afloat().aboard(), before, 0.01, "loaded with its water");
                var twice = Ships.CODEC.encodeStart(JsonOps.INSTANCE, again).getOrThrow();
                helper.assertTrue(twice.toString().contains("water"), "and saved again: " + twice);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void whoIsInAHoldFeelsTheShipsWaterOnly(GameTestHelper helper) {
        try (Pool pool = new Pool(helper)) {
            ShipRecord ship = pool.hull(-3, PLANKS, Blocks.AIR.defaultBlockState());
            pool.tick(600);
            // Its floor is about 1.7 below the surface.
            Vec3 inside = ship.frame().toWorld(new Vec3(0.5, 1, 0.5));
            helper.assertTrue(pool.level.getFluidState(BlockPos.containing(inside)).is(FluidTags.WATER),
                    "the world has water there");
            Pig pig = pool.pig(inside);
            pool.tick(20, pig);
            helper.assertTrue(HoldWater.inHold(pig) && !pig.isInWater() && !pig.isUnderWater(), "it is dry");
            helper.assertTrue(Riding.ship(pig) == ship.id() && Riding.of(pig).standing(), "it stands aboard");
            pig.igniteForSeconds(5);
            pool.tick(5, pig);
            helper.assertTrue(pig.isOnFire(), "the sea doesn't put it out");
            pig.clearFire();

            // Beside the hull it is in the sea.
            Pig other = pool.pig(new Vec3(pool.middle.getX() + 5.5, pool.surface() - 1, pool.middle.getZ() + 0.5));
            pool.tick(2, other);
            helper.assertTrue(!HoldWater.inHold(other) && other.isInWater(), "the sea is wet");
            other.discard();

            // Lifted out of the sea with 13.5 m³ in it, 1.5 deep, it swims aboard and goes where the ship goes.
            pool.host.remove(ship.id());
            pig.discard();
            ShipRecord flooded = pool.hull(2, PLANKS, Blocks.AIR.defaultBlockState());
            pool.host.setWater(flooded.id(), new double[] {0.5, 1.5, 0.5, 13.5});
            pool.tick(2);
            Pig swimmer = pool.pig(flooded.frame().toWorld(new Vec3(0.5, 1.6, 0.5)));
            pool.tick(5, swimmer);
            helper.assertTrue(HoldWater.inHold(swimmer) && swimmer.isInWater(), "it is in the ship's water");
            pool.near(swimmer.getFluidHeight(FluidTags.WATER), 2.5 - flooded.frame().toShip(swimmer.position()).y, 0.1,
                    "as deep as it is");
            helper.assertTrue(Riding.ship(swimmer) == flooded.id(), "it is aboard");
            ShipMotion m = flooded.motion();
            pool.host.setMotion(flooded.id(), new ShipMotion(m.x() + 100, m.y() + 40, m.z(), m.qx(), m.qy(), m.qz(),
                    m.qw(), 0, 0, 0, 0, 0, 0));
            pool.tick(5, swimmer);
            Vec3 place = flooded.frame().toShip(swimmer.position());
            helper.assertTrue(swimmer.isInWater() && place.distanceTo(new Vec3(0.5, 2, 0.5)) < 1.5,
                    "it swims where the ship is: " + place);
            swimmer.discard();
        }
        helper.succeed();
    }

    @GameTest
    public void aShipKnowsHowDeepItIs(GameTestHelper helper) {
        try (Pool pool = new Pool(helper)) {
            // A lump of iron on the ground of a pool that goes on for three sections above it.
            for (BlockPos pos : BlockPos.betweenClosed(pool.at(-HALF - 1, 1, -HALF - 1), pool.at(HALF + 1, 40, HALF + 1))) {
                BlockPos from = pos.subtract(pool.middle);
                boolean inside = Math.abs(from.getX()) <= HALF && Math.abs(from.getZ()) <= HALF;
                pool.level.setBlock(pos, inside ? WATER : Blocks.GLASS.defaultBlockState(), PLACE);
            }
            pool.set(0, 2 - DEEP, 0, Blocks.IRON_BLOCK.defaultBlockState());
            ShipRecord ship = pool.assemble(pool.at(0, 2 - DEEP, 0));
            pool.tick(5);
            pool.near(ship.afloat().surface(), pool.surface() + 40, 1.0E-9, "its depth");
            for (BlockPos pos : BlockPos.betweenClosed(pool.at(-HALF - 1, 1, -HALF - 1), pool.at(HALF + 1, 40, HALF + 1))) {
                pool.level.setBlock(pos, Blocks.AIR.defaultBlockState(), PLACE);
            }
            pool.tick(5);
            pool.near(ship.afloat().surface(), pool.surface(), 1.0E-9, "and again when the water has fallen");
        }
        helper.succeed();
    }

    @GameTest
    public void whoSeesAShipIsToldOfTheWaterInIt(GameTestHelper helper) {
        try (Pool pool = new Pool(helper)) {
            ShipRecord ship = pool.hull(-1, PLANKS, Blocks.AIR.defaultBlockState());
            Vec3 near = Vec3.atCenterOf(pool.at(0, 6, 5));
            ShipSyncGameTests.Viewer viewer = new ShipSyncGameTests.Viewer(pool.level, near);
            pool.viewers.add(viewer);
            pool.tick(20);
            List<ShipPayloads.Holds> hulls = viewer.received(ShipPayloads.Holds.class);
            helper.assertTrue(hulls.size() == 1 && viewer.received(ShipPayloads.Levels.class).isEmpty(),
                    "the hull, once, and no levels, as it is dry: " + hulls);
            ShipHolds holds = hulls.getFirst().unpack();
            helper.assertTrue(holds.isDry() && holds.hull() == ship.holds().hull()
                    && Arrays.equals(holds.boxes(), ship.holds().boxes()), "just as the server has it: " + holds);

            // A hole makes it another hull, and water comes in through it.
            pool.level.setBlock(ship.anchor().offset(2, 1, 0), Blocks.AIR.defaultBlockState(), PLACE);
            pool.tick(100);
            hulls = viewer.received(ShipPayloads.Holds.class);
            helper.assertTrue(hulls.size() == 2 && hulls.getLast().hull() == ship.holds().hull(), "the new hull");
            List<ShipPayloads.Levels> levels = viewer.received(ShipPayloads.Levels.class);
            helper.assertTrue(levels.size() > 20 && levels.size() <= 50, "every other tick: " + levels.size());
            double told = ShipPayloads.Levels.unpack(levels.getLast().levels())[0];
            pool.near(told, ship.holds().level(0), 0.05, "how high it stands");

            // Whoever comes later is told all at once; and nobody is told anything while it is at rest.
            ShipSyncGameTests.Viewer late = new ShipSyncGameTests.Viewer(pool.level, near);
            pool.viewers.add(late);
            pool.tick(20);
            helper.assertTrue(!late.received(ShipPayloads.Holds.class).getFirst().unpack().isDry(), "told at once");
            pool.near(ShipPayloads.Levels.unpack(late.received(ShipPayloads.Levels.class).getLast().levels())[0],
                    ship.holds().level(0), 0.05, "and from then on");
            pool.tick(1500);
            int before = viewer.received.size();
            pool.tick(40);
            helper.assertTrue(viewer.received.size() == before, "at rest, there is nothing to tell: "
                    + viewer.received.subList(before, viewer.received.size()));
        }
        helper.succeed();
    }

    @GameTest
    public void theShipCoreNeedsNoWater(GameTestHelper helper) {
        // Flying dry, a ship has no hull worked out at all.
        try (Pool pool = new Pool(helper)) {
            pool.set(0, 6, 0, WorldEngineBlocks.shipCore().defaultBlockState());
            ShipRecord ship = pool.assemble(pool.at(0, 6, 0));
            pool.tick(1);
            helper.assertTrue(ship.holds().hull() == 0 && !ship.afloat().inWater(), "it is dry: " + ship.afloat());
        }
        helper.succeed();
    }
}
