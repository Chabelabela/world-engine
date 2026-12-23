package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.chabelabela.worldengine.client.ship.PilotSeat;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A pilot looks around in their ship rather than in the world (M2e). */
@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {
    @WrapOperation(method = "turnPlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void worldengine$turnInShip(LocalPlayer player, double x, double y, Operation<Void> original) {
        if (!PilotSeat.turn(player, x, y)) {
            original.call(player, x, y);
        }
    }
}
