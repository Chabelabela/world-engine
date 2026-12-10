package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Vanilla's chunk mesher sees the universe's shipyard as air: ships are drawn where they are, not in their plots. */
@Mixin(RenderSectionRegion.class)
abstract class RenderSectionRegionMixin {
    @ModifyReturnValue(method = "getBlockState", at = @At("RETURN"))
    private BlockState worldengine$hideShipyard(BlockState state, BlockPos pos) {
        return ClientShips.hides(pos.getX(), pos.getZ()) ? Blocks.AIR.defaultBlockState() : state;
    }

    @ModifyReturnValue(method = "getFluidState", at = @At("RETURN"))
    private FluidState worldengine$hideShipyardFluids(FluidState state, BlockPos pos) {
        return ClientShips.hides(pos.getX(), pos.getZ()) ? Fluids.EMPTY.defaultFluidState() : state;
    }
}
