package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.commands.RenderPass;
import io.github.chabelabela.worldengine.client.OverPack;
import io.github.chabelabela.worldengine.client.PlanetSky;
import io.github.chabelabela.worldengine.client.air.CloudRenderer;
import io.github.chabelabela.worldengine.client.far.ChunkCover;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
    @Shadow
    @Final
    private LevelTargetBundle targets;
    @Shadow
    @Final
    private LevelRenderState levelRenderState;
    @Shadow
    private SkyRenderer skyRenderer;

    /** Beyond the render distance, and until a chunk is built, the far terrain is drawn in its stead (M4). */
    @WrapOperation(method = "extractSectionDrawGroups", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher$RenderSection;getSectionMesh()Lnet/minecraft/client/renderer/chunk/SectionMesh;"))
    private SectionMesh worldengine$giveWay(SectionRenderDispatcher.RenderSection section,
            Operation<SectionMesh> original) {
        BlockPos at = section.getRenderOrigin();
        return ChunkCover.draws(at.getX() >> 4, at.getZ() >> 4) ? original.call(section) : CompiledSectionMesh.EMPTY;
    }

    /** Once a shaderpack has finished its picture, the planets are drawn over its sky ({@link OverPack}). */
    @Inject(method = "render", at = @At("TAIL"))
    private void worldengine$overPack(CallbackInfo ci, @Local(argsOnly = true) CameraRenderState camera) {
        if (skyRenderer != null) {
            ((PlanetSky) skyRenderer).worldengine$overPack(levelRenderState.skyRenderState, camera);
        }
    }

    /** The planet's clouds, after all that can't be seen through and before water and glass, through which one sees them. */
    @Inject(method = "executeClassicTransparency", at = @At("HEAD"))
    private void worldengine$clouds(ChunkSectionsToRender chunks, FeatureRenderDispatcher.PreparedFrame features,
            RenderPass pass, CallbackInfo ci) {
        CloudRenderer.draw(pass);
    }

    @Inject(method = "executeOit", at = @At("HEAD"))
    private void worldengine$cloudsBeforeOit(ChunkSectionsToRender chunks,
            FeatureRenderDispatcher.PreparedFrame features, CallbackInfo ci) {
        CloudRenderer.draw(targets.main.get());
    }

    /** The outline of the ship's block the player looks at, and the cracks in it, are drawn on the ship (M2d). */
    @WrapOperation(method = {"submitBlockOutline", "submitBlockDestroyAnimation"}, at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V"))
    private void worldengine$onShip(PoseStack poseStack, double x, double y, double z, Operation<Void> original,
            @Local(argsOnly = true) LevelRenderState state, @Local BlockPos pos) {
        if (!ClientShips.moveTo(pos, poseStack, state.cameraRenderState.pos, state.worldPartialTicks)) {
            original.call(poseStack, x, y, z);
        }
    }
}
