package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import io.github.chabelabela.worldengine.client.OverPack;
import io.github.chabelabela.worldengine.client.PlanetSky;
import io.github.chabelabela.worldengine.client.ShaderPacks;
import io.github.chabelabela.worldengine.client.air.AirRenderer;
import io.github.chabelabela.worldengine.client.air.CloudRenderer;
import io.github.chabelabela.worldengine.client.air.SkyFlash;
import io.github.chabelabela.worldengine.client.far.FarRenderer;
import io.github.chabelabela.worldengine.client.far.FarTerrain;
import io.github.chabelabela.worldengine.client.space.GlobeRenderer;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.level.Outside;
import io.github.chabelabela.worldengine.planet.Planets;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.world.level.MoonPhase;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.FogType;
import org.joml.Vector3fc;
import org.joml.Vector4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The sky over the camera's place on its planet, or out in space ({@link SpaceView}; M1f, M3c): Minecraft's sun, stars
 * and sunrise glow, turned to stand as they do there, and the planets and the moon as they really are. The sky's colours
 * are those of the air before them (M4, {@link AirRenderer}).
 */
@Mixin(SkyRenderer.class)
abstract class SkyRendererMixin implements PlanetSky {
    @Shadow
    @Final
    private RenderTarget renderTarget;
    @Unique
    private SpaceView worldengine$view;
    /** Whether the planets are drawn over a shaderpack's picture now. */
    @Unique
    private boolean worldengine$over;

