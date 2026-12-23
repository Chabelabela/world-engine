package io.github.chabelabela.worldengine.mixin.client;

import io.github.chabelabela.worldengine.client.ship.ClientRiders;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The client tells where its player is aboard a ship just before the move that goes with it (M2d). */
@Mixin(LocalPlayer.class)
abstract class LocalPlayerMixin {
    /** Ticks since a move was sent; at 20 vanilla sends one even if the player hasn't moved. */
    @Shadow
    private int positionReminder;

    @Inject(method = "sendPosition", at = @At("HEAD"))
    private void worldengine$tellPlaceAboard(CallbackInfo ci) {
        if (ClientRiders.tell((LocalPlayer) (Object) this)) {
            positionReminder = 20;
        }
    }
}
