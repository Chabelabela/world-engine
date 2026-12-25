package io.github.chabelabela.worldengine.level;

import io.github.chabelabela.worldengine.far.FarTile;
import io.github.chabelabela.worldengine.far.FarTile.Look;
import io.github.chabelabela.worldengine.far.TileKey;
import io.github.chabelabela.worldengine.nativebridge.FarColumns;
import io.github.chabelabela.worldengine.nativebridge.PlanetBiome;
import io.github.chabelabela.worldengine.nativebridge.PlanetKind;
import io.github.chabelabela.worldengine.planet.ColumnMaterials;
import io.github.chabelabela.worldengine.planet.Ground;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetLayout;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.SeamBands;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Makes tiles of the far terrain (M4) of a world's planets, as the generator would make the ground: the same heights and
 * blocks, and trees and snow about where it would have them. Thread-safe.
 */
public final class FarTileMaker {
    /**
     * No trees and no snow within this many blocks of a face's edge: there the generator doesn't decorate
     * ({@link PlanetTerrain#isUndecorated}).
     */
    static final int BARE = SeamBands.WIDTH + 16;

    private final UniverseBiomeSource biomes;
    private final long worldSeed;

    public FarTileMaker(UniverseBiomeSource biomes, long worldSeed) {
        this.biomes = biomes;
        this.worldSeed = worldSeed;
    }

    /** The tile, about 3 ms' work. */
    public FarTile make(TileKey key) {
        PlanetSpec planet = key.planet();
        FarColumns columns = PlanetTerrain.core().far().tile(planet.seed(worldSeed), planet.cells(), planet.kind(),
                key.face().id(), key.level(), key.x(), key.z(), BARE);
        List<Look> looks = new ArrayList<>();
        Object2IntOpenHashMap<Look> known = new Object2IntOpenHashMap<>();
        known.defaultReturnValue(-1);
        byte[] cells = new byte[FarTile.COLUMNS];
        short[] heights = columns.heights();
        Look last = null;
        int lastIndex = 0;
        PlanetLayout layout = planet.layout();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int j = -1; j <= FarColumns.TILE; j++) {
            int z = Math.clamp(key.blockZ(j), 0, planet.cells() - 1);
            for (int i = -1; i <= FarColumns.TILE; i++) {
                int x = Math.clamp(key.blockX(i), 0, planet.cells() - 1);
                int index = FarTile.index(i, j);
                int height = heights[index];
                PlanetBiome biome = PlanetBiome.fromId(columns.cover()[index] & ~FarColumns.LEAVES);
                boolean leaves = (columns.cover()[index] & FarColumns.LEAVES) != 0;
                Holder<Biome> holder = biomes.holder(biome);
                Look look;
                if (height < 0 && planet.kind() == PlanetKind.TERRESTRIAL) {
                    look = Look.water(Blocks.WATER.defaultBlockState(), holder,
                            top(height, biome, planet.kind()), -height);
                    heights[index] = 0;
                } else {
                    heights[index] = FarTile.rounded(height, key.level());
                    pos.set(layout.faceOriginX(key.face()) + x, LevelShape.surfaceY(height) + 1,
                            layout.faceOriginZ(key.face()) + z);
                    boolean bare = Math.min(Math.min(x, z), planet.cells() - 1 - Math.max(x, z)) < BARE;
                    BlockState ground = top(height, biome, planet.kind());
                    if (!bare && holder.value().coldEnoughToSnow(pos, LevelShape.SEA_LEVEL)) {
                        look = new Look(Blocks.SNOW_BLOCK.defaultBlockState(), holder);
                    } else if (leaves) {
                        BlockState tree = leaves(biome).defaultBlockState();
                        look = key.level() < FarColumns.CANOPY ? new Look(tree, holder)
                                : Look.woods(tree, holder, ground, woods(biome));
                    } else {
                        look = new Look(ground, holder);
                    }
                }
                if (!look.equals(last)) {
                    last = look;
                    lastIndex = known.getInt(look);
                    if (lastIndex < 0) {
                        lastIndex = looks.size();
                        looks.add(look);
                        known.put(look, lastIndex);
                    }
                }
                cells[index] = (byte) lastIndex;
            }
        }
        return new FarTile(looks, cells, heights);
    }

    private static BlockState top(int height, PlanetBiome biome, PlanetKind kind) {
        Ground ground = ColumnMaterials.at(LevelShape.surfaceY(height), height, biome, kind);
        return GroundStates.of(ground);
    }

    /** How much of the ground is under trees, in percent. */
    static int woods(PlanetBiome biome) {
        return switch (biome) {
            case FOREST, TAIGA -> 50;
            case JUNGLE -> 85;
            case SAVANNA -> 20;
            default -> 0;
        };
    }

    private static Block leaves(PlanetBiome biome) {
        return switch (biome) {
            case TAIGA -> Blocks.SPRUCE_LEAVES;
            case JUNGLE -> Blocks.JUNGLE_LEAVES;
            case SAVANNA -> Blocks.ACACIA_LEAVES;
            default -> Blocks.OAK_LEAVES;
        };
    }
}
