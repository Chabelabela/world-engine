package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockModelLighter;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.joml.Vector3f;

/**
 * Builds a ship's meshes off the render thread: lights the whole ship ({@link ShipLight}), then meshes the 16x16x16
 * sections that changed, or whose light did, as vanilla meshes a chunk section: blocks and fluids, by layer, with
 * positions relative to the section, the translucent layer sorted back to front from the camera. Uploading them is
 * the render thread's ({@link ShipSectionMesh#upload}).
 */
final class ShipMesher {
    private ShipMesher() {
    }

    /** What models, colours and options meshes are made with; taken on the render thread. */
    record Settings(boolean ambientOcclusion, boolean cutoutLeaves, BlockStateModelSet blocks,
            FluidStateModelSet fluids, BlockColors colors) {
    }

    /**
     * One job: a snapshot of the ship's sections, those to mesh again (all of them with {@code all}), the world's
     * light around the ship, the light of the last job (null for none), where the camera is in the ship's frame, and
     * where the world tints it.
     */
    record Input(Long2ObjectMap<BlockState[]> sections, LongSet dirty, boolean all, int skyMax, int outsideBlock,
            ShipLight previousLight, Vector3f camera, ClientLevel level, BlockPos tintAt, int minY, int height,
            Settings settings) {
    }

    /** One section's meshes, by layer, not yet uploaded; the translucent one with its quads' centres for sorting. */
    static final class Built implements AutoCloseable {
        final Map<ChunkSectionLayer, MeshData> meshes = new EnumMap<>(ChunkSectionLayer.class);
        MeshData.SortState sort;
        private final Map<ChunkSectionLayer, ByteBufferBuilder> memory = new EnumMap<>(ChunkSectionLayer.class);
        private ByteBufferBuilder indexMemory;

        @Override
        public void close() {
            meshes.values().forEach(MeshData::close);
            meshes.clear();
            memory.values().forEach(ByteBufferBuilder::close);
            memory.clear();
            if (indexMemory != null) {
                indexMemory.close();
                indexMemory = null;
            }
        }
    }

    /** A job's result: the ship's new light, and the sections meshed again (empty when nothing in them is drawn). */
    record Output(ShipLight light, Long2ObjectMap<Built> sections) implements AutoCloseable {
        @Override
        public void close() {
            sections.values().forEach(Built::close);
        }
    }

    /** Runs one job; see the class documentation. */
    static Output run(Input in) {
        Long2ObjectMap<short[]> cells = new Long2ObjectOpenHashMap<>();
        for (Long2ObjectMap.Entry<BlockState[]> entry : in.sections.long2ObjectEntrySet()) {
            BlockState[] states = entry.getValue();
            short[] packed = new short[ShipCells.SECTION_BLOCKS];
            for (int i = 0; i < packed.length; i++) {
                BlockState state = states[i];
                packed[i] = ShipLight.cell(state.getLightDampening(), state.getLightEmission(),
                        state.propagatesSkylightDown());
            }
            cells.put(entry.getLongKey(), packed);
        }
        ShipLight light = ShipLight.compute(cells, in.skyMax, in.outsideBlock);
        LongSet keys = new LongOpenHashSet();
        if (in.all || in.previousLight == null) {
            keys.addAll(in.sections.keySet());
        } else {
            keys.addAll(in.dirty);
            Set<Long> lit = new HashSet<>(light.sections());
            lit.addAll(in.previousLight.sections());
            for (long key : lit) {
                if (!light.sameIn(in.previousLight, key)) {
                    addWithNeighbours(keys, key);
                }
            }
        }
        keys.retainAll(in.sections.keySet());
        ShipBlockGetter getter = new ShipBlockGetter(in.sections, light, in.level, in.tintAt, in.minY, in.height);
        ModelBlockRenderer blocks = new ModelBlockRenderer(in.settings.ambientOcclusion, true, in.settings.colors);
        FluidRenderer fluids = new FluidRenderer(in.settings.fluids);
        Long2ObjectMap<Built> built = new Long2ObjectOpenHashMap<>();
        BlockModelLighter.enableCaching();
        try {
            for (long key : keys) {
                built.put(key, mesh(in, key, getter, blocks, fluids));
            }
        } catch (RuntimeException | Error e) {
            built.values().forEach(Built::close);
            throw e;
        } finally {
            BlockModelLighter.clearCache();
        }
        return new Output(light, built);
    }

    /** {@code key} and the sections around it, whose blocks' faces and corners read its light. */
    private static void addWithNeighbours(LongSet keys, long key) {
        int x = ShipCells.x(key);
        int y = ShipCells.y(key);
        int z = ShipCells.z(key);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    keys.add(ShipCells.pack(x + dx, y + dy, z + dz));
                }
            }
        }
    }

    private static Built mesh(Input in, long key, ShipBlockGetter getter, ModelBlockRenderer blocks,
            FluidRenderer fluids) {
        Built built = new Built();
        Map<ChunkSectionLayer, BufferBuilder> builders = new EnumMap<>(ChunkSectionLayer.class);
        Function<ChunkSectionLayer, BufferBuilder> builderFor = layer -> builders.computeIfAbsent(layer, l -> {
            ByteBufferBuilder bytes = new ByteBufferBuilder(32 * 1024);
            built.memory.put(l, bytes);
            return new BufferBuilder(bytes, PrimitiveTopology.QUADS, l.vertexFormat());
        });
        BlockQuadOutput output = (x, y, z, quad, instance) ->
                builderFor.apply(quad.materialInfo().layer()).putBlockBakedQuad(x, y, z, quad, instance);
        BlockQuadOutput opaqueOutput = (x, y, z, quad, instance) ->
                builderFor.apply(ChunkSectionLayer.SOLID).putBlockBakedQuad(x, y, z, quad, instance);
        FluidRenderer.Output fluidOutput = builderFor::apply;
        BlockState[] states = in.sections.get(key);
        int ox = ShipCells.x(key) << 4;
        int oy = ShipCells.y(key) << 4;
        int oz = ShipCells.z(key) << 4;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        try {
            for (int i = 0; i < ShipCells.SECTION_BLOCKS; i++) {
                BlockState state = states[i];
                if (state.isAir()) {
                    continue;
                }
                int lx = i & 15;
                int ly = i >> 8;
                int lz = i >> 4 & 15;
                pos.set(ox + lx, oy + ly, oz + lz);
                FluidState fluid = state.getFluidState();
                if (!fluid.isEmpty()) {
                    fluids.tesselate(getter, pos, fluidOutput, state, fluid);
                }
                state = MovingParts.fixed(state);
                if (state != null && state.getRenderShape() == RenderShape.MODEL) {
                    blocks.tesselateBlock(
                            ModelBlockRenderer.forceOpaque(in.settings.cutoutLeaves, state) ? opaqueOutput : output,
                            lx, ly, lz, getter, pos, state, in.settings.blocks.get(state), state.getSeed(pos));
                }
            }
            for (Map.Entry<ChunkSectionLayer, BufferBuilder> entry : builders.entrySet()) {
                MeshData mesh = entry.getValue().build();
                if (mesh == null) {
                    continue;
                }
                if (entry.getKey() == ChunkSectionLayer.TRANSLUCENT) {
                    built.indexMemory = new ByteBufferBuilder(4 * 1024);
                    built.sort = mesh.sortQuads(built.indexMemory, VertexSorting.byDistance(in.camera.x - ox,
                            in.camera.y - oy, in.camera.z - oz));
                }
                built.meshes.put(entry.getKey(), mesh);
            }
        } catch (RuntimeException | Error e) {
            built.close();
            throw e;
        }
        return built;
    }
}
