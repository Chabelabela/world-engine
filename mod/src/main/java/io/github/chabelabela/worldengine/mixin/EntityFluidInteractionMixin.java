package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chabelabela.worldengine.ship.ride.HoldWater;
import java.util.List;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityFluidInteraction;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Whoever is inside a ship's hull is in the ship's water, not in the sea around it (M2f, {@link HoldWater}). */
@Mixin(EntityFluidInteraction.class)
abstract class EntityFluidInteractionMixin implements HoldWater.Feeling {
    @Shadow
    @Final
    private List<?> fluidTrackers;

    /** What the entity feels of a ship's water, or null while it isn't inside a hull. */
    @Unique
    private HoldWater.Felt worldengine$felt;

    @Override
    public boolean worldengine$inHold() {
        return worldengine$felt != null;
    }

    @Inject(method = "update", at = @At("HEAD"), cancellable = true)
    private void worldengine$feelShip(Entity entity, boolean ignoreCurrent, CallbackInfoReturnable<Boolean> cir) {
        worldengine$felt = entity.getFluidInteractionBox() == null ? null : HoldWater.feel(entity);
        if (worldengine$felt != null) {
            fluidTrackers.clear();
            cir.setReturnValue(worldengine$felt.height() > 0);
        }
    }

    @ModifyReturnValue(method = "getFluidHeight", at = @At("RETURN"))
    private double worldengine$heightInShip(double height, TagKey<Fluid> fluid) {
        return worldengine$felt != null && HoldWater.isWater(fluid) ? worldengine$felt.height() : height;
    }

    @ModifyReturnValue(method = "isEyeInFluid", at = @At("RETURN"))
    private boolean worldengine$eyesInShip(boolean inside, TagKey<Fluid> fluid) {
        return worldengine$felt != null && HoldWater.isWater(fluid) ? worldengine$felt.eyes() : inside;
    }

    /** The sea's currents were left as they last were. */
    @Inject(method = "applyCurrentTo", at = @At("HEAD"), cancellable = true)
    private void worldengine$noCurrent(TagKey<Fluid> fluid, Entity entity, double scale, CallbackInfo ci) {
        if (worldengine$felt != null) {
            ci.cancel();
        }
    }
}
