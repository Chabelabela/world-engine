package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import io.github.chabelabela.worldengine.ship.ride.Weight;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Being carried by a ship isn't walking: legs, and the way the body turns, go by the movement in the ship (M2d). In orbit
 * one floats (M3c, {@link Weight}).
 */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
    @Shadow
    protected boolean jumping;

    @WrapMethod(method = "travelInAir")
    private void worldengine$float(Vec3 input, Operation<Void> original) {
        if (!Weight.travel((LivingEntity) (Object) this, input, jumping)) {
            original.call(input);
        }
    }

    /** Who floats pushes off as they go up, without a jump. */
    @ModifyReturnValue(method = "getJumpPower(F)F", at = @At("RETURN"))
    private float worldengine$noJump(float power) {
        return Weight.floats((LivingEntity) (Object) this) ? 0 : power;
    }

    @Unique
    private Vec3 worldengine$carried() {
        Riding riding = ((Riding.Holder) this).worldengine$riding();
        return riding == null ? Vec3.ZERO : riding.carried();
    }

    @ModifyExpressionValue(method = {"tick", "calculateEntityAnimation"}, at = @At(value = "FIELD",
            opcode = Opcodes.GETFIELD, target = "Lnet/minecraft/world/entity/LivingEntity;xo:D"))
    private double worldengine$carriedX(double xo) {
        return xo + worldengine$carried().x;
    }

    @ModifyExpressionValue(method = "calculateEntityAnimation", at = @At(value = "FIELD",
            opcode = Opcodes.GETFIELD, target = "Lnet/minecraft/world/entity/LivingEntity;yo:D"))
    private double worldengine$carriedY(double yo) {
        return yo + worldengine$carried().y;
    }

    @ModifyExpressionValue(method = {"tick", "calculateEntityAnimation"}, at = @At(value = "FIELD",
            opcode = Opcodes.GETFIELD, target = "Lnet/minecraft/world/entity/LivingEntity;zo:D"))
    private double worldengine$carriedZ(double zo) {
        return zo + worldengine$carried().z;
    }

    /** A trapdoor above a ship's ladder is climbed if it lines up with the ladder in the ship. */
    @ModifyExpressionValue(method = "onClimbable", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;blockPosition()Lnet/minecraft/core/BlockPos;"))
    private BlockPos worldengine$climbInShip(BlockPos pos) {
        BlockPos inShip = ShipRides.inPos((LivingEntity) (Object) this);
        return inShip == null ? pos : inShip;
    }
}
