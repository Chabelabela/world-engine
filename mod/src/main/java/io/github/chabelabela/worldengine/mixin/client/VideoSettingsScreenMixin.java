package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chabelabela.worldengine.client.far.FarOption;
import java.util.Arrays;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** How finely the far terrain is drawn is set among what else makes a picture better or faster. */
@Mixin(VideoSettingsScreen.class)
abstract class VideoSettingsScreenMixin {
    @ModifyReturnValue(method = "qualityOptions", at = @At("RETURN"))
    private static OptionInstance<?>[] worldengine$addFarTerrain(OptionInstance<?>[] options) {
        OptionInstance<?>[] more = Arrays.copyOf(options, options.length + 1);
        more[options.length] = FarOption.button();
        return more;
    }
}
