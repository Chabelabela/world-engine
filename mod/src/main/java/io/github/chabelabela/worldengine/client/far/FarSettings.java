package io.github.chabelabela.worldengine.client.far;

import io.github.chabelabela.worldengine.WorldEngineMod;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;

/** How finely this client draws far terrain (M4), kept in {@code config/worldengine-client.properties}. */
public enum FarSettings {
    /** Only what Minecraft draws, and the planets in the sky as balls. */
    OFF(0),
    LOW(256),
    /** The most that keeps a wood seen from just above within 2 million triangles. */
    NORMAL(352),
    HIGH(576);

    private static final String KEY = "farTerrain";
    /** For runs of tests: what it is until something sets it, whatever the file says. */
    private static final String PROPERTY = "worldengine.farTerrain";
    private static FarSettings now;

    /** Metres to which columns of one block are drawn ({@link Detail}). */
    final double reach;

    FarSettings(double reach) {
        this.reach = reach;
    }

    /** What it is now. */
    public static FarSettings get() {
        if (now == null) {
            String set = System.getProperty(PROPERTY);
            now = named(set != null ? set : read().getProperty(KEY));
        }
        return now;
    }

    /** Changes it for good. */
    public static void set(FarSettings to) {
        if (to == get()) {
            return;
        }
        now = to;
        if (System.getProperty(PROPERTY) != null) {
            return;
        }
        Properties all = read();
        all.setProperty(KEY, to.name().toLowerCase(Locale.ROOT));
        try (Writer writer = Files.newBufferedWriter(file())) {
            all.store(writer, "World Engine. farTerrain: off, low, normal or high");
        } catch (IOException e) {
            WorldEngineMod.LOGGER.warn("World Engine could not write {}", file(), e);
        }
    }

    static FarSettings named(String name) {
        for (FarSettings setting : values()) {
            if (setting.name().equalsIgnoreCase(name)) {
                return setting;
            }
        }
        return NORMAL;
    }

    private static Properties read() {
        Properties all = new Properties();
        if (Files.exists(file())) {
            try (Reader reader = Files.newBufferedReader(file())) {
                all.load(reader);
            } catch (IOException | IllegalArgumentException e) {
                WorldEngineMod.LOGGER.warn("World Engine could not read {}", file(), e);
            }
        }
        return all;
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("worldengine-client.properties");
    }
}
