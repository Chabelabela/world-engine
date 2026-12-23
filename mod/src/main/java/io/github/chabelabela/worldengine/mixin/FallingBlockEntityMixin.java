package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.chabelabela.worldengine.ship.ride.ShipUse;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.FallingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Sand that falls on a ship becomes a block of the ship, not of the world around it (M2d). */
@Mixin(FallingBlockEntity.class)
abstract class FallingBlockEntityMixin {
    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/item/FallingBlockEntity;blockPosition()Lnet/minecraft/core/BlockPos;"))
    private BlockPos worldengine$landInShip(BlockPos pos) {
        FallingBlockEntity self = (FallingBlockEntity) (Object) this;
        BlockPos landed = self.onGround() ? ShipUse.landedIn(self) : null;
        return landed == null ? pos : landed;
    }
}
