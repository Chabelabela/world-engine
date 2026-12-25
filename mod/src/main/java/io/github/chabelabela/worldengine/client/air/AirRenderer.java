package io.github.chabelabela.worldengine.client.air;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import io.github.chabelabela.worldengine.client.GpuTimes;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.air.Air.Weather;
import io.github.chabelabela.worldengine.client.far.FarRenderer;
import io.github.chabelabela.worldengine.client.far.FarTerrain;
import io.github.chabelabela.worldengine.client.space.GlobeRenderer;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.planet.Planets;
import java.nio.ByteOrder;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector4f;

/**
 * Draws the {@link Air} (M4) over all that is far: the stars, the sun and the planets, and the far ground, for which it
 * needs their depth. What it adds to nothing is the sky. Minecraft's chunks come after it, with a {@link Haze} of their
 * own. Render thread only.
 */
public final class AirRenderer {
    private static final BindGroupLayout LAYOUT = BindGroupLayout.builder()
            .withUniform("AirPlanet", UniformType.UNIFORM_BUFFER)
            .withUniform("Behind", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("BehindDepth", UniformType.COMBINED_IMAGE_SAMPLER)
            .build();
    private static final RenderPipeline AIR = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
                    .withLocation(WorldEngineMod.id("pipeline/air"))
                    .withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
                    .withFragmentShader(WorldEngineMod.id("core/air"))
                    .withBindGroupLayout(LAYOUT)
                    .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                    .withColorTargetState(ColorTargetState.DEFAULT)
                    .build());
    private static final int BYTES = 4 * 4 * (4 + 7);

    /** For tests: paints all that nothing is drawn at in one colour that nothing has. */
    public static boolean marked;

    private static MappableRingBuffer uniforms;
    /** The picture so far, as a shader can't read what it draws into. */
    private static GpuTexture behind;
    private static GpuTextureView behindView;

    /** What the sky is like in this frame. */
    private static Weather weather = Weather.CLEAR;
    private static boolean lightning;
    private static boolean drawn;

    private AirRenderer() {
    }

    /** Takes in what the weather is like. */
    public static void prepare(ClientLevel level, Vec3 camera, float partialTick,
            boolean flashes) {
        drawn = false;
        weather = Haze.weather(level, camera, partialTick);
        lightning = flashes;
    }

    /** What {@code air.glsl} needs to know of the air in this frame, or null if there is none in the picture. */
    static GpuBuffer shown() {
        return drawn ? uniforms.currentBuffer() : null;
    }

    /** Makes the sky black, for all else to be drawn into. */
    public static void blacken(RenderTarget target) {
        RenderSystem.getDevice().createCommandEncoder().clearColorTexture(target.getColorTexture(), new Vector4f());
    }

    /** Draws the air of the planet in {@code view} that has any. */
    public static void draw(RenderTarget target, SpaceView view, CameraRenderState camera) {
        if (FarRenderer.paused) {
            return;
        }
        for (SpaceView.Sight sight : view.sights()) {
            Air air = Air.of(Planets.ALL.get(sight.body()));
            if (air != null) {
                draw(target, view, sight, air, camera);
                return;
            }
        }
    }

    private static void draw(RenderTarget target, SpaceView view, SpaceView.Sight sight, Air air,
            CameraRenderState camera) {
        Matrix4d toScreen = new Matrix4d(camera.projectionMatrix).mul(new Matrix4d(
                RenderSystem.getModelViewMatrixCopy()));
        Vector3d middle = sight.toLevel().transform(new Vector3d(sight.eye())).negate();
        if (!marked && !new FrustumIntersection(new Matrix4f(toScreen)).testSphere((float) middle.x, (float) middle.y,
                (float) middle.z, (float) air.top())) {
            return;
        }
        if (uniforms == null) {
            uniforms = new MappableRingBuffer(() -> "World Engine air",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, BYTES);
        } else {
            uniforms.rotate();
        }
        // The far terrain or a ball stands for the ground; without either, nothing does near it.
        boolean shown = FarTerrain.shows(sight.body()) && (view.share() == 1 || !sight.own() || FarTerrain.known());
        boolean far = shown || !sight.own();
        double ground = far ? 1 : GlobeRenderer.knows(sight.body()) ? view.share() : 0;
        try (GpuBufferSlice.MappedView bytes = uniforms.currentBuffer().map(false, true)) {
            Std140Builder builder = Std140Builder.intoBuffer(bytes.data().order(ByteOrder.nativeOrder()));
            builder.putMat4f(new Matrix4f(toScreen.invert()));
            builder.putVec4((float) middle.x, (float) middle.y, (float) middle.z, (float) air.radius());
            Vector3d sun = sight.toLevel().transform(new Vector3d(sight.sun()));
            builder.putVec4((float) sun.x, (float) sun.y, (float) sun.z, (float) ground);
            builder.putVec4((float) air.scatter().x(), (float) air.scatter().y(), (float) air.scatter().z(),
                    (float) air.height());
            builder.putVec4((float) air.toSun().x(), (float) air.toSun().y(), (float) air.toSun().z(),
                    (float) air.dustHeight());
            builder.putVec4((float) air.dust(weather), (float) Air.forwards(weather), (float) air.top(),
                    marked ? 1 : 0);
            builder.putVec4((float) weather.grey(), (float) weather.thunder(), lightning ? 1 : 0,
                    Minecraft.getInstance().gameRenderer.gameRenderState().lightmapRenderState
                            .bossOverlayWorldDarkening);
            Vector4f fog = camera.fogData.color;
            builder.putVec4(fog.x, fog.y, fog.z, shown ? 1 : 0);
        }
        drawn = true;
        keep(target);
        var nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "World Engine air", target.getColorTextureView(), Optional.empty())) {
            GpuTimes.begin(pass, GpuTimes.Part.AIR);
            pass.setPipeline(RenderSystem.getCompiledPipeline(AIR));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("AirPlanet", uniforms.currentBuffer());
            pass.setUniform("Behind", behindView, nearest);
            pass.setUniform("BehindDepth", target.getDepthTextureView(), nearest);
            pass.draw(3, 1, 0, 0);
            GpuTimes.end(pass, GpuTimes.Part.AIR);
        }
    }

    /** Copies the picture so far to where the shader can read it. */
    private static void keep(RenderTarget target) {
        GpuTexture color = target.getColorTexture();
        int width = color.getWidth(0);
        int height = color.getHeight(0);
        GpuFormat format = color.getFormat();
        if (behind == null || behind.getWidth(0) != width || behind.getHeight(0) != height
                || behind.getFormat() != format) {
            if (behind != null) {
                behindView.close();
                behind.close();
            }
            GpuDevice device = RenderSystem.getDevice();
            behind = device.createTexture(() -> "World Engine far picture",
                    GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, format, width, height, 1, 1);
            behindView = device.createTextureView(behind);
        }
        RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(color, behind, 0, 0, 0, 0, 0, width,
                height);
    }
}
