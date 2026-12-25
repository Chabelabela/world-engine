package io.github.chabelabela.worldengine.client.air;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.Clock;
import io.github.chabelabela.worldengine.client.GpuTimes;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.mixin.client.BiomeManagerAccessor;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import java.nio.ByteOrder;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/**
 * Draws the clouds of a planet with air ({@link Clouds}, M4), the same ones from below, from above and from space: for
 * each pixel, the first one in its way. That is after all that can't be seen through, and before water and glass.
 * Render thread only.
 */
public final class CloudRenderer {
    private static final BindGroupLayout LAYOUT = BindGroupLayout.builder()
            .withUniform("AirPlanet", UniformType.UNIFORM_BUFFER)
            .withUniform("CloudLayer", UniformType.UNIFORM_BUFFER)
            .withUniform("CloudsBefore", UniformType.COMBINED_IMAGE_SAMPLER)
            .withUniform("CloudsAfter", UniformType.COMBINED_IMAGE_SAMPLER)
            .build();
    private static final RenderPipeline.Snippet SNIPPET = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
            .withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
            .withFragmentShader(WorldEngineMod.id("core/clouds"))
            .withBindGroupLayout(LAYOUT)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .buildSnippet();
    private static final RenderPipeline CLOUDS = RenderPipelines.register(RenderPipeline.builder(SNIPPET)
            .withLocation(WorldEngineMod.id("pipeline/clouds"))
            .withDepthStencilState(DepthStencilState.DEFAULT)
            .build());
    /** The cloud the camera is in. */
    private static final RenderPipeline VEIL = RenderPipelines.register(RenderPipeline.builder(SNIPPET)
            .withLocation(WorldEngineMod.id("pipeline/cloud_veil"))
            .withShaderDefine("VEIL")
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .build());
    private static final int BYTES = 4 * 4 * (4 + 4 + 4);
    /** Seconds in which clouds appear once they are known, and in which one is in a cloud. */
    private static final double APPEARS = 1;
    private static final double ENTERS = 0.2;

    /** For tests: paints clouds in one colour that nothing has. */
    public static boolean marked;
    /** For tests: the game time that clouds are drawn for, whatever it is; negative for the real one. */
    public static double frozen = -1;

    private static CloudField field;
    private static MappableRingBuffer uniforms;

    /** What of this frame's clouds is known: null if there are none in sight. */
    private static SpaceView.Sight sight;
    private static double drifted;
    private static double rain;
    private static int steps;
    private static double last;
    private static double shown;
    private static double veil;

    private CloudRenderer() {
    }

    /** Works out where the clouds are that a camera sees in {@code view}, null for none. */
    public static void prepare(ClientLevel level, SpaceView view, Vec3 camera,
            float partialTick) {
        sight = null;
        // What the player chose. With a shaderpack that has clouds of its own Iris says there are none to be drawn.
        CloudStatus status = Minecraft.getInstance().options.cloudStatus().get();
        if (view != null && status != CloudStatus.OFF) {
            for (SpaceView.Sight one : view.sights()) {
                if (Planets.ALL.get(one.body()).hasAir()) {
                    sight = one;
                    break;
                }
            }
        }
        if (sight == null) {
            if (field != null) {
                field.close();
                field = null;
            }
            return;
        }
        long seed = ((BiomeManagerAccessor) level.getBiomeManager()).worldengine$seed() + sight.body();
        if (field == null || field.seed() != seed) {
            if (field != null) {
                field.close();
            }
            field = new CloudField(WorldEngineMod.core().far(), seed);
            shown = 0;
        }
        double ticks = frozen >= 0 ? frozen : level.getGameTime() + (double) partialTick;
        field.at(ticks);
        drifted = Clouds.drifted(ticks, planet().radius());
        rain = level.getRainLevel(partialTick);
        steps = status == CloudStatus.FAST ? 1 : Clouds.STEPS;
        double now = Clock.seconds();
        double passed = Math.clamp(now - last, 0, 1);
        last = now;
        if (field.ready()) {
            shown = Math.min(shown + passed / APPEARS, 1);
            veil = Math.clamp(veil + (thickness(sight.eye()) > 0 ? passed : -passed) / ENTERS, 0, 1);
        }
    }

