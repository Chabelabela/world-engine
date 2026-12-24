package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.chabelabela.worldengine.level.Outside;
import io.github.chabelabela.worldengine.level.UniverseTime;
import java.util.function.Consumer;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.level.Level;
import net.minecraft.world.timeline.Timeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The universe level's timelines run on local time ({@link UniverseTime}; M1f), and high up its sky is that of space
 * ({@link Outside}; M3c).
 */
@Mixin(EnvironmentAttributeSystem.class)
abstract class EnvironmentAttributeSystemMixin {
    @WrapOperation(method = "addDynamicLayers", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/core/HolderSet;forEach(Ljava/util/function/Consumer;)V"))
    private static void worldengine$localTimelines(HolderSet<Timeline> timelines, Consumer<Holder<Timeline>> addEach,
            Operation<Void> original, @Local(argsOnly = true) EnvironmentAttributeSystem.Builder builder,
            @Local(argsOnly = true) Level level) {
        if (UniverseTime.isUniverse(level)) {
            UniverseTime.addTimelineLayers(builder, timelines, level.clockManager(), level);
        } else {
            original.call(timelines, addEach);
        }
    }

    /** After the weather, which stays below. */
    @Inject(method = "addDynamicLayers", at = @At("TAIL"))
    private static void worldengine$space(EnvironmentAttributeSystem.Builder builder, Level level, CallbackInfo ci) {
        if (UniverseTime.isUniverse(level)) {
            Outside.addLayers(builder, level);
        }
    }
}
