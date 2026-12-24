package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.commands.RenderPass;
import io.github.chabelabela.worldengine.client.space.GlobeRenderer;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.planet.Planets;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.world.level.MoonPhase;
import net.minecraft.world.level.dimension.DimensionType;
import org.joml.Vector4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The sky over the camera's place on its planet, or out in space ({@link SpaceView}; M1f, M3c): Minecraft's sun, stars
 * and sunrise glow, turned to stand as they do there, and the planets and the moon as they really are.
 */
@Mixin(SkyRenderer.class)
abstract class SkyRendererMixin {
    @Unique
    private SpaceView worldengine$view;

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void worldengine$lookOut(ClientLevel level, float partialTick, Camera camera, SkyRenderState state,
            CallbackInfo ci) {
        SpaceView view = state.skybox == DimensionType.Skybox.OVERWORLD
                ? SpaceView.at(level, camera.position(), partialTick) : null;
        worldengine$view = view;
        if (view != null && view.share() > 0) {
            float share = (float) view.share();
            state.sunAngle += share * worldengine$between(state.sunAngle, view.sunAngle());
            state.starAngle += share * worldengine$between(state.starAngle, view.sunAngle());
            state.rainBrightness += share * (1 - state.rainBrightness);
            state.shouldRenderDarkDisc = false;
        }
    }

    /** The way from one angle to another, the shorter way round. */
    @Unique
    private static float worldengine$between(float from, float to) {
        return (float) Math.IEEEremainder(to - from, 2 * Math.PI);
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
        return worldengine$view == null || !GlobeRenderer.knows(Planets.ALL.indexOf(Planets.MOON));
    }

    @Inject(method = "renderSunMoonAndStars", at = @At("TAIL"))
    private void worldengine$globes(RenderPass pass, PoseStack poseStack, float sunAngle, float moonAngle,
            float starAngle, MoonPhase moonPhase, float rainBrightness, float starBrightness, CallbackInfo ci) {
        if (worldengine$view != null) {
            GlobeRenderer.draw(pass, worldengine$view, rainBrightness);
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
