package io.github.chabelabela.worldengine.client.far;

import io.github.chabelabela.worldengine.WorldEngineMod;
import java.lang.reflect.Method;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Other mods that draw land beyond the render distance draw it flat, as the level is. Where the planet is drawn round
 * they pause, and go on as they were set where it isn't: in other dimensions, and if a player turns the far terrain
 * off. Distant Horizons is asked to, Voxy is held back in {@code VoxyRenderSystemMixin}.
 */
public final class OtherHorizons {
    private static final String DISTANT_HORIZONS = "distanthorizons";

    private static boolean ours;
    private static boolean asked;

    private OtherHorizons() {
    }

    /** Whether World Engine draws the land beyond the render distance now. */
    public static boolean ours() {
        return ours;
    }

    /** Tells the others each frame whether World Engine draws the land beyond the render distance. */
    static void update(boolean now) {
        ours = now;
        if (now != asked && FabricLoader.getInstance().isModLoaded(DISTANT_HORIZONS)) {
            asked = askDistantHorizons(now) ? now : asked;
        }
    }

    /**
     * Has Distant Horizons draw nothing and make no distant chunks, or go back to what its player chose. By reflection,
     * as it needn't be there. False if it isn't ready yet.
     */
    private static boolean askDistantHorizons(boolean pause) {
        try {
            String api = "com.seibel.distanthorizons.api.";
            Object configs = Class.forName(api + "DhApi$Delayed").getField("configs").get(null);
            if (configs == null) {
                return false;
            }
            Object[] values = {
                    call(api + "interfaces.config.client.IDhApiGraphicsConfig",
                            call(api + "interfaces.config.IDhApiConfig", configs, "graphics"), "renderingEnabled"),
                    call(api + "interfaces.config.both.IDhApiWorldGenerationConfig",
                            call(api + "interfaces.config.IDhApiConfig", configs, "worldGenerator"),
                            "enableDistantWorldGeneration")};
            Class<?> type = Class.forName(api + "interfaces.config.IDhApiConfigValue");
            for (Object value : values) {
                if (pause) {
                    type.getMethod("setValue", Object.class).invoke(value, false);
                } else {
                    type.getMethod("clearValue").invoke(value);
                }
            }
            WorldEngineMod.LOGGER.info("Distant Horizons {}", pause ? "pauses while the planet is drawn round" : "goes on");
        } catch (ReflectiveOperationException | LinkageError e) {
            WorldEngineMod.LOGGER.warn("Distant Horizons can't be asked to pause; its land may show through the planet", e);
        }
        return true;
    }

    private static Object call(String type, Object on, String name) throws ReflectiveOperationException {
        Method method = Class.forName(type).getMethod(name);
        return method.invoke(on);
    }
}
