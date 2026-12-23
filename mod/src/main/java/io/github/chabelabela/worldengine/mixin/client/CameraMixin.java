package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.client.ship.PilotSeat;
import io.github.chabelabela.worldengine.ship.ride.RideEyes;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The camera of a player aboard a tilted ship leans with them (M2d, {@link RideEyes}); a pilot's is fixed to their ship,
 * or sees it from outside (M2e, {@link PilotSeat#view}).
 */
@Mixin(Camera.class)
abstract class CameraMixin {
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
    protected abstract void move(float forwards, float up, float right);

    @Shadow
    private float getMaxZoom(float distance) {
        throw new AssertionError();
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
        PilotSeat.View view = PilotSeat.view(entity, partialTick, Mth.lerp(partialTick, eyeHeightOld, eyeHeight),
                detached, minecraft.options.getCameraType().isMirrored());
        if (view == null) {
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
            move(-ClientShips.seeThrough(() -> getMaxZoom(view.distance())), 0, 0);
        }
    }
}
