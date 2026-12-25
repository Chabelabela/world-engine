package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.chabelabela.worldengine.client.air.Haze;
import io.github.chabelabela.worldengine.level.Outside;
import io.github.chabelabela.worldengine.level.UniverseTime;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.environment.AtmosphericFogEnvironment;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** On planets the fog is that of their air (M4). Where the sky turns into space, rain brings none (M3c). */
@Mixin(AtmosphericFogEnvironment.class)
abstract class AtmosphericFogEnvironmentMixin {
    @Shadow
    private float rainFogMultiplier;
    @Unique
    private Haze.Fog worldengine$haze;

    @ModifyReturnValue(method = "getBaseColor", at = @At("RETURN"))
    private Vector3fc worldengine$hazeColor(Vector3fc color, ClientLevel level, Camera camera, int renderDistance,
            float partialTick) {
        worldengine$haze = Haze.at(level, camera, 16.0 * renderDistance, partialTick);
        return worldengine$haze == null ? color : worldengine$haze.color();
    }

    @Inject(method = "setupFog", at = @At("TAIL"))
    private void worldengine$haze(FogData fog, Camera camera, ClientLevel level, float renderDistance,
            DeltaTracker deltaTracker, CallbackInfo ci) {
        Haze.wet(rainFogMultiplier);
        if (worldengine$haze != null && !Minecraft.getInstance().gui.hud.getBossOverlay().shouldCreateWorldFog()) {
            fog.environmentalStart = 0;
            fog.environmentalEnd = worldengine$haze.end();
        }
    }

    @ModifyExpressionValue(method = "updateRainFogState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getRainLevel(F)F"))
    private float worldengine$aboveTheClouds(float rain, @Local(argsOnly = true) ClientLevel level,
            @Local(argsOnly = true) Camera camera) {
        return rain > 0 && UniverseTime.isUniverse(level)
                ? rain * (float) (1 - Outside.at(level, camera.position()).bare()) : rain;
    }
}
