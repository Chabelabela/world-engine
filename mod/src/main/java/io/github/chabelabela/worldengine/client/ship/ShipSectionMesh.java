package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import java.nio.ByteBuffer;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.lwjgl.system.MemoryUtil;

/**
 * One 16x16x16 section of a ship on the GPU: a vertex buffer per layer, drawn with the sequential quad indices, and
 * for the translucent layer its own index buffer, sorted back to front from where the camera was in the ship's frame
 * and sorted again once the camera has moved {@link #RESORT_DISTANCE} blocks from there. Render thread only.
 */
final class ShipSectionMesh implements AutoCloseable {
    /** The translucent layer is sorted again once the camera is this far from where it was sorted from. */
    static final float RESORT_DISTANCE = 1.0F;

    private record Layer(GpuBuffer vertices, int indexCount) {
    }

    final long key;
    /** The section's corner in the ship's frame. */
    final int ox;
    final int oy;
    final int oz;
    private final Map<ChunkSectionLayer, Layer> layers = new EnumMap<>(ChunkSectionLayer.class);
    private MeshData.SortState sort;
    private GpuBuffer sortedIndices;
    private final Vector3f sortedFrom = new Vector3f();

    private ShipSectionMesh(long key) {
        this.key = key;
        this.ox = ShipCells.x(key) << 4;
        this.oy = ShipCells.y(key) << 4;
        this.oz = ShipCells.z(key) << 4;
    }

    /**
     * Uploads {@code built}, meshed from {@code camera} (the ship's frame); null if it has nothing to draw. If a buffer
     * can't be created, the buffers made so far are closed.
     */
    static ShipSectionMesh upload(long key, ShipMesher.Built built, Vector3fc camera) {
        if (built.meshes.isEmpty()) {
            return null;
        }
        ShipSectionMesh mesh = new ShipSectionMesh(key);
        try {
            for (Map.Entry<ChunkSectionLayer, MeshData> entry : built.meshes.entrySet()) {
                ChunkSectionLayer layer = entry.getKey();
                MeshData data = entry.getValue();
                GpuBuffer vertices = RenderSystem.getDevice().createBuffer(
                        () -> "World Engine ship section " + layer.label(), GpuBuffer.USAGE_VERTEX,
                        data.vertexBuffer());
                mesh.layers.put(layer, new Layer(vertices, data.drawState().indexCount()));
                if (layer == ChunkSectionLayer.TRANSLUCENT && data.indexBuffer() != null) {
                    mesh.sort = built.sort;
                    mesh.sortedIndices = RenderSystem.getDevice().createBuffer(
                            () -> "World Engine ship section sorted indices", GpuBuffer.USAGE_INDEX,
                            data.indexBuffer());
                    mesh.sortedFrom.set(camera);
                }
            }
        } catch (RuntimeException | Error e) {
            mesh.close();
            throw e;
        }
        return mesh;
    }

    boolean has(ChunkSectionLayer layer) {
        return layers.containsKey(layer);
    }

    int indexCount(ChunkSectionLayer layer) {
        Layer l = layers.get(layer);
        return l == null ? 0 : l.indexCount;
    }

    /** How to draw {@code layer}, which this section {@link #has}. */
    StagedVertexBuffer.ExecuteInfo info(ChunkSectionLayer layer) {
        Layer l = layers.get(layer);
        if (layer == ChunkSectionLayer.TRANSLUCENT && sortedIndices != null) {
            return new StagedVertexBuffer.ExecuteInfo(l.vertices, sortedIndices, sort.indexType(), 0, 0, l.indexCount,
                    PrimitiveTopology.QUADS);
        }
        IndexType type = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).type();
        return new StagedVertexBuffer.ExecuteInfo(l.vertices, null, type, 0, 0, l.indexCount, PrimitiveTopology.QUADS);
    }

    /** True if the translucent layer should be sorted again for a camera at {@code camera} in the ship's frame. */
    boolean needsSort(Vector3fc camera) {
        return sort != null && sortedFrom.distanceSquared(camera) > RESORT_DISTANCE * RESORT_DISTANCE;
    }

    /** The squared distance from {@code camera} (the ship's frame) to the section's centre. */
    float distanceSquared(Vector3fc camera) {
        float dx = ox + 8 - camera.x();
        float dy = oy + 8 - camera.y();
        float dz = oz + 8 - camera.z();
        return dx * dx + dy * dy + dz * dz;
    }

    /** Sorts the translucent quads back to front from {@code camera}, in the ship's frame. */
    void sort(Vector3fc camera) {
        int indexCount = layers.get(ChunkSectionLayer.TRANSLUCENT).indexCount;
        ByteBuffer indices = MemoryUtil.memAlloc(indexCount * sort.indexType().bytes);
        try {
            sort.writeSortedIndexBuffer(indices,
                    VertexSorting.byDistance(camera.x() - ox, camera.y() - oy, camera.z() - oz));
            indices.flip();
            GpuBuffer next = RenderSystem.getDevice().createBuffer(
                    () -> "World Engine ship section sorted indices", GpuBuffer.USAGE_INDEX, indices);
            sortedIndices.close();
            sortedIndices = next;
            sortedFrom.set(camera);
        } finally {
            MemoryUtil.memFree(indices);
        }
    }

    @Override
    public void close() {
        layers.values().forEach(l -> l.vertices.close());
        layers.clear();
        if (sortedIndices != null) {
            sortedIndices.close();
            sortedIndices = null;
        }
        sort = null;
    }
}
