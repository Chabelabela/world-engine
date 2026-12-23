package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chabelabela.worldengine.client.ship.RiderLooks;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Entities aboard a ship are lit by its light: dark in its hold, bright by its torches (M2d). */
@Mixin(EntityRenderer.class)
abstract class EntityRendererMixin {
    @ModifyReturnValue(method = "getPackedLightCoords", at = @At("RETURN"))
    private int worldengine$lightInShip(int light, Entity entity, float partialTick) {
        return RiderLooks.light(entity, light, partialTick);
    }
}
