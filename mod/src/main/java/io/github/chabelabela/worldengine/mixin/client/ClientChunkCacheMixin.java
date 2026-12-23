package io.github.chabelabela.worldengine.mixin.client;

import io.github.chabelabela.worldengine.client.ship.ClientShips;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The client has the plots of the ships it sees, though they are nowhere near its player (M2d). */
@Mixin(ClientChunkCache.class)
abstract class ClientChunkCacheMixin {
    @Inject(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/LevelChunk;",
            at = @At("HEAD"), cancellable = true)
    private void worldengine$plotChunk(int x, int z, ChunkStatus status, boolean load,
            CallbackInfoReturnable<LevelChunk> cir) {
        LevelChunk chunk = ClientShips.plotChunk(x, z);
        if (chunk != null) {
            cir.setReturnValue(chunk);
        }
    }
}
