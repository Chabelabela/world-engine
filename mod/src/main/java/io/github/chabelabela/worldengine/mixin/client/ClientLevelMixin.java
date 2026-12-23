package io.github.chabelabela.worldengine.mixin.client;

import io.github.chabelabela.worldengine.client.ship.ClientRiders;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Ships carry entities at the start of their tick, once vanilla has saved where they were the tick before (M2d). */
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
}
