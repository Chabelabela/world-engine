package io.github.chabelabela.worldengine.mixin.client;

import io.github.chabelabela.worldengine.client.ship.ParticlesAboard;
import net.minecraft.client.particle.Particle;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A particle can be drawn elsewhere than where it is (M2d, {@link ParticlesAboard}). */
@Mixin(Particle.class)
abstract class ParticleMixin implements ParticlesAboard.Placed {
    @Shadow
    protected double xo;
    @Shadow
    protected double yo;
    @Shadow
    protected double zo;
    @Shadow
    protected double x;
    @Shadow
    protected double y;
    @Shadow
    protected double z;

    /** The light it is drawn in, or -1 for that of where it is. */
    @Unique
    private int worldengine$light = -1;

    @Override
    public Vec3 worldengine$old() {
        return new Vec3(xo, yo, zo);
    }

    @Override
    public Vec3 worldengine$now() {
        return new Vec3(x, y, z);
    }

    @Override
    public void worldengine$put(Vec3 old, Vec3 now, int light) {
        xo = old.x;
        yo = old.y;
        zo = old.z;
        x = now.x;
        y = now.y;
        z = now.z;
        worldengine$light = light;
    }

    @Inject(method = "getLightCoords", at = @At("HEAD"), cancellable = true)
    private void worldengine$shipLight(float partialTick, CallbackInfoReturnable<Integer> cir) {
        if (worldengine$light != -1) {
            cir.setReturnValue(worldengine$light);
        }
    }
}
