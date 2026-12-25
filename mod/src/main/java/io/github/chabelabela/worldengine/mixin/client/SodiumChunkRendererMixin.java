package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.chabelabela.worldengine.client.far.ChunkCover;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * With Sodium too, chunks beyond the render distance and those that aren't built yet give way to the far terrain
 * ({@link LevelRendererMixin}): none of their faces are drawn.
 */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer", remap = false)
abstract class SodiumChunkRendererMixin {
    @WrapOperation(method = "fillCommandBuffer", at = @At(value = "INVOKE",
            target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/data/SectionRenderDataUnsafe;getSliceMask(J)I"),
            require = 0)
    private static int worldengine$giveWay(long data, Operation<Integer> original,
            @Local(index = 15) int chunkX, @Local(index = 17) int chunkZ) {
        return ChunkCover.draws(chunkX, chunkZ) ? original.call(data) : 0;
    }
}
