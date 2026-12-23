package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.chabelabela.worldengine.client.ship.ParticlesAboard;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.QuadParticleGroup;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Particles of ships' blocks are drawn at the ships (M2d, {@link ParticlesAboard}). */
@Mixin(QuadParticleGroup.class)
abstract class QuadParticleGroupMixin {
    @WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/culling/Frustum;pointInFrustum(DDD)Z"))
    private boolean worldengine$seenAtShip(Frustum frustum, double x, double y, double z,
            Operation<Boolean> original) {
        Vec3 at = Plots.toWorld(Minecraft.getInstance().level, new Vec3(x, y, z));
        return original.call(frustum, at.x, at.y, at.z);
    }

    @WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/particle/SingleQuadParticle;extract(Lnet/minecraft/client/renderer/state/level/QuadParticleRenderState;Lnet/minecraft/client/Camera;F)V"))
    private void worldengine$drawAtShip(SingleQuadParticle particle, QuadParticleRenderState state, Camera camera,
            float partialTick, Operation<Void> original) {
        ParticlesAboard.draw(Minecraft.getInstance().level, (ParticlesAboard.Placed) particle,
                () -> original.call(particle, state, camera, partialTick));
    }
}
