package io.github.chabelabela.worldengine.gametest;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.far.FarPayloads;
import io.github.chabelabela.worldengine.far.FarTile;
import io.github.chabelabela.worldengine.far.TileKey;
import io.github.chabelabela.worldengine.level.FarTileMaker;
import io.github.chabelabela.worldengine.level.UniverseBiomeSource;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetLayout;
import io.github.chabelabela.worldengine.planet.Planets;
import io.netty.buffer.Unpooled;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.zip.DeflaterOutputStream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Blocks;

/** The far terrain's tiles, as the server makes them (M4a). */
public class FarGameTests {
    private static FarTileMaker maker(GameTestHelper helper) {
        UniverseGameTests.Universe universe = UniverseGameTests.universe(helper);
        return new FarTileMaker((UniverseBiomeSource) universe.generator().getBiomeSource(), universe.seed());
    }

    /** Tiles come out of the wire as they went in, small and soon. */
    @GameTest
    public void tilesFitTheWire(GameTestHelper helper) throws IOException {
        FarTileMaker maker = maker(helper);
        long start = System.nanoTime();
        int made = 0;
        int packed = 0;
        int most = 0;
        for (int body = 0; body < 2; body++) {
            int top = TileKey.top(Planets.ALL.get(body));
            for (int level = 0; level <= top; level++) {
                int last = (1 << top - level) - 1;
                for (PlanetFace face : PlanetFace.values()) {
                    TileKey key = new TileKey(body, face, level, last * 2 / 5, last / 3);
                    FarTile tile = maker.make(key);
                    made++;
                    RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(),
                            helper.getLevel().registryAccess());
                    FarPayloads.Tile.CODEC.encode(buf, new FarPayloads.Tile(key.pack(), tile));
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    try (DeflaterOutputStream deflater = new DeflaterOutputStream(out)) {
                        buf.getBytes(0, deflater, buf.readableBytes());
                    }
                    packed += out.size();
                    most = Math.max(most, out.size());
                    FarPayloads.Tile back = FarPayloads.Tile.CODEC.decode(buf);
                    helper.assertTrue(back.key() == key.pack() && back.tile().looks().equals(tile.looks())
                            && Arrays.equals(back.tile().cells(), tile.cells())
                            && Arrays.equals(back.tile().heights(), tile.heights())
                            && Arrays.equals(back.tile().hollow(), tile.hollow())
                            && Arrays.equals(back.tile().crown(), tile.crown()), "the same after the wire: " + key);
                }
            }
        }
        double ms = (System.nanoTime() - start) / 1.0e6 / made;
        WorldEngineMod.LOGGER.info("Far terrain: {} tiles, {} ms each with packing, {} bytes packed, {} at most", made,
                String.format("%.1f", ms), packed / made, most);
        helper.assertTrue(packed / made < 5_000 && most < 10_000, "small: " + packed / made + ", " + most);
        helper.assertTrue(ms < 100, "soon: " + ms);
        helper.succeed();
    }

    /** Every column of a tile is about as high as what the generator makes there, and shows the same block. */
    @GameTest
    public void tilesShowTheGeneratorsGround(GameTestHelper helper) {
        UniverseGameTests.Universe universe = UniverseGameTests.universe(helper);
        FarTileMaker maker = maker(helper);
        LevelHeightAccessor shape = LevelHeightAccessor.create(LevelShape.MIN_Y, LevelShape.HEIGHT);
        int[] kinds = new int[4]; // water, snow, trees, bare ground
        for (int body = 0; body < 2; body++) {
            PlanetLayout layout = Planets.ALL.get(body).layout();
            int top = TileKey.top(Planets.ALL.get(body));
            for (int level = 0; level <= top; level++) {
                int tiles = 1 << top - level;
                for (PlanetFace face : PlanetFace.values()) {
                    TileKey key = new TileKey(body, face, level, (face.id() * 7 + 3) % tiles, (face.id() * 5 + 2) % tiles);
                    FarTile tile = maker.make(key);
                    for (int i = 0; i < 64; i += 9) {
                        int j = i * 5 % 64;
                        int x = layout.faceOriginX(face) + key.blockX(i);
                        int z = layout.faceOriginZ(face) + key.blockZ(j);
                        var column = universe.generator().getBaseColumn(x, z, shape, universe.randomState());
                        int index = FarTile.index(i, j);
                        FarTile.Look look = tile.look(index);
                        int y = LevelShape.surfaceY(tile.heights()[index]);
                        int off = level == 0 ? 0 : 1 << level - 1; // half a cell, and a bit more than it is rounded
                        String where = key + " column " + i + ", " + j + ": " + look;
                        if (look.top().is(BlockTags.LEAVES)
                                || look.top().is(Blocks.SNOW_BLOCK) && column.getBlock(y).isAir()) {
                            kinds[2]++;
                            helper.assertTrue(column.getBlock(y + off).isAir()
                                    && !column.getBlock(y - 16 - off).isAir(),
                                    "a tree stands on the ground: " + where);
                            continue;
                        }
                        for (int up = off; up >= -off && column.getBlock(y).isAir() | !column.getBlock(y + 1).isAir(); up--) {
                            y = LevelShape.surfaceY(tile.heights()[index]) + up;
                        }
                        helper.assertTrue(column.getBlock(y + 1).isAir() && !column.getBlock(y).isAir(),
                                "the ground's top: " + where + " at " + y);
                        if (look.top().is(Blocks.SNOW_BLOCK)) {
                            kinds[1]++;
                            continue;
                        }
                        kinds[look.depth() > 0 ? 0 : 3]++;
                        helper.assertTrue(column.getBlock(y) == look.top(), "the same block: " + where + " for "
                                + column.getBlock(y));
                        if (look.depth() > 0 && look.depth() <= 4) {
                            helper.assertTrue(column.getBlock(y - look.depth()) == look.bed(), "the same bed: " + where
                                    + " for " + column.getBlock(y - look.depth()));
                        }
                    }
                }
            }
        }
        WorldEngineMod.LOGGER.info("Far columns: {} of water, {} of snow, {} of trees, {} of bare ground", kinds[0],
                kinds[1], kinds[2], kinds[3]);
        helper.assertTrue(Arrays.stream(kinds).allMatch(kind -> kind > 0), "all kinds: " + Arrays.toString(kinds));
        helper.succeed();
    }
}
