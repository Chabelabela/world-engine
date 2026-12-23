package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The outline of the ship's block the player looks at, and the cracks in it, are drawn on the ship (M2d). */
@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
    @WrapOperation(method = {"submitBlockOutline", "submitBlockDestroyAnimation"}, at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V"))
    private void worldengine$onShip(PoseStack poseStack, double x, double y, double z, Operation<Void> original,
            @Local(argsOnly = true) LevelRenderState state, @Local BlockPos pos) {
        if (!ClientShips.moveTo(pos, poseStack, state.cameraRenderState.pos, state.worldPartialTicks)) {
            original.call(poseStack, x, y, z);
        }
    }
}
