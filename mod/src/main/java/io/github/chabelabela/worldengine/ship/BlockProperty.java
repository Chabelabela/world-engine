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

/** What the datapacks say of blocks in one {@link BlockTable}, {@code data/worldengine/ships/<file>.json}. */
final class BlockProperty {
    private final String file;
    private final BlockTable.Kind kind;
    private final Map<Block, Double> cache = new ConcurrentHashMap<>();
    private volatile BlockTable table;

    BlockProperty(String file, BlockTable.Kind kind) {
        this.file = file;
        this.kind = kind;
        this.table = BlockTable.usual(kind);
    }

    /** Reads the table on every datapack (re)load. Call once, from the mod initializer. */
    void register() {
        ResourceLoader.get(PackType.SERVER_DATA).registerReloadListener(WorldEngineMod.id(file),
                new SimplePreparableReloadListener<BlockTable>() {
                    @Override
                    protected BlockTable prepare(ResourceManager manager, ProfilerFiller profiler) {
                        return read(manager);
                    }

                    @Override
                    protected void apply(BlockTable read, ResourceManager manager, ProfilerFiller profiler) {
                        table = read;
                        cache.clear();
                    }
                });
    }

    private BlockTable read(ResourceManager manager) {
        Identifier at = WorldEngineMod.id("ships/" + file + ".json");
        Optional<Resource> resource = manager.getResource(at);
        if (resource.isEmpty()) {
            WorldEngineMod.LOGGER.error("No {} in the datapacks; every block's {} is {}", at, kind.name(), kind.usual());
            return BlockTable.usual(kind);
        }
        try (Reader reader = resource.get().openAsReader()) {
            return BlockTable.parse(reader, kind);
        } catch (IOException | IllegalArgumentException e) {
            WorldEngineMod.LOGGER.error("Could not read {}; every block's {} is {}", at, kind.name(), kind.usual(), e);
            return BlockTable.usual(kind);
        }
    }

    double of(BlockState state) {
        return cache.computeIfAbsent(state.getBlock(), block -> table.of(
                BuiltInRegistries.BLOCK.getKey(block).toString(),
                tag -> state.is(TagKey.create(Registries.BLOCK, Identifier.parse(tag)))));
    }
}
