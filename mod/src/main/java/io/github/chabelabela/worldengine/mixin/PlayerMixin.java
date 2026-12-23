package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Players sneak at the edges of ships and duck under their ceilings (M2d). */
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
}
