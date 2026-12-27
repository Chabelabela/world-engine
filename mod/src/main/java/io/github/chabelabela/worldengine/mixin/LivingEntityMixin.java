package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.chabelabela.worldengine.air.Air;
import io.github.chabelabela.worldengine.air.Breath;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import io.github.chabelabela.worldengine.ship.ride.Weight;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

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

    @Shadow
    public abstract boolean onClimbable();

    /** Off the top of a ladder one goes on up for a moment, which weak weight doesn't end (M5g). */
    @WrapMethod(method = "handleRelativeFrictionAndCalculateMovement")
    private Vec3 worldengine$overTheTop(Vec3 input, float friction, Operation<Vec3> original) {
        boolean climbs = onClimbable();
        Vec3 movement = original.call(input, friction);
        return climbs && movement.y > 0 && !onClimbable()
                ? Weight.overTheTop((LivingEntity) (Object) this, movement) : movement;
    }

    /** What it lacks to breathe this tick. */
    @Unique
    private Breath.Lack worldengine$lack = Breath.Lack.NONE;

    /** Where there is no air one runs out of it as under water (M5g, {@link Breath}). */
    @ModifyExpressionValue(method = "baseTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;isEyeInFluid(Lnet/minecraft/tags/TagKey;)Z"))
    private boolean worldengine$breathe(boolean water) {
        LivingEntity self = (LivingEntity) (Object) this;
        worldengine$lack = Breath.lack(self, (ServerLevel) self.level(), water);
        return worldengine$lack != Breath.Lack.NONE;
    }

    /** What helps under water doesn't in space. */
    @ModifyExpressionValue(method = "baseTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/effect/MobEffectUtil;hasWaterBreathing(Lnet/minecraft/world/entity/LivingEntity;)Z"))
    private boolean worldengine$noWaterToBreathe(boolean helps) {
        return helps && worldengine$lack != Breath.Lack.VACUUM;
    }

    @ModifyExpressionValue(method = "baseTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/damagesource/DamageSources;drown()Lnet/minecraft/world/damagesource/DamageSource;"))
    private DamageSource worldengine$notDrowned(DamageSource drowned) {
        return worldengine$lack == Breath.Lack.VACUUM
                ? Breath.vacuum((ServerLevel) ((LivingEntity) (Object) this).level()) : drowned;
    }

    @WrapWithCondition(method = "baseTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;broadcastEntityEvent(Lnet/minecraft/world/entity/Entity;B)V"))
    private boolean worldengine$noBubbles(ServerLevel level, Entity entity, byte event) {
        return worldengine$lack != Breath.Lack.VACUUM;
    }

    /** On the moon one falls as far without getting hurt as one would fall slowly. */
    @ModifyVariable(method = "causeFallDamage", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private double worldengine$fallen(double distance) {
        return Weight.fallen((LivingEntity) (Object) this, distance);
    }

    /** Wings carry nobody where there is no air. */
    @ModifyReturnValue(method = "canGlide", at = @At("RETURN"))
    private boolean worldengine$noAirToGlideOn(boolean glides) {
        LivingEntity self = (LivingEntity) (Object) this;
        return glides && Air.outside(self.level(), self.position());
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
