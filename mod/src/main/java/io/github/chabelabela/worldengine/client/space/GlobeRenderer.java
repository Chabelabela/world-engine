package io.github.chabelabela.worldengine.client.space;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.far.FarTerrain;
import io.github.chabelabela.worldengine.level.Globe;
import io.github.chabelabela.worldengine.nativebridge.Body;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.OverGround;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.ship.sync.SpacePayloads;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.world.level.material.MapColor;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/**
 * Draws the planets as balls with the colours the server sent ({@link Globe}), lit by the sun (M3c): on the map, and
 * in the sky until their far terrain has arrived ({@link FarTerrain}). Render thread only.
 */
public final class GlobeRenderer {
    private static final RenderPipeline GLOBE = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
                    .withBindGroupLayout(BindGroupLayouts.PROJECTION)
                    .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                    .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
                    .withLocation(WorldEngineMod.id("pipeline/globe"))
                    .withVertexShader(WorldEngineMod.id("core/globe"))
                    .withFragmentShader(WorldEngineMod.id("core/globe"))
                    .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
                    .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
                    .withPrimitiveTopology(PrimitiveTopology.QUADS)
                    .build());
    /** Quads across a face of a ball: seen from 1.2 km above home, its edges are 3 m off a true sphere's. */
    private static final int QUADS = 32;
    private static final int INDICES = 6 * 6 * QUADS * QUADS;
    /** The faces lie side by side in a texture, this many in a row. */
    private static final int IN_ROW = 3;
    /** How far inside a face, in cells, the colours at its edges are taken. */
    private static final double INSIDE = 0.01;

    /** A planet's ball and its colours, on the GPU. */
    private record Ball(GpuBuffer mesh, GpuTexture texture, GpuTextureView colors) implements AutoCloseable {
        @Override
        public void close() {
            mesh.close();
            colors.close();
            texture.close();
        }
    }

    private static final Map<Integer, Ball> BALLS = new HashMap<>();

    private GlobeRenderer() {
    }

    /** Registers the payload handler. Call once, from the client initializer. */
    public static void register() {
        MapGlobes.register();
        ClientPlayNetworking.registerGlobalReceiver(SpacePayloads.Planet.TYPE, (payload, context) -> {
            if (WorldEngineMod.core() == null || payload.body() < 0
                    || payload.body() >= WorldEngineMod.core().orbits().bodies().size()) {
                return;
            }
            Ball ball = ballOf(WorldEngineMod.core().orbits(), payload.body(), payload.globe());
            Ball old = BALLS.put(payload.body(), ball);
            if (old != null) {
                old.close();
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, minecraft) -> minecraft.execute(() -> {
            BALLS.values().forEach(Ball::close);
            BALLS.clear();
        }));
    }

    /** Whether this client has been told what {@code body} looks like. */
    public static boolean knows(int body) {
        return BALLS.containsKey(body);
    }

    /**
     * Draws what {@code view} has of planets. {@code clear} is how little the weather hides them, 0 to 1; {@code aired}
     * tells whether the air is drawn over them, or else they only add their light to a sky that is there already.
     */
    public static void draw(RenderPass pass, SpaceView view, float clear, boolean aired) {
        for (SpaceView.Globe globe : view.globes()) {
            Ball ball = BALLS.get(globe.body());
            float share = (float) view.share();
            if (ball == null || globe.own() && share == 0 || FarTerrain.shows(globe.body())) {
                continue;
            }
            // The planet one is at comes into sight with height; all others shine through the sky.
            draw(pass, ball, globe, !globe.own() ? clear : aired ? 1 : share, aired ? 1 : share);
        }
    }

    /** Draws {@code globes} as they are, one after the other. */
    static void draw(RenderPass pass, List<SpaceView.Globe> globes) {
        for (SpaceView.Globe globe : globes) {
            Ball ball = BALLS.get(globe.body());
            if (ball != null) {
                draw(pass, ball, globe, 1, 1);
            }
        }
    }

    private static void draw(RenderPass pass, Ball ball, SpaceView.Globe globe, float light, float opacity) {
        Matrix4f modelView = RenderSystem.getModelViewMatrixCopy().mul(globe.toLevel());
        GpuBufferSlice transforms = RenderSystem.getDynamicUniforms().writeTransform(modelView,
                new Vector4f(light, light, light, opacity), globe.sun(), new Matrix4f());
        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indexBuffer = indices.getBuffer(INDICES);
        pass.pushDebugGroup(() -> "World Engine globe");
        pass.setPipeline(RenderSystem.getCompiledPipeline(GLOBE));
        RenderSystem.bindDefaultUniforms(pass);
        pass.setUniform("DynamicTransforms", transforms);
        pass.setUniform("Sampler0", ball.colors(), RenderSystem.getSamplerCache().getClampToEdge(
                FilterMode.NEAREST, true));
        pass.setVertexBuffer(0, ball.mesh().slice());
        pass.setIndexBuffer(indexBuffer, indices.type());
        pass.drawIndexed(INDICES, 1, 0, 0, 0);
        pass.popDebugGroup();
    }

    private static Ball ballOf(NativeOrbits orbits, int body, Globe globe) {
        GpuTexture texture = colors(globe);
        return new Ball(mesh(orbits, body, globe.across()), texture,
                RenderSystem.getDevice().createTextureView(texture));
    }

    /** The ball of {@code body}, as it stands when the planets' clock is at 0. */
    private static GpuBuffer mesh(NativeOrbits orbits, int index, int across) {
        Body body = orbits.body(index);
        int vertices = 6 * 4 * QUADS * QUADS;
        try (ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(
                vertices * DefaultVertexFormat.POSITION_TEX.getVertexSize())) {
            BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_TEX);
            for (int face = 0; face < 6; face++) {
                SpaceState[][] places = new SpaceState[QUADS + 1][QUADS + 1];
                for (int x = 0; x <= QUADS; x++) {
                    for (int z = 0; z <= QUADS; z++) {
                        places[x][z] = orbits.toSpace(index, new OverGround(face, (double) x * body.cells() / QUADS, 0,
                                (double) z * body.cells() / QUADS, 0, 0, 0), SpaceClock.START).state();
                    }
                }
                for (int x = 0; x < QUADS; x++) {
                    for (int z = 0; z < QUADS; z++) {
                        vertex(builder, places, face, x, z, x, z, across, body.radius());
                        vertex(builder, places, face, x, z + 1, x, z, across, body.radius());
                        vertex(builder, places, face, x + 1, z + 1, x, z, across, body.radius());
                        vertex(builder, places, face, x + 1, z, x, z, across, body.radius());
                    }
                }
            }
            try (MeshData mesh = builder.buildOrThrow()) {
                return RenderSystem.getDevice().createBuffer(() -> "World Engine globe " + body.name(),
                        GpuBuffer.USAGE_VERTEX, mesh.vertexBuffer());
            }
        }
    }

    private static void vertex(BufferBuilder builder, SpaceState[][] places, int face, int x, int z, int quadX,
            int quadZ, int across, double radius) {
        SpaceState at = places[x][z];
        double u = (double) x / QUADS * across + (x == 0 ? INSIDE : x == QUADS ? -INSIDE : 0);
        double v = (double) z / QUADS * across + (z == 0 ? INSIDE : z == QUADS ? -INSIDE : 0);
        builder.addVertex((float) (at.x() / radius), (float) (at.y() / radius), (float) (at.z() / radius))
                .setUv((float) ((face % IN_ROW * across + u) / (IN_ROW * across)),
                        (float) ((face / IN_ROW * across + v) / (2 * across)));
    }

    /** The colours of {@code globe}, with every smaller size of them down to one cell per face. */
    private static GpuTexture colors(Globe globe) {
        int across = globe.across();
        int levels = Integer.numberOfTrailingZeros(across) + 1; // each half the size, face by face
        GpuTexture texture = RenderSystem.getDevice().createTexture(() -> "World Engine globe",
                GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RGBA8_UNORM, IN_ROW * across,
                2 * across, 1, levels);
        NativeImage image = new NativeImage(IN_ROW * across, 2 * across, false);
        for (int face = 0; face < 6; face++) {
            for (int z = 0; z < across; z++) {
                for (int x = 0; x < across; x++) {
                    image.setPixel(face % IN_ROW * across + x, face / IN_ROW * across + z,
                            0xFF000000 | MapColor.getColorFromPackedId(globe.colors()[globe.index(face, x, z)]));
                }
            }
        }
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        for (int level = 0; level < levels; level++) {
            if (level > 0) {
                NativeImage half = halved(image);
                image.close();
                image = half;
            }
            encoder.writeToTexture(texture, image, level, 0, 0, 0);
        }
        image.close();
        return texture;
    }

    private static NativeImage halved(NativeImage image) {
        NativeImage half = new NativeImage(image.getWidth() / 2, image.getHeight() / 2, false);
        for (int y = 0; y < half.getHeight(); y++) {
            for (int x = 0; x < half.getWidth(); x++) {
                int a = image.getPixel(2 * x, 2 * y);
                int b = image.getPixel(2 * x + 1, 2 * y);
                int c = image.getPixel(2 * x, 2 * y + 1);
                int d = image.getPixel(2 * x + 1, 2 * y + 1);
                int mean = 0xFF000000;
                for (int shift = 0; shift < 24; shift += 8) {
                    mean |= ((a >> shift & 255) + (b >> shift & 255) + (c >> shift & 255) + (d >> shift & 255) + 2) / 4
                            << shift;
                }
                half.setPixel(x, y, mean);
            }
        }
        return half;
    }
}
