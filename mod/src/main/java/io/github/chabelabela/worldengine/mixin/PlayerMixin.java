package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.chabelabela.worldengine.ship.ride.HoldWater;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import io.github.chabelabela.worldengine.ship.ride.ShipUse;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Players sneak at the edges of ships, duck under their ceilings, reach their blocks (M2d) and swim in their holds
 * (M2f).
 */
@Mixin(Player.class)
abstract class PlayerMixin {
    @ModifyReturnValue(method = "canFallAtLeast", at = @At("RETURN"))
    private boolean worldengine$sneakOnShip(boolean canFall, double deltaX, double deltaZ, double minHeight) {
        return canFall && ShipRides.canFall((Player) (Object) this, new Vec3(deltaX, 0, deltaZ), minHeight);
    }

    @ModifyReturnValue(method = "canPlayerFitWithinBlocksAndEntitiesWhen", at = @At("RETURN"))
    private boolean worldengine$fitInShip(boolean fits, Pose pose) {
        if (!fits) {
            return false;
        }
        Player self = (Player) (Object) this;
        EntityDimensions size = self.getDimensions(pose);
        return ShipRides.fits(self, size.width(), size.height());
    }

    /** How far a ship's block is, is measured in the ship: in the world it is where the ship is, not its plot. */
    @WrapMethod(method = "isWithinBlockInteractionRange")
    private boolean worldengine$reachIntoShip(BlockPos pos, double buffer, Operation<Boolean> original) {
        Player self = (Player) (Object) this;
        RideShip ship = ShipUse.seems(self) ? null : Plots.at(self.level(), pos);
        return ship == null ? original.call(pos, buffer)
                : ShipUse.reaches(self, ship, pos, self.blockInteractionRange() + buffer);
    }

    /** A swimmer who looks up rises only while there is water at their chest: in a hull, the ship's. */
    @WrapOperation(method = "travel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
    private FluidState worldengine$riseInHold(Level level, BlockPos pos, Operation<FluidState> original) {
        Player self = (Player) (Object) this;
        if (!HoldWater.inHold(self)) {
            return original.call(level, pos);
        }
        return (self.getFluidHeight(FluidTags.WATER) > 0.9 ? Fluids.WATER : Fluids.EMPTY).defaultFluidState();
    }
}
