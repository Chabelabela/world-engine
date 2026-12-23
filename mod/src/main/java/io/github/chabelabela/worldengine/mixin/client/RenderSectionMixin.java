package io.github.chabelabela.worldengine.mixin.client;

import io.github.chabelabela.worldengine.client.SeamView;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Land that is drawn again after a seam isn't faded in ({@link SeamView}). */
@Mixin(SectionRenderDispatcher.RenderSection.class)
abstract class RenderSectionMixin {
    @Shadow
    private long uploadedTime;

    @Inject(method = "getVisibility", at = @At("HEAD"), cancellable = true)
    private void worldengine$seam(long now, long fadeDuration, CallbackInfoReturnable<Float> cir) {
        if (SeamView.isRedrawn(uploadedTime)) {
            cir.setReturnValue(1.0F);
        }
    }
}
