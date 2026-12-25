package io.github.chabelabela.worldengine.level;

import io.github.chabelabela.worldengine.far.FarTile;
import io.github.chabelabela.worldengine.far.FarTile.Look;
import io.github.chabelabela.worldengine.far.TileKey;
import io.github.chabelabela.worldengine.gametest.UniverseGameTests;
import io.github.chabelabela.worldengine.level.ChunkLooks.Cell;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.planet.SeamBand;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/** What chunks look like from above, and keeping it (M4e). In this package, as none of that is for others. */
public class RealGroundGameTests {
    private static final int Y = LevelShape.surfaceY(10);

    /** A chunk with an oak in the north-west, a roof in the north-east, a pond south-west of it, and snow. */
    private static LevelChunk scene(GameTestHelper helper, int chunkX) {
        ServerLevel level = helper.getLevel();
        BlockPos corner = new BlockPos(chunkX << 4, Y, 3_000 << 4);
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                boolean pond = x < 8 && z >= 8;
                set(level, corner.offset(x, 0, z), pond ? Blocks.WATER : Blocks.GRASS_BLOCK);
                set(level, corner.offset(x, -1, z), pond ? Blocks.WATER : Blocks.DIRT);
                set(level, corner.offset(x, -2, z), Blocks.SAND);
                if (x >= 8 && z >= 8) {
                    set(level, corner.offset(x, 1, z), Blocks.SNOW);
                } else if (z < 8 && x >= 8) {
                    set(level, corner.offset(x, 6, z), Blocks.OAK_PLANKS);
                } else if (z < 8 && Math.abs(x - 3) < 3 && Math.abs(z - 3) < 3) {
                    set(level, corner.offset(x, 5, z), Blocks.OAK_LEAVES);
                    if (x != 3 || z != 3) {
                        set(level, corner.offset(x, 4, z), Blocks.OAK_LEAVES);
                    }
                }
            }
        }
        for (int up = 1; up < 5; up++) {
            set(level, corner.offset(3, up, 3), Blocks.OAK_LOG);
        }
        return level.getChunk(chunkX, 3_000);
    }

    private static void set(ServerLevel level, BlockPos pos, Block block) {
        BlockState state = block.defaultBlockState();
        level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    private static void check(GameTestHelper helper, ChunkLooks looks, int level, int x, int z, Block top, int height,
            int hollow, int crown, int depth) {
        Cell cell = looks.cell(level, x, z);
        helper.assertTrue(cell.look().top().is(top) && cell.height() == height && cell.hollow() == hollow
                && cell.crown() == crown && cell.look().depth() == depth, "cell " + x + ", " + z + " of level " + level + ": " + cell);
    }

    @GameTest
    public void aChunkFromAbove(GameTestHelper helper) {
        ChunkLooks looks = ChunkLooks.of(scene(helper, 3_000));
        check(helper, looks, 0, 7, 0, Blocks.GRASS_BLOCK, 10, 0, 0, 0);
        // Two blocks of leaves with three of air under them, and one on the trunk.
        check(helper, looks, 0, 1, 1, Blocks.OAK_LEAVES, 15, 5, 2, 100);
        helper.assertTrue(looks.cell(0, 1, 1).look().bed().is(Blocks.GRASS_BLOCK), "grass under the leaves");
        check(helper, looks, 0, 3, 3, Blocks.OAK_LEAVES, 15, 1, 1, 100);
        helper.assertTrue(looks.cell(0, 3, 3).look().bed().is(Blocks.OAK_LOG), "the trunk under the leaves");
        check(helper, looks, 0, 12, 4, Blocks.OAK_PLANKS, 16, 0, 0, 0);
        check(helper, looks, 0, 4, 12, Blocks.WATER, 10, 0, 0, 2);
        helper.assertTrue(looks.cell(0, 4, 12).look().bed().is(Blocks.SAND), "sand under the water");
        check(helper, looks, 0, 12, 12, Blocks.SNOW_BLOCK, 10, 0, 0, 0);
        // Of two by two the south-east one.
        check(helper, looks, 1, 0, 0, Blocks.OAK_LEAVES, 15, 5, 2, 100);
        check(helper, looks, 1, 3, 3, Blocks.GRASS_BLOCK, 10, 0, 0, 0);
        // 25 leaves in the 64 columns of the squares that have some, five blocks over the ground. In steps of half a cell.
        check(helper, looks, 2, 0, 0, Blocks.OAK_LEAVES, 12, 0, 0, 40);
        check(helper, looks, 3, 0, 0, Blocks.OAK_LEAVES, 12, 0, 0, 40);
        helper.assertTrue(looks.cell(3, 0, 0).look().bed().is(Blocks.GRASS_BLOCK), "grass between the leaves");
        check(helper, looks, 3, 1, 0, Blocks.OAK_PLANKS, 16, 0, 0, 0);
        check(helper, looks, 3, 0, 1, Blocks.WATER, 12, 0, 0, 2);
        check(helper, looks, 3, 1, 1, Blocks.SNOW_BLOCK, 12, 0, 0, 0);
        helper.succeed();
    }

    /** What is in a band is put where it is on the face the band is a copy of. */
    @GameTest
    public void aBandsChunkIsTheTwins(GameTestHelper helper) {
        ChunkLooks looks = ChunkLooks.of(scene(helper, 3_002));
        for (SeamBand band : PlanetTerrain.bands().all()) {
            int minX = band.minX() + 32;
            int minZ = band.minZ() + 48;
            ChunkLooks twin = looks.onTwin(band, minX, minZ);
            for (int i = 0; i < 256; i++) {
                int[] at = band.twinBlock(minX + i % 16, minZ + i / 16);
                helper.assertTrue(looks.cell(0, i % 16, i / 16).equals(twin.cell(0, at[0] & 15, at[1] & 15)),
                        "column " + i + " in " + band);
            }
            int[] tree = band.twinBlock(minX + 3, minZ + 3);
            for (int level = 2; level < 4; level++) {
                helper.assertTrue(looks.cell(level, 0, 0).equals(twin.cell(level, (tree[0] & 15) >> level,
                        (tree[1] & 15) >> level)), "the tree at level " + level + " in " + band);
            }
        }
        helper.succeed();
    }

    /** The frame round a tile shows what the tiles beside it show, across the edges of faces too. */
    @GameTest
    public void framesAreWhereTheyAreSaidToBe(GameTestHelper helper) {
        UniverseGameTests.Universe universe = UniverseGameTests.universe(helper);
        FarTileMaker maker = new FarTileMaker((UniverseBiomeSource) universe.generator().getBiomeSource(),
                universe.seed());
        int beyond = 0;
        for (int body = 0; body < Planets.ALL.size(); body++) {
            int top = TileKey.top(Planets.ALL.get(body));
            for (int level = top; level >= 0; level -= 3) {
                int last = (1 << top - level) - 1;
                for (PlanetFace face : PlanetFace.values()) {
                    for (int[] at : new int[][] {{0, last / 2}, {last, last / 3}, {last / 3, 0}, {last / 2, last}}) {
                        TileKey key = new TileKey(body, face, level, at[0], at[1]);
                        FarTile tile = maker.make(key);
                        for (int i = 0; i < 64; i += 21) {
                            for (int[] cell : new int[][] {{-1, i}, {64, i}, {i, -1}, {i, 64}}) {
                                RealGround.Place place = RealGround.place(key, cell[0], cell[1]);
                                if (place == null) {
                                    continue;
                                }
                                beyond += place.tile().face() == face ? 0 : 1;
                                FarTile other = maker.make(place.tile());
                                int here = FarTile.index(cell[0], cell[1]);
                                int there = FarTile.index(place.x(), place.z());
                                helper.assertTrue(tile.heights()[here] == other.heights()[there]
                                        && tile.hollow()[here] == other.hollow()[there]
                                        && tile.crown()[here] == other.crown()[there], "cell " + cell[0] + ", "
                                        + cell[1] + " of " + key + " is " + place);
                            }
                        }
                    }
                }
            }
        }
        helper.assertTrue(beyond > 300, "over edges: " + beyond);
        helper.succeed();
    }

    /** Chunks are looked at in time even if the level doesn't hand them out any more, and at the latest when they go. */
    @GameTest(maxTicks = 100_000)
    public void aChunkOutOfReachIsLookedAt(GameTestHelper helper) throws IOException {
        ServerLevel level = helper.getLevel();
        // On home, far from what other tests do.
        ChunkPos pos = new ChunkPos(-300, 200);
        LevelChunk chunk = level.getChunk(pos.x(), pos.z());
        Path folder = Files.createTempDirectory("worldengine-far");
        RealGround real = new RealGround(folder, level.dimension(), level.registryAccess(), false, key -> { });
        ChunkWatch watch = new ChunkWatch(level, real);
        build(chunk, watch, 300, Blocks.GOLD_BLOCK);
        long start = level.getGameTime();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(level.getChunkSource().getChunkNow(pos.x(), pos.z()) == null
                        && level.getGameTime() > start + 100, "the chunk is out of reach"))
                .thenExecute(() -> {
                    helper.assertTrue(!shows(helper, real, 300, Blocks.GOLD_BLOCK), "nobody has looked yet");
                    watch.tick();
                    helper.assertTrue(shows(helper, real, 300, Blocks.GOLD_BLOCK), "looked at in time");
                    build(chunk, watch, 301, Blocks.IRON_BLOCK);
                    watch.tick();
                    helper.assertTrue(shows(helper, real, 300, Blocks.GOLD_BLOCK), "not at once");
                    watch.unloaded(chunk);
                    helper.assertTrue(shows(helper, real, 301, Blocks.IRON_BLOCK), "looked at when it goes");
                    real.close();
                    delete(folder);
                })
                .thenSucceed();
    }

    private static void build(LevelChunk chunk, ChunkWatch watch, int y, Block block) {
        chunk.setBlockState(chunk.getPos().getBlockAt(5, y, 6), block.defaultBlockState(), 0);
        watch.changed(chunk);
    }

    private static boolean shows(GameTestHelper helper, RealGround real, int y, Block block) {
        PlanetHit hit = Planets.at(-300 * 16 + 5, 200 * 16 + 6);
        TileKey key = new TileKey(0, hit.cell().face(), 0, hit.cell().x() / 64, hit.cell().z() / 64);
        FarTile tile = real.onto(key, grass(helper)).join();
        int index = FarTile.index(hit.cell().x() % 64, hit.cell().z() % 64);
        return tile.look(index).top().is(block) && LevelShape.surfaceY(tile.heights()[index]) == y;
    }

    private static void delete(Path folder) {
        try (Stream<Path> files = Files.walk(folder)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static FarTile grass(GameTestHelper helper) {
        Look look = new Look(Blocks.GRASS_BLOCK.defaultBlockState(), helper.getLevel().getBiome(BlockPos.ZERO));
        return new FarTile(List.of(look), new byte[FarTile.COLUMNS], new short[FarTile.COLUMNS],
                new byte[FarTile.COLUMNS], new byte[FarTile.COLUMNS]);
    }

    /** Tiles show the chunks that have been there, at all levels and in the frames of those beside them, for good. */
    @GameTest
    public void whatWasThereIsKept(GameTestHelper helper) throws IOException {
        ServerLevel level = helper.getLevel();
        ChunkLooks looks = ChunkLooks.of(scene(helper, 3_004));
        Path folder = Files.createTempDirectory("worldengine-far");
        List<TileKey> changed = Collections.synchronizedList(new ArrayList<>());
        PlanetSpec home = Planets.HOME;
        FarTile made = grass(helper);
        TileKey corner = new TileKey(0, PlanetFace.E1, 0, 0, 0);
        try (RealGround real = new RealGround(folder, level.dimension(), level.registryAccess(), false, changed::add)) {
            helper.assertTrue(real.onto(corner, made).join() == made, "nothing has been there");
            real.put(home, PlanetFace.E1, 0, 0, looks);
            real.put(home, PlanetFace.E1, 1, 1, looks);
            real.put(home, PlanetFace.E1, 2, 2, looks);
            real.onto(corner, made).join();
            helper.assertTrue(changed.contains(corner) && changed.contains(new TileKey(0, PlanetFace.E0, 0, 255, 0)),
                    "it and the one across the edge have changed: " + changed);
            for (int coarse = 1; coarse <= TileKey.top(home); coarse++) {
                // These are still being read, and change when they have been.
                real.onto(new TileKey(0, PlanetFace.E1, coarse, 0, 0), made).join();
            }
            changed.clear();
            real.put(home, PlanetFace.E1, 0, 0, looks);
            helper.assertTrue(changed.isEmpty(), "nothing new: " + changed);
        }
        try (RealGround real = new RealGround(folder, level.dimension(), level.registryAccess(), false, changed::add)) {
            FarTile fine = real.onto(corner, made).join();
            for (int i = 0; i < 256; i++) {
                Cell cell = looks.cell(0, i % 16, i / 16);
                int index = FarTile.index(i % 16, i / 16);
                helper.assertTrue(fine.look(index).equals(cell.look()) && fine.heights()[index] == cell.height()
                        && (fine.hollow()[index] & 0xFF) == cell.hollow()
                        && (fine.crown()[index] & 0xFF) == cell.crown(), "column " + i);
            }
            helper.assertTrue(fine.heights()[FarTile.index(20, 0)] == 0, "nobody was there");
            FarTile beside = real.onto(new TileKey(0, PlanetFace.E0, 0, 255, 0), made).join();
            helper.assertTrue(beside.heights()[FarTile.index(64, 12)] == 10
                    && beside.look(FarTile.index(64, 12)).top().is(Blocks.WATER), "seen across the edge");
            Cell whole = looks.cell(4, 0, 0);
            for (int[] at : new int[][] {{4, 0}, {4, 1}, {4, 2}, {5, 0}, {6, 0}, {8, 0}}) {
                // Level 8 has cells of 16 chunks, whose middle is chunk 8.
                FarTile coarse = real.onto(new TileKey(0, PlanetFace.E1, at[0], 0, 0), made).join();
                boolean there = coarse.look(FarTile.index(at[1], at[1])).equals(whole.look());
                helper.assertTrue(there == (at[0] < 8), "level " + at[0] + ", cell " + at[1]);
            }
            helper.assertTrue(real.onto(new TileKey(0, PlanetFace.E1, 0, 1, 0), made).join()
                    .heights()[FarTile.index(-1, 3)] == 0, "cells are where they were");
        }
        delete(folder);
        helper.succeed();
    }

    /** With more looks than there is room for, columns look like others rather than not at all. */
    @GameTest
    public void manyColours(GameTestHelper helper) {
        RealTile tile = new RealTile();
        Holder<Biome> biome = helper.getLevel().getBiome(BlockPos.ZERO);
        List<BlockState> states = Stream.concat(Blocks.REDSTONE_WIRE.getStateDefinition().getPossibleStates().stream(),
                Stream.of(Blocks.GOLD_BLOCK.defaultBlockState())).toList();
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < states.size(); i++) {
                tile.set(i % 64, i / 64, new Cell(new Look(states.get(i), biome), i, 0, 0));
            }
        }
        Cell cell = tile.get((states.size() - 2) % 64, (states.size() - 2) / 64);
        helper.assertTrue(cell.look().top().is(Blocks.REDSTONE_WIRE) && cell.height() == states.size() - 2,
                "much like it: " + cell);
        for (int i = 0; i < states.size() - 1; i++) {
            tile.set(i % 64, i / 64, new Cell(new Look(states.getLast(), biome), 0, 0, 0));
        }
        tile.set(0, 0, new Cell(new Look(Blocks.STONE.defaultBlockState(), biome), 0, 0, 0));
        helper.assertTrue(tile.get(0, 0).look().top().is(Blocks.STONE), "there is room again");
        helper.succeed();
    }
}
