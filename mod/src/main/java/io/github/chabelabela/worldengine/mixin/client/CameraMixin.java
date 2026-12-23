package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.ship.ride.RideEyes;
import net.minecraft.client.Camera;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** The camera of a player aboard a tilted ship leans with them (M2d, {@link RideEyes}). */
@Mixin(Camera.class)
abstract class CameraMixin {
    @Shadow
    private Entity entity;

    @WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;setPosition(DDD)V"))
    private void worldengine$lean(Camera self, double x, double y, double z, Operation<Void> original,
            float partialTick) {
        double height = y - Mth.lerp(partialTick, entity.yo, entity.getY());
        Vec3 eyes = RideEyes.lean(entity, new Vec3(x, y, z), height, partialTick);
        original.call(self, eyes.x, eyes.y, eyes.z);
    }

    /** Seen from behind, the camera stays inside the ship as it is drawn. */
    @WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;getMaxZoom(F)F"))
    private float worldengine$zoomInShip(Camera self, float distance, Operation<Float> original, float partialTick) {
        return ClientShips.lookAt(partialTick, () -> original.call(self, distance));
    }
}
