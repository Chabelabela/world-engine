package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.chabelabela.worldengine.level.Outside;
import io.github.chabelabela.worldengine.level.UniverseTime;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Where the sky turns into space it neither rains nor snows (M3c). */
@Mixin(WeatherEffectRenderer.class)
abstract class WeatherEffectRendererMixin {
    @ModifyExpressionValue(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getRainLevel(F)F"))
    private float worldengine$aboveTheClouds(float rain, @Local(argsOnly = true) ClientLevel level,
            @Local(argsOnly = true) Vec3 camera) {
        return rain > 0 && UniverseTime.isUniverse(level) ? rain * (float) (1 - Outside.at(level, camera).share())
                : rain;
    }
}
