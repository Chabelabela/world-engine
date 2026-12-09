package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import java.io.IOException;
import java.io.Reader;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.tags.TagKey;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Blocks' masses for ships: their density from the {@link BlockDensities} table times their volume. */
public final class BlockMasses {
    /** The table's file in datapacks: {@code data/worldengine/ships/block_densities.json}. */
    public static final Identifier FILE = WorldEngineMod.id("ships/block_densities.json");
    /** The volume, in m³, of a block that doesn't collide (a torch, a flower), so that it still weighs something. */
    public static final double MIN_VOLUME = 0.01;

    private static volatile BlockDensities densities = BlockDensities.FALLBACK;
    private static final Map<Block, Double> CACHE = new ConcurrentHashMap<>();

    private BlockMasses() {
    }

    /** Reads the table on every datapack (re)load. Call once, from the mod initializer. */
    public static void register() {
        ResourceLoader.get(PackType.SERVER_DATA).registerReloadListener(WorldEngineMod.id("block_densities"),
                new SimplePreparableReloadListener<BlockDensities>() {
                    @Override
                    protected BlockDensities prepare(ResourceManager manager, ProfilerFiller profiler) {
                        return read(manager);
                    }

                    @Override
                    protected void apply(BlockDensities table, ResourceManager manager, ProfilerFiller profiler) {
                        densities = table;
                        CACHE.clear();
                    }
                });
    }

    static BlockDensities read(ResourceManager manager) {
        Optional<Resource> resource = manager.getResource(FILE);
        if (resource.isEmpty()) {
            WorldEngineMod.LOGGER.error("No {} in the datapacks; every block weighs {} kg/m³", FILE,
                    BlockDensities.FALLBACK.defaultDensity());
            return BlockDensities.FALLBACK;
        }
        try (Reader reader = resource.get().openAsReader()) {
            return BlockDensities.parse(reader);
        } catch (IOException | IllegalArgumentException e) {
            WorldEngineMod.LOGGER.error("Could not read {}; every block weighs {} kg/m³", FILE,
                    BlockDensities.FALLBACK.defaultDensity(), e);
            return BlockDensities.FALLBACK;
        }
    }

    /** The density of {@code state}'s block, in kg/m³. */
    public static double density(BlockState state) {
        return CACHE.computeIfAbsent(state.getBlock(), block -> densities.densityOf(
                BuiltInRegistries.BLOCK.getKey(block).toString(),
                tag -> state.is(TagKey.create(Registries.BLOCK, Identifier.parse(tag)))));
    }

    /** The mass in kilograms of {@code state} filling {@code volume} m³ ({@link #MIN_VOLUME} at least). */
    public static double mass(BlockState state, double volume) {
        return density(state) * Math.max(volume, MIN_VOLUME);
    }
}
