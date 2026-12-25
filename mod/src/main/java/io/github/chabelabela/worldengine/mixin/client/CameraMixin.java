package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.chabelabela.worldengine.client.far.FarRenderer;
import io.github.chabelabela.worldengine.client.ship.CameraRoll;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.client.ship.HoldView;
import io.github.chabelabela.worldengine.client.ship.PilotSeat;
import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.ship.ride.HoldWater;
import io.github.chabelabela.worldengine.ship.ride.RideEyes;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The camera of a player aboard a tilted ship leans with them (M2d, {@link RideEyes}); a pilot's is fixed to their ship,
 * or sees it from outside (M2e, {@link PilotSeat#view}).
 */
@Mixin(Camera.class)
abstract class CameraMixin implements HoldView.Eyes {
    /** How far through the tick the camera is. */
    @Unique
    private float worldengine$partialTick;
    @Unique
    private double worldengine$clearInSea;

    @Shadow
    @Final
    private Minecraft minecraft;
    @Shadow
    private Entity entity;
    @Shadow
    @Final
    private Quaternionf rotation;
    @Shadow
    @Final
    private Vector3f forwards;
    @Shadow
    @Final
    private Vector3f up;
    @Shadow
    @Final
    private Vector3f left;
    @Shadow
    private float xRot;
    @Shadow
    private float yRot;
    @Shadow
    private float eyeHeight;
    @Shadow
    private float eyeHeightOld;
    @Shadow
    private boolean detached;
    @Shadow
    private int matrixPropertiesDirty;

    @Shadow
    protected abstract void setPosition(Vec3 position);

    @Shadow
    public abstract Vec3 position();

    @Shadow
    protected abstract void move(float forwards, float up, float right);

    @Shadow
    private float getMaxZoom(float distance) {
        throw new AssertionError();
    }

    /** In the universe one can see as far as another planet (M4). Depth is stored so that near things don't suffer. */
    @ModifyExpressionValue(method = "update", at = @At(value = "INVOKE",
            target = "Ljava/lang/Math;max(FF)F"))
    private float worldengine$seeFar(float depth) {
        return minecraft.level != null && UniverseTime.isUniverse(minecraft.level) ? FarRenderer.DEPTH : depth;
    }

    @WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;setPosition(DDD)V"))
    private void worldengine$lean(Camera self, double x, double y, double z, Operation<Void> original,
            float partialTick) {
        double height = y - Mth.lerp(partialTick, entity.yo, entity.getY());
        Vec3 eyes = RideEyes.lean(entity, new Vec3(x, y, z), height, partialTick);
        original.call(self, eyes.x, eyes.y, eyes.z);
    }

    /** Seen from behind, the camera stays inside the ship as it is drawn. */
    @WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;getMaxZoom(F)F"))
    private float worldengine$zoomInShip(Camera self, float distance, Operation<Float> original, float partialTick) {
        return ClientShips.lookAt(partialTick, () -> original.call(self, distance));
    }

    @Inject(method = "alignWithEntity", at = @At("TAIL"))
    private void worldengine$fly(float partialTick, CallbackInfo ci) {
        worldengine$partialTick = partialTick;
        PilotSeat.View view = PilotSeat.view(entity, partialTick, Mth.lerp(partialTick, eyeHeightOld, eyeHeight),
                detached, minecraft.options.getCameraType().isMirrored());
        if (view == null) {
            double roll = CameraRoll.at(partialTick);
            if (roll != 0) {
                double side = detached && minecraft.options.getCameraType().isMirrored() ? -roll : roll;
                new Quaternionf().rotationAxis((float) side, forwards).mul(rotation, rotation);
                rotation.transform(up.set(0, 1, 0));
                rotation.transform(left.set(-1, 0, 0));
                matrixPropertiesDirty |= 3;
            }
            return;
        }
        rotation.set(view.rotation());
        rotation.transform(forwards.set(0, 0, -1));
        rotation.transform(up.set(0, 1, 0));
        rotation.transform(left.set(-1, 0, 0));
        Vec3 way = new Vec3(forwards);
        yRot = PilotSeat.yawOf(way, yRot);
        xRot = PilotSeat.pitchOf(way);
        matrixPropertiesDirty |= 3; // as setRotation does
        setPosition(view.at());
        if (view.distance() > 0) {
            move(-ClientShips.roomBehind(view.distance(), this::getMaxZoom), 0, 0);
        }
    }

    /** Inside a ship's hull, only the ship's water counts (M2f, {@link HoldView}). */
    @WrapMethod(method = "getFluidInCamera")
    private FogType worldengine$inHull(Operation<FogType> original) {
        worldengine$clearInSea = 0;
        Vec3 at = position();
        HoldWater.Place place = at == null ? null : HoldView.at(at, worldengine$partialTick);
        FogType world = original.call();
        if (place == null) {
            return world;
        }
        if (at.y < place.surface(at)) {
            return FogType.WATER;
        }
        if (world == FogType.WATER) {
            worldengine$clearInSea = HoldView.clear(place);
        }
        return FogType.NONE;
    }

    @Override
    public double worldengine$clearInSea() {
        return worldengine$clearInSea;
    }
}
