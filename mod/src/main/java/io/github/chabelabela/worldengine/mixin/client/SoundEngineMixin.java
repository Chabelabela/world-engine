package io.github.chabelabela.worldengine.mixin.client;

import io.github.chabelabela.worldengine.client.ship.PlotSound;
import java.util.Map;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The sounds of a ship's blocks go along with the ship while they last (M2d). */
@Mixin(SoundEngine.class)
abstract class SoundEngineMixin {
    @Shadow
    @Final
    private Map<SoundInstance, ChannelAccess.ChannelHandle> instanceToChannel;

    @Inject(method = "tickInGameSound", at = @At("TAIL"))
    private void worldengine$goAlong(CallbackInfo ci) {
        instanceToChannel.forEach((sound, channel) -> {
            // Vanilla moves those that tick itself.
            if (sound instanceof PlotSound plot && plot.worldengine$inPlot()
                    && !(sound instanceof TickableSoundInstance)) {
                Vec3 at = new Vec3(sound.getX(), sound.getY(), sound.getZ());
                channel.execute(c -> c.setSelfPosition(at));
            }
        });
    }
}
