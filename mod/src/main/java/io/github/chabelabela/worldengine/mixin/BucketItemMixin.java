package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.chabelabela.worldengine.ship.ride.ShipUse;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;

/** No liquid is poured into a ship's plot: the water aboard isn't kept in blocks. */
@Mixin(BucketItem.class)
abstract class BucketItemMixin {
    @WrapMethod(method = "emptyContents")
    private boolean worldengine$notAboard(LivingEntity user, Level level, BlockPos pos, BlockHitResult hit,
            Operation<Boolean> original) {
        return ShipUse.pours(level, pos, user) && original.call(user, level, pos, hit);
    }
}
