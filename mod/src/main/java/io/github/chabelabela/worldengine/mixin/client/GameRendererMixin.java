package io.github.chabelabela.worldengine.mixin.client;

import io.github.chabelabela.worldengine.client.far.FarTerrain;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.GameRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Where the far terrain shows the ground until a chunk is there, the chunk needn't fade in out of nothing (M4). */
@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
    @Shadow
    @Final
    private GameRenderState gameRenderState;

    @Inject(method = "extractOptions", at = @At("TAIL"))
    private void worldengine$noFadeIn(CallbackInfo ci) {
        if (FarTerrain.fills()) {
            gameRenderState.optionsRenderState.chunkSectionFadeInTime = 0;
        }
    }
}
