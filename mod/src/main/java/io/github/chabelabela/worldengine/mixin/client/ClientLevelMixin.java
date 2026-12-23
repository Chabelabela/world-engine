package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.chabelabela.worldengine.client.ship.ClientRiders;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.client.ship.PilotSeat;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Ships carry entities at the start of their tick, once vanilla has saved where they were the tick before, and what
 * changes, sounds or smokes in a ship's plot does so at the ship (M2d).
 */
@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
    @Inject(method = "tickNonPassenger", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;commonTick()V", shift = At.Shift.AFTER))
    private void worldengine$carry(Entity entity, CallbackInfo ci) {
        ClientRiders.beforeTick(entity);
    }

    @Inject(method = "tickNonPassenger", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;tick()V", shift = At.Shift.AFTER))
    private void worldengine$keepInShip(Entity entity, CallbackInfo ci) {
        ClientRiders.afterTick(entity);
    }

    @Inject(method = "tickPassenger", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;rideTick()V", shift = At.Shift.AFTER))
    private void worldengine$lookFromSeat(Entity vehicle, Entity passenger, CallbackInfo ci) {
        PilotSeat.afterRide(passenger);
    }

    @Inject(method = "tickEntities", at = @At("TAIL"))
    private void worldengine$strays(CallbackInfo ci) {
        ClientRiders.placeStrays((ClientLevel) (Object) this);
    }

    @Inject(method = "tickEntities", at = @At("HEAD"))
    private void worldengine$entitiesMove(CallbackInfo ci) {
        ClientShips.entitiesMove();
    }

    /** A ship's block changed: the ship is drawn anew, and not the terrain at its plot. */
    @Inject(method = "setBlocksDirty", at = @At("HEAD"), cancellable = true)
    private void worldengine$shipChanges(BlockPos pos, BlockState old, BlockState now, CallbackInfo ci) {
        if (ClientShips.blockChanged((ClientLevel) (Object) this, pos)) {
            ci.cancel();
        }
    }

    @Inject(method = "sendBlockUpdated", at = @At("HEAD"), cancellable = true)
    private void worldengine$noTerrain(BlockPos pos, BlockState old, BlockState now, int flags, CallbackInfo ci) {
        if (ClientShips.isPlot((ClientLevel) (Object) this, pos)) {
            ci.cancel();
        }
    }

    /** How far the camera is from a ship's particles and sounds, rather than from its plot. */
    @WrapOperation(method = {"doAddParticle",
        "playSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZJ)V"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;distanceToSqr(DDD)D"))
    private double worldengine$distanceToShip(Vec3 camera, double x, double y, double z,
            Operation<Double> original) {
        Vec3 at = Plots.toWorld((ClientLevel) (Object) this, new Vec3(x, y, z));
        return original.call(camera, at.x, at.y, at.z);
    }
}