    private static PlanetSpec planet() {
        return Planets.ALL.get(sight.body());
    }

    /**
     * Metres of cloud over the lower side of the clouds at {@code place}, metres from the planet's middle along its
     * axes; 0 if there is none, or if the place is above or below it.
     */
    private static double thickness(Vector3d place) {
        double height = place.length() - planet().radius() - Clouds.BASE;
        if (height < 0 || height > steps * Clouds.STEP) {
            return 0;
        }
        double thick = Clouds.thick(field.density(Clouds.cell(Clouds.toClouds(place, drifted))), Clouds.needed(rain),
                steps);
        return height < thick ? thick : 0;
    }

    /** Whether there is cloud at {@code place}, in metres from the middle of the planet, along its axes. For tests. */
    public static boolean cloudAt(Vector3d place) {
        return sight != null && field.ready() && thickness(place) > 0;
    }

    /** Whether all clouds of now are there to be drawn. For tests. */
    public static boolean ready() {
        return sight != null && field.ready() && shown == 1;
    }

    /**
     * Brings to the GPU what is to be drawn: some of the clouds that it doesn't have yet, and where they are. Within a
     * render pass that can't be done.
     */
    public static void upload(CameraRenderState camera) {
        if (field != null) {
            field.upload();
        }
        if (here()) {
            write(camera);
        }
    }

    /** Draws them in a pass of their own. */
    public static void draw(RenderTarget target) {
        if (!here()) {
            return;
        }
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "World Engine clouds", target.getColorTextureView(), Optional.empty(),
                target.getDepthTextureView(), OptionalDouble.empty())) {
            draw(pass);
        }
    }

    private static boolean here() {
        return sight != null && AirRenderer.shown() != null && field.ready();
    }

    /** Draws them in {@code pass}, that all that hides them has been drawn in. */
    public static void draw(RenderPass pass) {
        if (!here()) {
            return;
        }
        pass.pushDebugGroup(() -> "World Engine clouds");
        GpuTimes.begin(pass, GpuTimes.Part.CLOUDS);
        draw(pass, CLOUDS);
        if (veil > 0) {
            draw(pass, VEIL);
        }
        GpuTimes.end(pass, GpuTimes.Part.CLOUDS);
        pass.popDebugGroup();
    }

    private static void write(CameraRenderState camera) {
        if (uniforms == null) {
            uniforms = new MappableRingBuffer(() -> "World Engine cloud layer",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, BYTES);
        } else {
            uniforms.rotate();
        }
        int height = Minecraft.getInstance().gameRenderer.mainRenderTarget().height;
        try (GpuBufferSlice.MappedView bytes = uniforms.currentBuffer().map(false, true)) {
            Std140Builder builder = Std140Builder.intoBuffer(bytes.data().order(ByteOrder.nativeOrder()));
            builder.putMat4f(new Matrix4f(camera.projectionMatrix).mul(RenderSystem.getModelViewMatrixCopy()));
            builder.putMat4f(new Matrix4f().rotation(new Quaternionf(new Quaterniond().rotationY(-drifted)
                    .mul(sight.toLevel().conjugate(new Quaterniond())))));
            Vector3d eye = Clouds.toClouds(sight.eye(), drifted);
            builder.putVec4((float) eye.x, (float) eye.y, (float) eye.z, (float) (planet().radius() + Clouds.BASE));
            builder.putVec4((float) Clouds.STEP, steps, (float) Clouds.needed(rain), (float) field.part());
            builder.putVec4(2 / (camera.projectionMatrix.m11() * height), (float) shown, (float) veil,
                    marked ? 1 : 0);
            builder.putVec4((float) rain, (float) planet().cells() / Clouds.CELLS, 0, 0);
        }
    }

    private static void draw(RenderPass pass, RenderPipeline pipeline) {
        var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR, true);
        pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
        RenderSystem.bindDefaultUniforms(pass);
        pass.setUniform("AirPlanet", AirRenderer.shown());
        pass.setUniform("CloudLayer", uniforms.currentBuffer());
        pass.setUniform("CloudsBefore", field.view(false), sampler);
        pass.setUniform("CloudsAfter", field.view(true), sampler);
        pass.draw(3, 1, 0, 0);
    }
}
