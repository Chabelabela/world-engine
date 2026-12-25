package io.github.chabelabela.worldengine.mixin.client;

import io.github.chabelabela.worldengine.client.far.ChunkCover;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Sodium keeps what is to be drawn of eight by eight chunks. If other ones of them give way to the far terrain than
 * when it was put together, that is done anew ({@link SodiumChunkRendererMixin}).
 */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion", remap = false)
abstract class SodiumRenderRegionMixin {
    /** A bit for each of its chunks that is drawn. */
    @Unique
    private long worldengine$drawn = -1;

    @Shadow
    public abstract int getChunkX();

    @Shadow
    public abstract int getChunkZ();

    @Shadow
    public abstract void clearAllCachedBatches();

    @Inject(method = "getCachedBatch", at = @At("HEAD"), require = 0)
    private void worldengine$giveWay(CallbackInfoReturnable<?> cir) {
        long drawn = ChunkCover.drawn(getChunkX(), getChunkZ());
        if (drawn != worldengine$drawn) {
            worldengine$drawn = drawn;
            clearAllCachedBatches();
        }
    }
}
