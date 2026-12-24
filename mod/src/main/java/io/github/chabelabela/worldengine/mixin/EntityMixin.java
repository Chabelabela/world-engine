package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import io.github.chabelabela.worldengine.ship.ride.EntityKeeper;
import io.github.chabelabela.worldengine.ship.ride.HoldWater;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.RideEyes;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import io.github.chabelabela.worldengine.ship.ride.ShipUse;
import io.github.chabelabela.worldengine.ship.ride.Weight;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityFluidInteraction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.PositionPath;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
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
abstract class EntityMixin implements Riding.Holder, ShipUse.Guest, HoldWater.Feels {
    @Shadow
    public Optional<BlockPos> mainSupportingBlockPos;
    @Shadow
    public boolean horizontalCollision;
    @Shadow
    private boolean onGroundNoBlocks;
    @Shadow
    private Vec3 position;
    @Shadow
    private BlockPos blockPosition;
    @Shadow
    private float yRot;
    @Shadow
    private float xRot;
    @Shadow
    public float yRotO;
    @Shadow
    public float xRotO;

    @Shadow
    @Final
    private EntityFluidInteraction fluidInteraction;

    @Shadow
    public abstract Level level();

    @Shadow
    public abstract void setPos(Vec3 position);

    @Shadow
    protected abstract double getDefaultGravity();

    @Unique
    private Riding worldengine$riding;
    /** Where it really is, while it seems to be in a ship's plot, and which way it looks. */
    @Unique
    private Vec3 worldengine$really;
    @Unique
    private BlockPos worldengine$reallyIn;
    @Unique
    private Vec3 worldengine$seeming;
    @Unique
    private float[] worldengine$looks;

    @Override
    public Riding worldengine$riding() {
        return worldengine$riding;
    }

    @Override
    public void worldengine$setRiding(Riding riding) {
        worldengine$riding = riding;
    }

    @Override
    public HoldWater.Feeling worldengine$feeling() {
        return (HoldWater.Feeling) fluidInteraction;
    }

    @Override
    public Vec3 worldengine$really() {
        return worldengine$really;
    }

    @Override
    public void worldengine$seem(Vec3 at, float yaw, float pitch) {
        LivingEntity living = (Object) this instanceof LivingEntity l ? l : null;
        worldengine$really = position;
        worldengine$reallyIn = blockPosition;
        worldengine$looks = new float[] {yRot, xRot, yRotO, xRotO, living == null ? 0 : living.yHeadRot,
            living == null ? 0 : living.yHeadRotO};
        worldengine$seeming = at;
        // Straight into the fields: nobody is to take it for a move.
        position = at;
        blockPosition = BlockPos.containing(at);
        yRot = yRotO = yaw;
        xRot = xRotO = pitch;
        if (living != null) {
            living.yHeadRot = living.yHeadRotO = yaw;
        }
    }

    @Override
    public void worldengine$beBack() {
        Vec3 now = position;
        boolean moved = now != worldengine$seeming;
        position = worldengine$really;
        blockPosition = worldengine$reallyIn;
        yRot = worldengine$looks[0];
        xRot = worldengine$looks[1];
        yRotO = worldengine$looks[2];
        xRotO = worldengine$looks[3];
        if ((Object) this instanceof LivingEntity living) {
            living.yHeadRot = worldengine$looks[4];
            living.yHeadRotO = worldengine$looks[5];
        }
        worldengine$really = null;
        worldengine$reallyIn = null;
        worldengine$seeming = null;
        worldengine$looks = null;
        if (moved) {
            setPos(Plots.toWorld(level(), now));
        }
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
        // Vanilla takes their height from getEyeY, which has them lean already.
        return RideEyes.lean((Entity) (Object) this, eyes, 1).with(Direction.Axis.Y, eyes.y);
    }

    @ModifyReturnValue(method = "getEyePosition(F)Lnet/minecraft/world/phys/Vec3;", at = @At("RETURN"))
    private Vec3 worldengine$lean(Vec3 eyes, float partialTick) {
        return RideEyes.lean((Entity) (Object) this, eyes, partialTick);
    }

    @ModifyReturnValue(method = "getEyeY", at = @At("RETURN"))
    private double worldengine$lean(double y) {
        return RideEyes.lean((Entity) (Object) this, y);
    }

    /** Who falls round a planet with their ship has no weight, or what the ship gives them (M3c). */
    @ModifyReturnValue(method = "getGravity", at = @At("RETURN"))
    private double worldengine$weight(double usual) {
        return Weight.of((Entity) (Object) this, usual);
    }

    @Inject(method = "applyGravity", at = @At("TAIL"))
    private void worldengine$stayBehind(CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        Vec3 aside = Weight.aside(self, getDefaultGravity());
        if (aside.lengthSqr() > 0) {
            self.setDeltaMovement(self.getDeltaMovement().add(aside));
        }
    }

    /** Whoever is aboard a ship is there even where no chunk is ({@link EntityKeeper}). */
    @ModifyReturnValue(method = "isAlwaysTicking", at = @At("RETURN"))
    private boolean worldengine$aboard(boolean original) {
        return original || EntityKeeper.keeps((Entity) (Object) this);
    }

    /** To start swimming, vanilla looks for water in the world where the feet are. */
    @WrapOperation(method = "updateSwimming", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
    private FluidState worldengine$swimInHold(Level level, BlockPos pos, Operation<FluidState> original) {
        return worldengine$feeling().worldengine$inHold() ? Fluids.WATER.defaultFluidState()
                : original.call(level, pos);
    }

    /** The sea puts out no fires inside a hull. */
    @ModifyReturnValue(method = "collidedWithFluid", at = @At("RETURN"))
    private boolean worldengine$dryInHold(boolean collided) {
        return collided && !worldengine$feeling().worldengine$inHold();
    }
}
