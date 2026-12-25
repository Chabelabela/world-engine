package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.planet.LocalTime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** A shaderpack, with Iris, takes the time of day for the one where the camera is ({@link UniverseTime}). */
@Pseudo
@Mixin(targets = {"net.irisshaders.iris.uniforms.WorldTimeUniforms",
        "net.irisshaders.iris.uniforms.HardcodedCustomUniforms"}, remap = false)
abstract class IrisWorldTimeMixin {
    @ModifyReturnValue(method = "getWorldDayTime", at = @At("RETURN"), require = 0)
    private static int worldengine$localTime(int time) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null || !UniverseTime.isUniverse(level)) {
            return time;
        }
        return (int) Math.floorMod(UniverseTime.localTicks(level, minecraft.gameRenderer.mainCamera().position(),
                level.getDefaultClockTime()), (long) LocalTime.MINECRAFT_DAY);
    }
}
