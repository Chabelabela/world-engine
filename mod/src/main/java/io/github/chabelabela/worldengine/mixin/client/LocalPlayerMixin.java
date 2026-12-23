package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.chabelabela.worldengine.client.ship.ClientRiders;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.ship.ride.HoldWater;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The client's player looks at ships, and tells where it is aboard one just before the move that goes with it (M2d). */
@Mixin(LocalPlayer.class)
abstract class LocalPlayerMixin {
    /** Ticks since a move was sent; at 20 vanilla sends one even if the player hasn't moved. */
    @Shadow
    private int positionReminder;

    /** A frame is drawn between two ticks: what the player looks at is where it is in that frame. */
    @WrapMethod(method = "raycastHitResult")
    private HitResult worldengine$lookAtShips(float partialTick, Entity camera, Operation<HitResult> original) {
        return ClientShips.lookAt(partialTick, () -> original.call(partialTick, camera));
    }

    @Inject(method = "sendPosition", at = @At("HEAD"))
    private void worldengine$tellPlaceAboard(CallbackInfo ci) {
        if (ClientRiders.tell((LocalPlayer) (Object) this)) {
            positionReminder = 20;
        }
    }

    /** Who looks out from the dry inside a hull has eyes that are used to the sea's light. */
    @ModifyReturnValue(method = "getWaterVision", at = @At("RETURN"))
    private float worldengine$seeFromHull(float vision) {
        LocalPlayer self = (LocalPlayer) (Object) this;
        return HoldWater.inHold(self) && !self.isEyeInFluid(FluidTags.WATER) ? 1 : vision;
    }
}
