package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chabelabela.worldengine.client.ship.RiderLooks;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The figure in the inventory stands upright, however the ship lies that its player is aboard (M2e). */
@Mixin(InventoryScreen.class)
abstract class InventoryScreenMixin {
    @ModifyReturnValue(method = "extractRenderState(Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/client/renderer/entity/state/EntityRenderState;",
            at = @At("RETURN"))
    private static EntityRenderState worldengine$upright(EntityRenderState state) {
        RiderLooks.forgetLean(state);
        return state;
    }
}
