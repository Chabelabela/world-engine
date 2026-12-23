package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Cracks in ships' blocks are as far away as the ship is, not its plot (M2d). */
@Mixin(LevelExtractor.class)
abstract class LevelExtractorMixin {
    @WrapOperation(method = "extractBlockDestroyAnimation", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/core/BlockPos;distToCenterSqr(DDD)D"))
    private double worldengine$distanceToShip(BlockPos pos, double x, double y, double z,
            Operation<Double> original) {
        Vec3 plot = Vec3.atCenterOf(pos);
        Vec3 at = Plots.toWorld(Minecraft.getInstance().level, plot);
        return at == plot ? original.call(pos, x, y, z) : at.distanceToSqr(x, y, z);
    }

    /** Vanilla draws only who is in a part of the world that is drawn; whoever is aboard a ship is drawn with it. */
    @WrapOperation(method = "isEntityVisible", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;isSectionCompiledAndVisible(Lnet/minecraft/core/BlockPos;J)Z"))
    private boolean worldengine$aboard(LevelRenderer renderer, BlockPos pos, long fade, Operation<Boolean> original,
            Entity entity) {
        return original.call(renderer, pos, fade) || Riding.ship(entity) != 0;
    }
}
