package io.github.chabelabela.worldengine.mixin;

import io.github.chabelabela.worldengine.ship.ride.HoldWater;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The sea's bubbles don't lift those inside a ship's hull (M2f). */
@Mixin(BubbleColumnBlock.class)
abstract class BubbleColumnBlockMixin {
    @Inject(method = "entityInside", at = @At("HEAD"), cancellable = true)
    private void worldengine$notAboard(BlockState state, Level level, BlockPos pos, Entity entity,
            InsideBlockEffectApplier effects, boolean precise, CallbackInfo ci) {
        if (HoldWater.inHold(entity)) {
            ci.cancel();
        }
    }
}
