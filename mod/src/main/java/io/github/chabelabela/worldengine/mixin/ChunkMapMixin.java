package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.chabelabela.worldengine.level.UniverseChunkGenerator;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** The shipyard's chunks are there at once, as if they had been saved empty (M2e). */
@Mixin(ChunkMap.class)
abstract class ChunkMapMixin {
    @Shadow
    @Final
    private ServerLevel level;

    @ModifyReturnValue(method = "createEmptyChunk", at = @At("RETURN"))
    private ChunkAccess worldengine$shipyard(ChunkAccess chunk, @Local(argsOnly = true) ChunkPos pos) {
        LevelChunk complete = level.getChunkSource().getGenerator() instanceof UniverseChunkGenerator universe
                ? universe.shipyardChunk(level, pos) : null;
        return complete == null ? chunk : new ImposterProtoChunk(complete, false);
    }
}
