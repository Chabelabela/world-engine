package io.github.chabelabela.worldengine.mixin;

import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipHit;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Arrows stick in ships and go along with them (M2d). */
@Mixin(AbstractArrow.class)
abstract class AbstractArrowMixin {
    @Shadow
    private BlockState lastState;

    /** The block of a ship it sticks in, in the ship's plot, or null. */
    @Unique
    private BlockPos worldengine$stuckIn;

    @Inject(method = "onHitBlock", at = @At("TAIL"))
    private void worldengine$stickInShip(BlockHitResult hit, CallbackInfo ci) {
        AbstractArrow self = (AbstractArrow) (Object) this;
        RideShip ship = hit instanceof ShipHit && !self.level().isClientSide()
                ? Plots.at(self.level(), hit.getBlockPos()) : null;
        if (ship != null) {
            worldengine$stuckIn = hit.getBlockPos();
            ShipRides.stick(self, ship);
        }
    }

    /** Vanilla looks for the block around the arrow, where the world has none. */
    @Inject(method = "shouldFall", at = @At("HEAD"), cancellable = true)
    private void worldengine$stay(CallbackInfoReturnable<Boolean> cir) {
        if (worldengine$stuckIn == null) {
            return;
        }
        AbstractArrow self = (AbstractArrow) (Object) this;
        if (Riding.ship(self) != 0 && self.level().getBlockState(worldengine$stuckIn) == lastState) {
            cir.setReturnValue(false);
        } else {
            worldengine$stuckIn = null;
            ShipRides.leave(self);
            cir.setReturnValue(true);
        }
    }
}
