package io.github.chabelabela.worldengine.level;

import io.github.chabelabela.worldengine.nativebridge.NativeFar.Tree;
import io.github.chabelabela.worldengine.nativebridge.PlanetBiome;
import io.github.chabelabela.worldengine.nativebridge.PlanetKind;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetLayout;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import it.unimi.dsi.fastutil.HashCommon;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SnowyBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * Trees, grass and snow along the edges of a planet's faces (M4). Minecraft can't plant there: an overlap band has to be
 * the same as the strip it copies, block for block, and Minecraft's plants depend on the chunk they are in and on which
 * was made first. Here everything depends on the column's place on its face only ({@link PlanetTerrain#isUndecorated}
 * says where), and shapes look the same after a quarter turn.
 */
final class EdgePlants {
    private EdgePlants() {
    }

    /** Plants what belongs in {@code chunk}, which has its ground already. */
    static void plant(ChunkAccess chunk, UniverseBiomeSource biomes, long worldSeed) {
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        PlanetTerrain.ChunkTerrain terrain = PlanetTerrain.chunk(minX, minZ, worldSeed);
        if (terrain == null || terrain.kind() != PlanetKind.TERRESTRIAL) {
            return;
        }
        PlanetSpec planet = terrain.from().planet();
        int face = terrain.from().cell().face().id();
        long seed = planet.seed(worldSeed);
        List<Tree> trees = PlanetTerrain.core().far().treesOver(seed, planet.cells(), planet.kind(), face,
                terrain.from().cell().x(), terrain.from().cell().z(), 16);
        PlanetLayout layout = planet.layout();
        int originX = layout.faceOriginX(terrain.from().cell().face());
        int originZ = layout.faceOriginZ(terrain.from().cell().face());
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos onFace = new BlockPos.MutableBlockPos();
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int cellX = terrain.cellX(dx, dz);
                int cellZ = terrain.cellZ(dx, dz);
                PlanetBiome kind = terrain.biome(dx, dz);
                Biome biome = biomes.holder(kind).value();
                int surface = LevelShape.surfaceY(terrain.height(dx, dz));
                boolean water = surface < LevelShape.SEA_LEVEL - 1;
                int floor = Math.max(surface, LevelShape.SEA_LEVEL - 1);
                int top = floor;
                pos.set(minX + dx, 0, minZ + dz);
                for (Tree tree : trees) {
                    top = Math.max(top, grow(chunk, pos, tree, Math.abs(cellX - tree.x()), Math.abs(cellZ - tree.z()),
                            floor));
                }
                boolean open = !water && chunk.getBlockState(pos.setY(surface + 1)).isAir();
                onFace.set(originX + cellX, top + 1, originZ + cellZ);
                if (!biome.coldEnoughToSnow(onFace, LevelShape.SEA_LEVEL)) {
                    BlockState plant = open ? plant(kind, HashCommon.mix(HashCommon.mix(seed + face)
                            ^ BlockPos.asLong(cellX, 0, cellZ))) : null;
                    if (plant != null) {
                        chunk.setBlockState(pos.setY(surface + 1), plant, 0);
                    }
                } else if ((top > floor || !water) && chunk.getBlockState(pos.setY(top + 1)).isAir()) {
                    chunk.setBlockState(pos, Blocks.SNOW.defaultBlockState(), 0);
                    BlockState below = chunk.getBlockState(pos.setY(top));
                    if (below.hasProperty(SnowyBlock.SNOWY)) {
                        chunk.setBlockState(pos, below.setValue(SnowyBlock.SNOWY, true), 0);
                    }
                }
            }
        }
    }

    /**
     * The part of {@code tree} in the column at {@code pos}, which is {@code dx} and {@code dz} blocks from its trunk and
     * open above {@code floor}. Returns its highest block's y, or {@code floor} if there is none.
     */
    private static int grow(ChunkAccess chunk, BlockPos.MutableBlockPos pos, Tree tree, int dx, int dz, int floor) {
        int foot = LevelShape.surfaceY(tree.ground());
        int top = floor;
        for (int up = 1; up <= tree.tall(); up++) {
            int y = foot + up;
            boolean trunk = dx + dz == 0 && up < tree.tall();
            if (y <= floor || !trunk && !leaves(tree, dx, dz, up)) {
                continue;
            }
            BlockState there = chunk.getBlockState(pos.setY(y));
            if (trunk && (there.isAir() || there.getBlock() instanceof LeavesBlock)) {
                chunk.setBlockState(pos, log(tree).defaultBlockState(), 0);
                if (up == 1) {
                    chunk.setBlockState(pos.setY(foot), Blocks.DIRT.defaultBlockState(), 0);
                }
            } else if (!trunk && there.isAir()) {
                int fromTrunk = dx + dz + (up == tree.tall() ? 1 : 0);
                chunk.setBlockState(pos, foliage(tree).defaultBlockState().setValue(LeavesBlock.DISTANCE,
                        Math.clamp(fromTrunk, 1, LeavesBlock.DECAY_DISTANCE - 1)), 0);
            }
            top = y;
        }
        return top;
    }

    /** Whether a tree has leaves {@code up} blocks above the ground, {@code dx} and {@code dz} from its trunk. */
    static boolean leaves(Tree tree, int dx, int dz, int up) {
        int down = tree.tall() - up;
        int away = Math.max(dx, dz);
        return switch (tree.biome()) {
            // A flat roof of two layers.
            case SAVANNA -> down == 0 ? dx + dz <= 3 : down == 1 && away <= 3 && dx + dz < 6;
            // A cone: narrow at the top, and wide in every other layer further down.
            case TAIGA -> up >= 3 && (away <= 1 ? down >= dx + dz : away == 2 && dx + dz < 4 && down >= 4
                    && down % 2 == 0);
            // A ball, two layers wide and two narrow.
            default -> down <= 3 && (away <= 1 ? down > 0 || dx + dz < 2 : away == 2 && dx + dz < 4 && down >= 2);
        };
    }

    private static boolean birch(Tree tree) {
        return tree.biome() == PlanetBiome.FOREST && HashCommon.mix(BlockPos.asLong(tree.x(), 0, tree.z())) % 5 == 0;
    }

    private static Block log(Tree tree) {
        return switch (tree.biome()) {
            case TAIGA -> Blocks.SPRUCE_LOG;
            case JUNGLE -> Blocks.JUNGLE_LOG;
            case SAVANNA -> Blocks.ACACIA_LOG;
            default -> birch(tree) ? Blocks.BIRCH_LOG : Blocks.OAK_LOG;
        };
    }

    private static Block foliage(Tree tree) {
        return birch(tree) ? Blocks.BIRCH_LEAVES : FarTileMaker.leaves(tree.biome());
    }

    /** What grows on open ground of a biome where {@code hash} is, or null. */
    private static BlockState plant(PlanetBiome biome, long hash) {
        int roll = (int) Long.remainderUnsigned(hash, 1_000);
        Block plant = switch (biome) {
            case PLAINS -> roll < 250 ? Blocks.SHORT_GRASS : roll < 258 ? Blocks.DANDELION : roll < 264 ? Blocks.POPPY
                    : null;
            case FOREST -> roll < 80 ? Blocks.SHORT_GRASS : roll < 86 ? Blocks.POPPY : null;
            case TAIGA -> roll < 60 ? Blocks.FERN : roll < 100 ? Blocks.SHORT_GRASS : null;
            case JUNGLE -> roll < 200 ? Blocks.SHORT_GRASS : roll < 260 ? Blocks.FERN : null;
            case SAVANNA -> roll < 300 ? Blocks.SHORT_GRASS : null;
            case DESERT -> roll < 4 ? Blocks.DEAD_BUSH : null;
            default -> null;
        };
        return plant == null ? null : plant.defaultBlockState();
    }
}
