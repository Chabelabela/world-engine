package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Being carried by a ship isn't walking: legs, and the way the body turns, go by the movement in the ship (M2d). */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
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
