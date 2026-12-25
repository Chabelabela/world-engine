package io.github.chabelabela.worldengine.client;

import io.github.chabelabela.worldengine.WorldEngineMod;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Whether Iris draws the level with a shaderpack. It then lets nothing be drawn in it that the pack has no shader for,
 * and none has one for a planet: that is drawn over the finished picture instead ({@link OverPack}).
 */
public final class ShaderPacks {
    /** Iris' own answer; null without Iris. By reflection, as it needn't be there. */
    private static final MethodHandle IN_USE = find();

    private ShaderPacks() {
    }

    public static boolean inUse() {
        if (IN_USE == null) {
            return false;
        }
        try {
            return (boolean) IN_USE.invokeExact();
        } catch (Throwable e) {
            throw new IllegalStateException("Iris doesn't tell whether a shaderpack is in use", e);
        }
    }

    private static MethodHandle find() {
        if (!FabricLoader.getInstance().isModLoaded("iris")) {
            return null;
        }
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            Object iris = lookup.findStatic(api, "getInstance", MethodType.methodType(api)).invoke();
            return lookup.findVirtual(api, "isShaderPackInUse", MethodType.methodType(boolean.class)).bindTo(iris);
        } catch (Throwable e) {
            WorldEngineMod.LOGGER.warn("Iris can't be asked for its shaderpack; with one, planets won't be seen", e);
            return null;
        }
    }
}
