package io.github.chabelabela.worldengine.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.nativebridge.ShipMass;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.ShipState;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.BlockMatter;
import io.github.chabelabela.worldengine.ship.ShipAssembly;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.Ships;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * Ships in a real server (M2b). Each test makes its own {@link ShipHost} for the flat GameTest level, with its own
 * plots and physics on the server thread, and ticks it itself.
 *
 * <p>While a test runs, its 8x8x8 area is closed in by a shell of blocks one block outside it, so what a test builds
 * to be assembled stays a block clear of the area's edges: x and z 1 to 6, y 0 to 6.
 */
public class ShipGameTests {
    /** Each test's plots, apart from every other test's. */
    private static final AtomicInteger PLOTS = new AtomicInteger(100_000);

    private static ShipHost host(GameTestHelper helper) {
        return ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16));
    }

    private static void set(GameTestHelper helper, int x, int y, int z, BlockState state) {
        helper.getLevel().setBlock(helper.absolutePos(new BlockPos(x, y, z)), state, Block.UPDATE_ALL);
    }

    /** A 3x3 floor of planks at relative height {@code y}, with a Ship Core on its middle. Returns the core. */
    private static BlockPos raft(GameTestHelper helper, int y) {
        for (int x = 1; x <= 3; x++) {
            for (int z = 1; z <= 3; z++) {
                set(helper, x, y, z, Blocks.OAK_PLANKS.defaultBlockState());
            }
        }
        set(helper, 2, y + 1, 2, WorldEngineBlocks.shipCore().defaultBlockState());
        return helper.absolutePos(new BlockPos(2, y + 1, 2));
    }

    @GameTest
    public void assemblyMovesTheStructureIntoItsPlot(GameTestHelper helper) {
        try (ShipHost host = host(helper)) {
            BlockPos core = raft(helper, 4);
            ShipAssembly.Result result = ShipAssembly.assemble(host, core);
            helper.assertTrue(result.ok(), "assembled: " + result.error());
            ShipRecord ship = result.ship();
            helper.assertTrue(ship.blockCount() == 10, "10 blocks, got " + ship.blockCount());
            ServerLevel level = helper.getLevel();
            helper.assertTrue(level.getBlockState(core).isAir(), "the core left its place");
            helper.assertTrue(level.getBlockState(core.below()).isAir(), "the raft left its place");
            BlockPos anchor = ship.anchor();
            helper.assertTrue(level.getBlockState(anchor).is(WorldEngineBlocks.shipCore()), "the core is in the plot");
            helper.assertTrue(level.getBlockState(anchor.offset(-1, -1, -1)).is(Blocks.OAK_PLANKS),
                    "the raft is in the plot");
            ShipMotion m = ship.motion();
            helper.assertTrue(m.x() == core.getX() && m.y() == core.getY() && m.z() == core.getZ(),
                    "the ship's origin is where the core was: " + m);
            host.tick();
            ShipMass mass = ship.mass();
            // Nine planks (600 kg/m³) and the core (no rule: 1,000 kg/m³).
            helper.assertTrue(mass != null && Math.abs(mass.mass() - 6_400) < 1e-6, "6,400 kg, got " + mass);
            helper.assertTrue(Math.abs(mass.cx() - 0.5) < 1e-9 && Math.abs(mass.cz() - 0.5) < 1e-9,
                    "centred over the core, got " + mass);
            helper.assertTrue(host.failure() == null, "physics runs: " + host.failure());
        }
        helper.succeed();
    }

    @GameTest
    public void assemblyLeavesTheGroundBehind(GameTestHelper helper) {
        try (ShipHost host = host(helper)) {
            for (int x = 0; x <= 4; x++) {
                for (int z = 0; z <= 4; z++) {
                    set(helper, x, 3, z, Blocks.DIRT.defaultBlockState());
                }
            }
            BlockPos core = raft(helper, 4);
            ShipAssembly.Result result = ShipAssembly.assemble(host, core);
            helper.assertTrue(result.ok() && result.ship().blockCount() == 10,
                    "the raft and core, not the dirt: " + (result.ok() ? result.ship().blockCount() : result.error()));
            BlockPos dirt = helper.absolutePos(new BlockPos(2, 3, 2));
            helper.assertTrue(helper.getLevel().getBlockState(dirt).is(Blocks.DIRT), "the dirt stays");
            helper.assertTrue(host.failure() == null, "physics runs: " + host.failure());
        }
        helper.succeed();
    }

    @GameTest
    public void aShipFallsOntoTheGroundAndComesToRest(GameTestHelper helper) {
        ShipHost host = host(helper);
        for (int x = 0; x <= 4; x++) {
            for (int z = 0; z <= 4; z++) {
                set(helper, x, 0, z, Blocks.STONE.defaultBlockState());
            }
        }
        BlockPos core = raft(helper, 5);
        ShipAssembly.Result result = ShipAssembly.assemble(host, core);
        helper.assertTrue(result.ok(), "assembled: " + result.error());
        int id = result.ship().id();
        for (int t = 0; t < 200; t++) {
            host.tick();
        }
        ShipState state = host.latest(id);
        // The raft lands on the stone (its top at y = 1), so the core sits at y = 2.
        double expected = helper.absolutePos(new BlockPos(0, 2, 0)).getY();
        helper.assertTrue(state != null && Math.abs(state.motion().y() - expected) < 0.01,
                "rests at y = " + expected + ", got " + state);
        helper.assertTrue(state.sleeping(), "asleep: " + state);
        helper.assertTrue(Math.abs(result.ship().motion().y() - expected) < 0.01, "the record follows");
        helper.assertTrue(host.sectionCount() > 0, "terrain was fed");
        // Vanilla reports block changes only in ticking chunks: the ship's own ticket makes the chunks it needs
        // ticking from the next server tick.
        helper.runAfterDelay(3, () -> {
            try {
                for (int x = 0; x <= 4; x++) {
                    for (int z = 0; z <= 4; z++) {
                        set(helper, x, 0, z, Blocks.AIR.defaultBlockState());
                    }
                }
                for (int t = 0; t < 40; t++) {
                    host.tick();
                }
                ShipState fallen = host.latest(id);
                // It falls at least to the test area's shell, a block below the stone.
                helper.assertTrue(fallen != null && fallen.motion().y() < expected - 0.9,
                        "it falls once the ground is gone: " + fallen);
                helper.assertTrue(host.failure() == null, "physics runs: " + host.failure());
            } finally {
                host.close();
            }
            helper.succeed();
        });
    }

    @GameTest
    public void savedShipsComeBack(GameTestHelper helper) {
        BlockPos core;
        Ships saved;
        ShipRecord ship;
        try (ShipHost host = host(helper)) {
            core = raft(helper, 4);
            ShipAssembly.Result result = ShipAssembly.assemble(host, core);
            helper.assertTrue(result.ok(), "assembled: " + result.error());
            ship = result.ship();
            host.tick();
            helper.assertTrue(host.failure() == null, "physics runs: " + host.failure());
            saved = host.ships();
        }
        // The registry survives a save: through NBT and back.
        DynamicOps<Tag> ops = NbtOps.INSTANCE;
        Tag tag = Ships.CODEC.encodeStart(ops, saved).getOrThrow();
        Ships loaded = Ships.CODEC.parse(ops, tag).getOrThrow();
        ShipRecord back = loaded.get(ship.id());
        helper.assertTrue(back != null && back.plot() == ship.plot() && back.blockCount() == 10
                && back.motion().equals(ship.motion()), "the ship is saved: " + tag);
        // A new host, as after a restart, rebuilds it from its plot.
        try (ShipHost restarted = ShipHost.reloadForTest(helper.getLevel(), loaded)) {
            restarted.tick();
            restarted.tick();
            ShipState state = restarted.latest(ship.id());
            helper.assertTrue(state != null, "the ship is back in the physics world");
            helper.assertTrue(back.mass() != null && Math.abs(back.mass().mass() - 6_400) < 1e-6,
                    "built from its plot: " + back.mass());
            helper.assertTrue(restarted.failure() == null, "physics runs: " + restarted.failure());
        }
        helper.succeed();
    }

    @GameTest
    public void aSavedShipsGroundIsLoadedBeforeItMoves(GameTestHelper helper) {
        Ships saved;
        ShipRecord ship;
        try (ShipHost host = host(helper)) {
            ShipAssembly.Result result = ShipAssembly.assemble(host, raft(helper, 4));
            helper.assertTrue(result.ok(), "assembled: " + result.error());
            ship = result.ship();
            saved = host.ships();
        }
        // As if it had been saved far from here, where nothing is loaded.
        double x = ship.motion().x() + 4_000;
        JsonElement json = Ships.CODEC.encodeStart(JsonOps.INSTANCE, saved).getOrThrow();
        json.getAsJsonObject().getAsJsonArray("ships").get(0).getAsJsonObject().getAsJsonArray("motion")
                .set(0, new JsonPrimitive(x));
        Ships loaded = Ships.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        int cx = SectionPos.blockToSectionCoord(x);
        int cz = SectionPos.blockToSectionCoord(ship.motion().z());
        ServerLevel level = helper.getLevel();
        helper.assertTrue(level.getChunkSource().getChunkNow(cx, cz) == null, "not loaded yet");
        try (ShipHost restarted = ShipHost.reloadForTest(level, loaded)) {
            helper.assertTrue(level.getChunkSource().getChunkNow(cx, cz) != null, "its ground is loaded at once");
            restarted.tick();
            helper.assertTrue(restarted.sectionCount() > 0, "and in the physics world from the first step");
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 100_000) // chunks take their time, and a GameTest server's ticks don't
    public void theGroundAheadOfAFastShipIsLoaded(GameTestHelper helper) {
        ShipHost host = host(helper);
        ShipAssembly.Result result = ShipAssembly.assemble(host, raft(helper, 4));
        helper.assertTrue(result.ok(), "assembled: " + result.error());
        ShipMotion at = result.ship().motion();
        // Farther than all the tests together are long, and nearer than it flies in four seconds.
        int x = SectionPos.blockToSectionCoord(at.x());
        int z = SectionPos.blockToSectionCoord(at.z() - 350);
        ServerChunkCache chunks = helper.getLevel().getChunkSource();
        helper.assertTrue(chunks.getChunkNow(x, z) == null, "nothing else loads the ground there");
        // High up, where it hits nothing.
        ShipMotion fast = new ShipMotion(at.x(), at.y() + 60, at.z(), at.qx(), at.qy(), at.qz(), at.qw(), 0, 0, -100, 0, 0,
                0);
        helper.startSequence()
                .thenWaitUntil(() -> {
                    host.setMotion(result.ship().id(), fast); // on its way, but still here however long this takes
                    host.tick();
                    helper.assertTrue(chunks.getChunkNow(x, z) != null, "the ground ahead is loaded");
                })
                .thenExecute(host::close)
                .thenSucceed();
    }

    @GameTest
    public void blockEntitiesTravelWithTheShip(GameTestHelper helper) {
        try (ShipHost host = host(helper)) {
            BlockPos core = raft(helper, 4);
            BlockPos chest = helper.absolutePos(new BlockPos(1, 5, 1));
            helper.getLevel().setBlock(chest, Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
            ((Container) helper.getLevel().getBlockEntity(chest)).setItem(0, new ItemStack(Items.DIAMOND, 3));
            ShipAssembly.Result result = ShipAssembly.assemble(host, core);
            helper.assertTrue(result.ok(), "assembled: " + result.error());
            ShipRecord ship = result.ship();
            helper.assertTrue(ship.blockCount() == 11, "11 blocks, got " + ship.blockCount());
            ServerLevel level = helper.getLevel();
            helper.assertTrue(level.getBlockState(chest).isAir(), "the chest left its place");
            BlockPos copy = ship.anchor().offset(-1, 0, -1);
            helper.assertTrue(level.getBlockState(copy).is(Blocks.CHEST), "the chest is in the plot");
            helper.assertTrue(level.getBlockEntity(copy) instanceof Container inside
                    && inside.getItem(0).is(Items.DIAMOND) && inside.getItem(0).getCount() == 3,
                    "its diamonds came along: " + level.getBlockEntity(copy));
            helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(core).inflate(4)).isEmpty(),
                    "nothing spilled");
            host.tick();
            helper.assertTrue(host.failure() == null, "physics runs: " + host.failure());
        }
        helper.succeed();
    }

    @GameTest
    public void removingAShipClearsItsPlot(GameTestHelper helper) {
        try (ShipHost host = host(helper)) {
            ShipAssembly.Result result = ShipAssembly.assemble(host, raft(helper, 4));
            helper.assertTrue(result.ok(), "assembled: " + result.error());
            ShipRecord ship = result.ship();
            host.tick();
            helper.assertTrue(host.remove(ship.id()), "removed");
            helper.assertTrue(!host.remove(ship.id()), "only once");
            helper.assertTrue(helper.getLevel().getBlockState(ship.anchor()).isAir(), "the plot is clear");
            host.tick();
            host.tick();
            helper.assertTrue(host.latest(ship.id()) == null, "gone from the physics world");
            helper.assertTrue(host.failure() == null, "physics runs: " + host.failure());
        }
        helper.succeed();
    }

    @GameTest
    public void gravityComesFromThePlanetBelow(GameTestHelper helper) {
        double sea = LevelShape.SEA_LEVEL;
        int n = Planets.HOME.cells();
        helper.assertTrue(Math.abs(ShipHost.gravityAt(0.5, sea, 0.5) - 9.81) < 1e-9, "home, at sea level");
        helper.assertTrue(ShipHost.gravityAt(0.5, sea + 1_500, 0.5) < 7.6, "less, high up");
        double moonX = Planets.MOON.centreX() + 0.5;
        double moonZ = Planets.MOON.centreZ() + 0.5;
        helper.assertTrue(Math.abs(ShipHost.gravityAt(moonX, sea, moonZ) - 1.62) < 1e-9, "the moon");
        // E3's east band copies E0: still the home planet.
        double band = Planets.HOME.layout().faceOriginX(PlanetFace.E3) + n + 10.5;
        helper.assertTrue(Math.abs(ShipHost.gravityAt(band, sea, 300.5) - 9.81) < 1e-9, "a seam band");
        helper.assertTrue(ShipHost.gravityAt(70_000.5, sea, 0.5) == 0, "empty space");
        helper.succeed();
    }

    @GameTest
    public void massesComeFromTheDensityTable(GameTestHelper helper) {
        helper.assertTrue(BlockMatter.mass(Blocks.STONE.defaultBlockState(), 1) == 2_500, "stone is rock");
        helper.assertTrue(BlockMatter.mass(Blocks.OAK_PLANKS.defaultBlockState(), 1) == 600, "planks are wood");
        helper.assertTrue(BlockMatter.mass(Blocks.GOLD_BLOCK.defaultBlockState(), 1) == 19_300, "gold is gold");
        helper.assertTrue(BlockMatter.mass(Blocks.OAK_SLAB.defaultBlockState(), 0.5) == 300, "a slab weighs half");
        helper.assertTrue(BlockMatter.mass(Blocks.TORCH.defaultBlockState(), 0) == 10, "a torch weighs a little");
        helper.assertTrue(ShipAssembly.isShipBlock(Blocks.OAK_PLANKS.defaultBlockState()), "planks go in ships");
        helper.assertTrue(!ShipAssembly.isShipBlock(Blocks.GRASS_BLOCK.defaultBlockState()), "grass stays put");
        helper.assertTrue(!ShipAssembly.isShipBlock(Blocks.WATER.defaultBlockState()), "water stays put");
        helper.succeed();
    }
}
