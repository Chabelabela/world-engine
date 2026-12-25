package io.github.chabelabela.worldengine.level;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.chabelabela.worldengine.nativebridge.PlanetBiome;
import io.github.chabelabela.worldengine.nativebridge.PlanetKind;
import io.github.chabelabela.worldengine.planet.ColumnMaterials;
import io.github.chabelabela.worldengine.planet.FaceCell;
import io.github.chabelabela.worldengine.planet.Ground;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.Shipyard;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

/**
 * The universe level's generator: planet terrain from the native core where a chunk lies on a planet's
 * net (see {@link Planets}), a copy of the neighbouring face in the overlap bands beyond each seam (see
 * {@link io.github.chabelabela.worldengine.planet.SeamBands}), empty space everywhere else. Vanilla then decorates
 * the terrain through the biomes (trees, grass, ores, mobs) and places structures, except in the bands, the face
 * strips they copy and a ring of one chunk around both, so a band and its strip match block for block.
 *
 * <p>Each chunk costs one batched native call for its biomes and one for its blocks, about 0.25 ms each.
 */
public final class UniverseChunkGenerator extends ChunkGenerator {
    public static final MapCodec<UniverseChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            RegistryOps.<Biome, UniverseChunkGenerator>retrieveGetter(Registries.BIOME))
            .apply(i, UniverseChunkGenerator::new));

    private final UniverseBiomeSource biomes;
    private volatile Spawn spawn;

    private record Spawn(long worldSeed, ChunkPos chunk) {
    }

    public UniverseChunkGenerator(HolderGetter<Biome> biomeGetter) {
        this(new UniverseBiomeSource(biomeGetter));
    }

    private UniverseChunkGenerator(UniverseBiomeSource biomes) {
        super(biomes);
        this.biomes = biomes;
    }

    @Override
    protected MapCodec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    /** Called once when the level is created, before anything asks for biomes or terrain. */
    @Override
    public ChunkGeneratorStructureState createState(
            HolderLookup<StructureSet> structureSets, RandomState randomState, long seed) {
        PlanetTerrain.core(); // fail early, with a clear message, if the core is missing
        biomes.bindWorldSeed(seed);
        return super.createState(structureSets, randomState, seed);
    }

    /** Where the world spawn (and stronghold rings) centre: dry land near the home planet's E1 centre. */
    @Override
    public ChunkPos getOrigin(RandomState randomState) {
        long seed = randomState.seed();
        Spawn cached = spawn;
        if (cached == null || cached.worldSeed() != seed) {
            int[] chunk = PlanetTerrain.landChunk(Planets.HOME, seed);
            cached = new Spawn(seed, new ChunkPos(chunk[0], chunk[1]));
            spawn = cached;
        }
        return cached.chunk();
    }

    /**
     * The new chunk at {@code pos} if it is in the shipyard, complete, or null. Generating it instead would take the
     * hundreds of chunks around it through the first steps of theirs, all of them just as empty.
     */
    public LevelChunk shipyardChunk(ServerLevel level, ChunkPos pos) {
        if (Shipyard.plotAt(pos.getMinBlockX(), pos.getMinBlockZ()) < 0) {
            return null;
        }
        LevelChunk chunk = new LevelChunk(level, pos);
        Holder<Biome> space = biomes.voidBiome();
        chunk.fillBiomesFromNoise((quartX, quartY, quartZ) -> space);
        Heightmap.primeHeightmaps(chunk, ChunkStatus.FULL.heightmapsAfter());
        return chunk;
    }

    @Override
    public CompletableFuture<ChunkAccess> createBiomes(
            RandomState randomState, Blender blender, StructureManager structures, ChunkAccess chunk) {
        ChunkPos pos = chunk.getPos();
        int minX = pos.getMinBlockX();
        int minZ = pos.getMinBlockZ();
        PlanetTerrain.ChunkTerrain terrain = PlanetTerrain.chunk(minX, minZ, randomState.seed());
        if (terrain == null) {
            Holder<Biome> space = biomes.voidBiome();
            chunk.fillBiomesFromNoise((quartX, quartY, quartZ) -> space);
        } else {
            chunk.fillBiomesFromNoise((quartX, quartY, quartZ) -> {
                // Sample each 4x4 quart at its centre column, as UniverseBiomeSource#createResolver does.
                int dx = Math.clamp((quartX << 2) + 2 - minX, 0, 15);
                int dz = Math.clamp((quartZ << 2) + 2 - minZ, 0, 15);
                return biomes.holder(terrain.quartBiome(dx, dz));
            });
        }
        return CompletableFuture.completedFuture(chunk);
    }

    @Override
    public CompletableFuture<ChunkAccess> buildTerrain(ChunkAccess chunk, Blender blender, RandomState randomState,
            StructureManager structures, BiomeManager biomeManager, WorldGenRegion region,
            Set<Holder<Biome>> biomesInChunk) {
        ChunkPos pos = chunk.getPos();
        PlanetTerrain.ChunkTerrain terrain =
                PlanetTerrain.chunk(pos.getMinBlockX(), pos.getMinBlockZ(), randomState.seed());
        if (terrain == null) {
            return CompletableFuture.completedFuture(chunk);
        }
        PlanetKind kind = terrain.kind();
        Heightmap oceanFloor = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG);
        Heightmap worldSurface = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
        int minY = Math.max(chunk.getMinY(), LevelShape.MIN_Y);
        int maxY = Math.min(chunk.getMaxY(), LevelShape.maxY());
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int height = terrain.height(dx, dz);
                PlanetBiome biome = terrain.biome(dx, dz);
                int top = Math.min(ColumnMaterials.topY(height, kind), maxY);
                for (int y = minY; y <= top; y++) {
                    Ground ground = ColumnMaterials.at(y, height, biome, kind);
                    if (ground != Ground.AIR) {
                        chunk.getSection(chunk.getSectionIndex(y))
                                .setBlockState(dx, y & 15, dz, GroundStates.of(ground), false);
                    }
                }
                // A heightmap keeps the highest block that matches it, so only the column's top blocks matter:
                // the solid surface for the ocean floor, and the water or the surface for the world surface.
                int surface = Math.min(LevelShape.surfaceY(height), maxY);
                if (surface >= minY) {
                    oceanFloor.update(dx, surface, dz,
                            GroundStates.of(ColumnMaterials.at(surface, height, biome, kind)));
                }
                if (top >= minY) {
                    worldSurface.update(dx, top, dz, GroundStates.of(ColumnMaterials.at(top, height, biome, kind)));
                }
            }
        }
        return CompletableFuture.completedFuture(chunk);
    }

    /**
     * Bands, the face strips they copy and a ring of one chunk around them aren't decorated by Minecraft, so a band and
     * its strip match block for block (M1e-2). What grows there is planted by {@link EdgePlants}.
     */
    @Override
    public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structures) {
        ChunkPos pos = chunk.getPos();
        if (PlanetTerrain.isUndecorated(pos.getMinBlockX(), pos.getMinBlockZ())) {
            EdgePlants.plant(chunk, biomes, level.getSeed());
            return;
        }
        super.applyBiomeDecoration(level, chunk, structures);
    }

    /**
     * Structures start only in chunks that are decorated ({@link PlanetTerrain#isUndecorated}). A band copies its
     * twin's biomes, so vanilla would start structures there too, and their pieces would then be placed in whatever
     * decorated chunks they reach: floating over a corner's no-man's land, or in empty space.
     */
    @Override
    public void createStructures(RegistryAccess registries, ChunkGeneratorStructureState state,
            StructureManager structures, ChunkAccess chunk, StructureTemplateManager templates,
            ResourceKey<Level> level) {
        ChunkPos pos = chunk.getPos();
        if (PlanetTerrain.isUndecorated(pos.getMinBlockX(), pos.getMinBlockZ())) {
            return;
        }
        super.createStructures(registries, state, structures, chunk, templates, level);
    }

    @Override
    public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor level, RandomState randomState) {
        PlanetTerrain.ColumnTerrain column = PlanetTerrain.at(x, z, randomState.seed());
        if (column == null) {
            return level.getMinY();
        }
        int height = column.height();
        PlanetBiome biome = column.biome();
        PlanetKind kind = column.kind();
        for (int y = Math.min(ColumnMaterials.topY(height, kind), level.getMaxY()); y >= level.getMinY(); y--) {
            if (type.isOpaque().test(GroundStates.of(ColumnMaterials.at(y, height, biome, kind)))) {
                return y + 1;
            }
        }
        return level.getMinY();
    }

    @Override
    public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor level, RandomState randomState) {
        BlockState[] states = new BlockState[level.getHeight()];
        PlanetTerrain.ColumnTerrain column = PlanetTerrain.at(x, z, randomState.seed());
        if (column == null) {
            Arrays.fill(states, GroundStates.of(Ground.AIR));
        } else {
            for (int i = 0; i < states.length; i++) {
                states[i] = GroundStates.of(
                        ColumnMaterials.at(level.getMinY() + i, column.height(), column.biome(), column.kind()));
            }
        }
        return new NoiseColumn(level.getMinY(), states);
    }

    @Override
    public void spawnOriginalMobs(WorldGenRegion region) {
        // As NoiseBasedChunkGenerator does: passive mobs from the biome when a chunk is first generated.
        ChunkPos pos = region.getCenter();
        BlockPos top = pos.getWorldPosition().atY(region.getMaxY());
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));
        random.setDecorationSeed(region.getSeed(), pos.getMinBlockX(), pos.getMinBlockZ());
        NaturalSpawner.spawnMobsForChunkGeneration(region, top, pos, random);
    }

    @Override
    public int getGenDepth() {
        return LevelShape.HEIGHT;
    }

    @Override
    public int getSeaLevel() {
        return LevelShape.SEA_LEVEL;
    }

    @Override
    public int getMinY() {
        return LevelShape.MIN_Y;
    }

    @Override
    public void addDebugScreenInfo(List<String> info, RandomState randomState, BlockPos pos, SamplerContext context) {
        PlanetHit hit = Planets.at(pos.getX(), pos.getZ());
        if (hit == null) {
            info.add("World Engine: empty space");
        } else {
            FaceCell cell = hit.cell();
            info.add(String.format(Locale.ROOT, "World Engine: %s, face %s, cell %d %d",
                    hit.planet().name(), cell.face(), cell.x(), cell.z()));
        }
    }
}
