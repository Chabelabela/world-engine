package io.github.chabelabela.worldengine.client;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.far.FarRenderer;
import io.github.chabelabela.worldengine.client.far.FarSettings;
import io.github.chabelabela.worldengine.client.far.FarTerrain;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * What the far terrain costs, on the F3 screen for those who turn on {@code worldengine:far_terrain} there: how much is
 * drawn, and how long this client and its GPU take for it.
 */
public final class WorldEngineDebugEntry implements DebugScreenEntry {
    public static final Identifier ID = WorldEngineMod.id("far_terrain");

    private WorldEngineDebugEntry() {
    }

    public static void register() {
        DebugScreenEntries.register(ID, new WorldEngineDebugEntry());
    }

    @Override
    public void display(DebugScreenDisplayer displayer, Level level, LevelChunk clientChunk, LevelChunk serverChunk) {
        displayer.addToGroup(ID, lines());
    }

    /** What it shows, and has the GPU measured for a while. */
    public static List<String> lines() {
        GpuTimes.look();
        int[] counts = FarTerrain.counts();
        int[] drawn = FarRenderer.drawn();
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "Far terrain (%s): %d of %d tiles, %d missing, %d unmade",
                FarSettings.get().name().toLowerCase(Locale.ROOT), drawn[0], counts[3], counts[1], counts[2]));
        lines.add(String.format(Locale.ROOT, "%d triangles in %d draws, %.2f ms on the CPU", 2 * drawn[1], drawn[2],
                FarRenderer.millis()));
        lines.add("GPU: " + time("ground", GpuTimes.Part.GROUND) + ", " + time("air", GpuTimes.Part.AIR) + ", "
                + time("clouds", GpuTimes.Part.CLOUDS));
        return lines;
    }

    private static String time(String name, GpuTimes.Part part) {
        double millis = GpuTimes.millis(part);
        return Double.isNaN(millis) ? name + " -" : String.format(Locale.ROOT, "%s %.2f ms", name, millis);
    }
}
