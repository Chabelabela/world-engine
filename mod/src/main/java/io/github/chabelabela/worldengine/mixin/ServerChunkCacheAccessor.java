package io.github.chabelabela.worldengine.mixin;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerChunkCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** What there is of a chunk, without waiting for more. */
@Mixin(ServerChunkCache.class)
public interface ServerChunkCacheAccessor {
    /** Null if nobody wants the chunk. */
    @Invoker("getVisibleChunkIfPresent")
    ChunkHolder worldengine$holder(long pos);
}