    @Shadow
    private void renderSunMoonAndStars(RenderPass pass, PoseStack poseStack, float sunAngle, float moonAngle,
            float starAngle, MoonPhase moonPhase, float rainBrightness, float starBrightness) {
        throw new AssertionError();
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void worldengine$lookOut(ClientLevel level, float partialTick, Camera camera, SkyRenderState state,
            CallbackInfo ci) {
        SpaceView view = state.skybox == DimensionType.Skybox.OVERWORLD
                ? SpaceView.at(level, camera.position(), partialTick) : null;
        worldengine$view = view;
        FarTerrain.look(view);
        CloudRenderer.prepare(level, view, camera.position(), partialTick);
        if (view != null) {
            // Minecraft's sun hurries at some hours and dawdles at others; the air is lit by the real one.
            state.sunAngle = view.sunAngle();
            state.starAngle = view.sunAngle();
            state.rainBrightness = 1 - (1 - state.rainBrightness) * (float) Outside.weather(level, camera.position());
            AirRenderer.prepare(level, camera.position(), partialTick,
                    ((SkyFlash) level).worldengine$skyFlashTime() > 0);
        }
    }

    /**
     * Whether the sky is drawn as the air makes it look, and not as Minecraft's: not from under water, and not while a
     * shaderpack draws its own.
     */
    @Unique
    private boolean worldengine$aired() {
        return worldengine$view != null && worldengine$camera().fogType == FogType.NONE
                && (worldengine$over || !ShaderPacks.inUse());
    }

    @Unique
    private static CameraRenderState worldengine$camera() {
        return Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void worldengine$blackSky(GpuBufferSlice skyFog, SkyRenderState state, CallbackInfo ci) {
        if (worldengine$aired()) {
            AirRenderer.blacken(renderTarget);
        }
    }

    @WrapWithCondition(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/SkyRenderer;renderSkyDisc(Lcom/mojang/renderpearl/api/commands/RenderPass;Lorg/joml/Vector3fc;)V"))
    private boolean worldengine$noSkyDisc(SkyRenderer renderer, RenderPass pass, Vector3fc color) {
        return !worldengine$aired();
    }

    @WrapWithCondition(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/SkyRenderer;renderSunriseAndSunset(Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/blaze3d/vertex/PoseStack;FLorg/joml/Vector4fc;)V"))
    private boolean worldengine$noSunriseGlow(SkyRenderer renderer, RenderPass pass, PoseStack poseStack,
            float sunAngle, Vector4fc color) {
        return !worldengine$aired();
    }

    @WrapWithCondition(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/SkyRenderer;renderDarkDisc(Lcom/mojang/renderpearl/api/commands/RenderPass;)V"))
    private boolean worldengine$noDarkDisc(SkyRenderer renderer, RenderPass pass) {
        return !worldengine$aired() && (worldengine$view == null || worldengine$view.share() == 0);
    }

    @Inject(method = "renderSunMoonAndStars", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/PoseStack;pushPose()V", ordinal = 0, shift = At.Shift.AFTER))
    private void worldengine$tiltCelestialBodies(RenderPass pass, PoseStack poseStack, float sunAngle, float moonAngle,
            float starAngle, MoonPhase moonPhase, float rainBrightness, float starBrightness, CallbackInfo ci) {
        if (worldengine$view != null) {
            poseStack.mulPose(worldengine$view.tilt());
        }
    }

    /** The moon is where it really is, once the server has told what it looks like. */
    @WrapWithCondition(method = "renderSunMoonAndStars", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/SkyRenderer;renderMoon(Lcom/mojang/renderpearl/api/commands/RenderPass;Lnet/minecraft/world/level/MoonPhase;FLcom/mojang/blaze3d/vertex/PoseStack;)V"))
    private boolean worldengine$ownMoon(SkyRenderer renderer, RenderPass pass, MoonPhase phase, float rainBrightness,
            PoseStack poseStack) {
        int moon = Planets.ALL.indexOf(Planets.MOON);
        return worldengine$view == null || !worldengine$aired() && ShaderPacks.inUse()
                || !FarTerrain.shows(moon) && !GlobeRenderer.knows(moon);
    }

    @Inject(method = "renderSunMoonAndStars", at = @At("TAIL"))
    private void worldengine$globes(RenderPass pass, PoseStack poseStack, float sunAngle, float moonAngle,
            float starAngle, MoonPhase moonPhase, float rainBrightness, float starBrightness, CallbackInfo ci) {
        if (worldengine$view != null) {
            GlobeRenderer.draw(pass, worldengine$view, rainBrightness, worldengine$aired());
        }
    }

    /** The planets' ground, beyond the chunks and in the sky, and then the air before it all (M4). */
    @Inject(method = "render", at = @At("TAIL"))
    private void worldengine$farTerrain(GpuBufferSlice skyFog, SkyRenderState state, CallbackInfo ci) {
        if (worldengine$aired()) {
            worldengine$drawPlanets(renderTarget, state, worldengine$camera());
        }
    }

    @Unique
    private void worldengine$drawPlanets(RenderTarget target, SkyRenderState state, CameraRenderState camera) {
        FarRenderer.draw(target, worldengine$view, camera.pos, camera.projectionMatrix, state.rainBrightness);
        AirRenderer.draw(target, worldengine$view, camera);
        CloudRenderer.upload(camera);
    }

    @Override
    public void worldengine$overPack(SkyRenderState state, CameraRenderState camera) {
        if (worldengine$view == null || !ShaderPacks.inUse() || camera.fogType != FogType.NONE) {
            return;
        }
        double share = OverPack.share(worldengine$view);
        if (share == 0) {
            return;
        }
        worldengine$over = true;
        try {
            OverPack.draw(renderTarget, camera, share, target -> {
                try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                        () -> "World Engine sky", target.getColorTextureView(), Optional.empty(),
                        target.getDepthTextureView(), OptionalDouble.empty())) {
                    RenderSystem.bindDefaultUniforms(pass);
                    renderSunMoonAndStars(pass, new PoseStack(), state.sunAngle, state.moonAngle, state.starAngle,
                            state.moonPhase, state.rainBrightness, state.starBrightness);
                }
                worldengine$drawPlanets(target, state, camera);
                CloudRenderer.draw(target);
            });
        } finally {
            worldengine$over = false;
        }
    }

    @Inject(method = "renderSunriseAndSunset", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/PoseStack;pushPose()V", ordinal = 0, shift = At.Shift.AFTER))
    private void worldengine$tiltSunriseGlow(RenderPass pass, PoseStack poseStack, float sunAngle, Vector4fc color,
            CallbackInfo ci) {
        if (worldengine$view != null) {
            poseStack.mulPose(worldengine$view.tilt());
        }
    }
}
