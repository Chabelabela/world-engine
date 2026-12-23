package io.github.chabelabela.worldengine.mixin;

import io.github.chabelabela.worldengine.ship.ride.EntityKeeper;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Those aboard ships are there wherever they are ({@link EntityKeeper}): vanilla asks {@code isAlwaysTicking}. */
@Mixin(PersistentEntitySectionManager.class)
abstract class PersistentEntitySectionManagerMixin implements EntityKeeper {
    @Shadow
    @Final
    private Long2ObjectMap<Visibility> chunkVisibility;

    @Shadow
    abstract void startTicking(EntityAccess entity);

    @Shadow
    abstract void stopTicking(EntityAccess entity);

    @Shadow
    abstract void startTracking(EntityAccess entity);

    @Shadow
    abstract void stopTracking(EntityAccess entity);

    @Override
    public void worldengine$keep(Entity entity) {
        if (entity.isAlwaysTicking() || entity.isRemoved() || !EntityKeeper.mark(entity, true)) {
            return;
        }
        Visibility there = chunkVisibility.get(ChunkPos.pack(entity.blockPosition()));
        if (!there.isAccessible()) {
            startTracking(entity);
        }
        if (!there.isTicking()) {
            startTicking(entity);
        }
    }

    @Override
    public void worldengine$letGo(Entity entity) {
        if (!EntityKeeper.mark(entity, false) || entity.isRemoved()) {
            return;
        }
        Visibility there = chunkVisibility.get(ChunkPos.pack(entity.blockPosition()));
        if (!there.isTicking()) {
            stopTicking(entity);
        }
        if (!there.isAccessible()) {
            stopTracking(entity);
        }
    }

    /** An entity is saved and put away with its chunk only where that is hidden, and vanilla has hidden it by then. */
    @Inject(method = "unloadEntity", at = @At("HEAD"))
    private void worldengine$unload(EntityAccess access, CallbackInfo ci) {
        if (access instanceof Entity entity) {
            worldengine$letGo(entity);
        }
    }
}
