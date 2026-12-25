package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chabelabela.worldengine.client.far.FarRenderer;
import io.github.chabelabela.worldengine.client.far.FarTerrain;
import io.github.chabelabela.worldengine.client.ship.HoldView;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.world.level.material.FogType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** From the dry inside a hull below the surface, one looks out into the sea (M2f): its fog begins outside the ship. */
@Mixin(FogRenderer.class)
abstract class FogRendererMixin {
    @ModifyReturnValue(method = "getFogType", at = @At("RETURN"))
    private FogType worldengine$seaOutside(FogType type, Camera camera) {
        return ((HoldView.Eyes) camera).worldengine$clearInSea() > 0 ? FogType.WATER : type;
    }

    @ModifyReturnValue(method = "setupFog", at = @At("RETURN"))
    private FogData worldengine$clearInShip(FogData fog, Camera camera) {
        double clear = ((HoldView.Eyes) camera).worldengine$clearInSea();
        if (clear > 0) {
            HoldView.clear(fog, clear);
        }
        if (FarTerrain.fills()) {
            // Where the chunks end, the far terrain begins (M4).
            fog.renderDistanceStart = FarRenderer.DEPTH;
            fog.renderDistanceEnd = 2 * FarRenderer.DEPTH;
        }
        return fog;
    }
}
