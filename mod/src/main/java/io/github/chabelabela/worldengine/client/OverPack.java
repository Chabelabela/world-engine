package io.github.chabelabela.worldengine.client;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import java.nio.ByteOrder;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

/**
 * With a shaderpack (M4, {@link ShaderPacks}) the level looks as the pack has it: chunks, sky and clouds. Higher up its
 * sky gives way to the planet as it is, which is drawn into a picture of its own and put where the pack drew nothing
 * solid, and before the pack's fog where its chunks end. So it is on the moon, whose sky no pack knows, and in space.
 * Render thread only.
 */
public final class OverPack {
    /** Metres above the datum between which the pack's sky gives way. */
    private static final double FROM = 128;
    private static final double TO = 384;
    /** By what part of the way to where chunks end the pack's fog begins to give way with its sky, and has done. */
    private static final double FOG_FROM = 0.4;
    private static final double FOG_TO = 0.7;

    private static final BindGroupLayout LAYOUT = BindGroupLayout.builder()
            .withUniform("Over", UniformType.UNIFORM_BUFFER)
            .withUniform("Planet", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("PlanetDepth", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("PackDepth", UniformType.COMBINED_IMAGE_SAMPLER)
            .build();
    private static final RenderPipeline OVER = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
                    .withLocation(WorldEngineMod.id("pipeline/over_pack"))
                    .withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
                    .withFragmentShader(WorldEngineMod.id("core/over_pack"))
                    .withBindGroupLayout(LAYOUT)
                    .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                    .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                    .build());

    private static RenderTarget picture;
    private static MappableRingBuffer uniforms;

    private OverPack() {
    }

    /** How much of the pack's sky has given way in {@code view}: 0 near the ground of a planet with air. */
    public static double share(SpaceView view) {
        for (SpaceView.Sight sight : view.sights()) {
            if (sight.own()) {
                PlanetSpec planet = Planets.ALL.get(sight.body());
                double altitude = sight.eye().length() - planet.radius();
                double up = Mth.smoothstep((float) Math.clamp((altitude - FROM) / (TO - FROM), 0, 1));
                return planet.hasAir() ? Math.max(view.share(), up) : 1;
            }
        }
        return 1;
    }

    /**
     * Has {@code planet} drawn, as {@code camera} sees it, and puts it over {@code target}, which the pack is done
     * with.
     */
    public static void draw(RenderTarget target, CameraRenderState camera, double share,
            Consumer<RenderTarget> planet) {
        if (picture == null) {
            picture = new TextureTarget("World Engine over a shaderpack", target.width, target.height,
                    target.getColorTexture().getFormat(), target.getDepthTexture().getFormat());
        } else if (picture.width != target.width || picture.height != target.height) {
            picture.resize(target.width, target.height);
        }
        RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(picture.getColorTexture(),
                new Vector4f(), picture.getDepthTexture(), 0);
        RenderSystem.getModelViewStack().pushMatrix().mul(camera.viewRotationMatrix);
        try {
            planet.accept(picture);
        } finally {
            RenderSystem.getModelViewStack().popMatrix();
        }
        if (uniforms == null) {
            uniforms = new MappableRingBuffer(() -> "World Engine over a shaderpack",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, 32);
        } else {
            uniforms.rotate();
        }
        try (GpuBufferSlice.MappedView bytes = uniforms.currentBuffer().map(false, true)) {
            double end = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16;
            Matrix4fc lens = camera.projectionMatrix;
            Std140Builder.intoBuffer(bytes.data().order(ByteOrder.nativeOrder()))
                    .putVec4((float) share, (float) (FOG_FROM * end), (float) (FOG_TO * end), 0)
                    .putVec4(lens.m00(), lens.m11(), lens.m22(), lens.m32());
        }
        var nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "World Engine over a shaderpack", target.getColorTextureView(), Optional.empty())) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(OVER));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("Over", uniforms.currentBuffer());
            pass.setUniform("Planet", picture.getColorTextureView(), nearest);
            pass.setUniform("PlanetDepth", picture.getDepthTextureView(), nearest);
            pass.setUniform("PackDepth", target.getDepthTextureView(), nearest);
            pass.draw(3, 1, 0, 0);
        }
    }
}
