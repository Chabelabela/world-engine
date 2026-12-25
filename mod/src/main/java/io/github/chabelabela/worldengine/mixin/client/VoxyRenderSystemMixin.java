package io.github.chabelabela.worldengine.mixin.client;

import io.github.chabelabela.worldengine.client.far.OtherHorizons;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Voxy, when it is installed, draws no flat land where the planet is drawn round ({@link OtherHorizons}). */
@Pseudo
@Mixin(targets = "me.cortex.voxy.client.core.VoxyRenderSystem", remap = false)
abstract class VoxyRenderSystemMixin {
    @Inject(method = "renderOpaque", at = @At("HEAD"), cancellable = true, require = 0)
    private void worldengine$pause(CallbackInfo ci) {
        if (OtherHorizons.ours()) {
            ci.cancel();
        }
    }
}
