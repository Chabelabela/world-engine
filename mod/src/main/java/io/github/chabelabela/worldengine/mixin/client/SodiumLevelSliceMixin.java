package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Sodium's chunk mesher, when Sodium is installed, sees the universe's shipyard as air too
 * ({@link RenderSectionRegionMixin}). Its slice reads every block, fluids included, through this method.
 */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.world.LevelSlice")
abstract class SodiumLevelSliceMixin {
    @ModifyReturnValue(method = "getBlockState(III)Lnet/minecraft/world/level/block/state/BlockState;",
            at = @At("RETURN"), require = 0)
    private BlockState worldengine$hideShipyard(BlockState state, int x, int y, int z) {
        return ClientShips.hides(x, z) ? Blocks.AIR.defaultBlockState() : state;
    }
}
