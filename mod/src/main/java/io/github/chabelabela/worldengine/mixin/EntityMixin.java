package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import io.github.chabelabela.worldengine.ship.ride.RideEyes;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.PositionPath;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Ships stop, hold up and carry entities (M2d, {@link ShipRides}). */
@Mixin(Entity.class)
abstract class EntityMixin implements Riding.Holder {
    @Shadow
    public Optional<BlockPos> mainSupportingBlockPos;
    @Shadow
    public boolean horizontalCollision;
    @Shadow
    private boolean onGroundNoBlocks;

    @Shadow
    public abstract Level level();

    @Unique
    private Riding worldengine$riding;

    @Override
    public Riding worldengine$riding() {
        return worldengine$riding;
    }

    @Override
    public void worldengine$setRiding(Riding riding) {
        worldengine$riding = riding;
    }

    @WrapOperation(method = "move", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;collide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 worldengine$collideWithShips(Entity self, Vec3 delta, Operation<Vec3> original,
            @Local(argsOnly = true) LocalRef<Vec3> wanted) {
        return ShipRides.collide(self, delta, movement -> original.call(self, movement), wanted::set);
    }

    /** A wall of a turned ship isn't along the world's x or z, so vanilla can't tell from those that it was hit. */
    @Inject(method = "move", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD, ordinal = 1,
            target = "Lnet/minecraft/world/entity/Entity;horizontalCollision:Z", shift = At.Shift.AFTER))
    private void worldengine$stoppedByShip(MoverType type, Vec3 delta, CallbackInfo ci) {
        if (worldengine$riding != null && worldengine$riding.stoppedAside()) {
            horizontalCollision = true;
        }
    }

    @Inject(method = "checkSupportingBlock", at = @At("HEAD"), cancellable = true)
    private void worldengine$standOnShip(boolean onGround, Vec3 movement, CallbackInfo ci) {
        if (onGround && worldengine$riding != null && worldengine$riding.standing()) {
            BlockPos support = ShipRides.findSupport((Entity) (Object) this);
            if (support != null) {
                mainSupportingBlockPos = Optional.of(support);
                onGroundNoBlocks = false;
                ci.cancel();
            }
        }
    }

    @Inject(method = "getOnPos(F)Lnet/minecraft/core/BlockPos;", at = @At("HEAD"), cancellable = true)
    private void worldengine$onShip(float offset, CallbackInfoReturnable<BlockPos> cir) {
        if (worldengine$riding != null) {
            BlockPos pos = ShipRides.onPos((Entity) (Object) this, offset);
            if (pos != null) {
                cir.setReturnValue(pos);
            }
        }
    }

    @ModifyReturnValue(method = "getInBlockState", at = @At("RETURN"))
    private BlockState worldengine$inShip(BlockState state) {
        if (worldengine$riding != null) {
            BlockPos pos = ShipRides.inPos((Entity) (Object) this);
            if (pos != null) {
                return level().getBlockState(pos);
            }
        }
        return state;
    }

    /** On a client, whatever is shown at its place in a ship stays there: world positions sent for it are older. */
    @ModifyVariable(method = "moveOrInterpolateTo(Lnet/minecraft/world/entity/PositionPath;FFZ)V", at = @At("HEAD"),
            argsOnly = true)
    private PositionPath worldengine$keepPlaceInShip(PositionPath position) {
        return worldengine$riding != null && worldengine$riding.isTold() && level().isClientSide() ? null : position;
    }

    @ModifyReturnValue(method = "getEyePosition()Lnet/minecraft/world/phys/Vec3;", at = @At("RETURN"))
    private Vec3 worldengine$lean(Vec3 eyes) {
        return RideEyes.lean((Entity) (Object) this, eyes, 1);
    }

    @ModifyReturnValue(method = "getEyePosition(F)Lnet/minecraft/world/phys/Vec3;", at = @At("RETURN"))
    private Vec3 worldengine$lean(Vec3 eyes, float partialTick) {
        return RideEyes.lean((Entity) (Object) this, eyes, partialTick);
    }

    @ModifyReturnValue(method = "getEyeY", at = @At("RETURN"))
    private double worldengine$lean(double y) {
        return RideEyes.lean((Entity) (Object) this, y);
    }
}
