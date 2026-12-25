package io.github.chabelabela.worldengine.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.api.commands.RenderPass;
import java.util.EnumMap;
import java.util.Map;
import java.util.OptionalLong;

/**
 * How long the GPU takes for what this mod draws in a frame. It is only measured while somebody looks
 * ({@link WorldEngineDebugEntry}): the GPU writes down when it begins and ends each part, and tells some frames later.
 */
public final class GpuTimes {
    /** What is measured, each in a render pass or a part of one. */
    public enum Part { GROUND, AIR, CLOUDS }

    /** So many frames may be on their way at once. If all are, the next isn't measured. */
    private static final int FRAMES = 4;
    /** How much a new time counts in the average. */
    private static final double NEW = 0.1;
    /** So many nanoseconds after somebody looked last it stops. */
    private static final long LOOKS = 1_000_000_000L;

    private static final Map<Part, GpuTimes> PARTS = new EnumMap<>(Part.class);
    private static long looked;
    private static boolean looking;

    private final GpuQueryPool stamps = RenderSystem.getDevice().createTimestampQueryPool(2 * FRAMES);
    private final boolean[] awaited = new boolean[FRAMES];
    /** The frame that is measured now, or -1. */
    private int now = -1;
    private double millis = Double.NaN;

    private GpuTimes() {
    }

    /** Somebody wants to know: from the next frame on it is measured, for a while. */
    public static void look() {
        looked = System.nanoTime();
        looking = true;
    }

    /** Milliseconds a frame takes for {@code part} on average, or NaN if that isn't known. */
    public static double millis(Part part) {
        GpuTimes times = PARTS.get(part);
        return times == null ? Double.NaN : times.millis;
    }

    /** {@code part} begins in {@code pass}. */
    public static void begin(RenderPass pass, Part part) {
        if (!looking) {
            return;
        }
        if (System.nanoTime() - looked > LOOKS) {
            looking = false;
            PARTS.values().forEach(times -> times.stamps.close());
            PARTS.clear();
            return;
        }
        PARTS.computeIfAbsent(part, p -> new GpuTimes()).begin(pass);
    }

    /** {@code part} ends in {@code pass}, the one it began in. */
    public static void end(RenderPass pass, Part part) {
        GpuTimes times = PARTS.get(part);
        if (times != null && times.now >= 0) {
            pass.writeTimestamp(times.stamps, 2 * times.now + 1);
            times.awaited[times.now] = true;
            times.now = -1;
        }
    }

    private void begin(RenderPass pass) {
        now = -1;
        for (int i = 0; i < FRAMES; i++) {
            if (awaited[i]) {
                read(i);
            }
            if (!awaited[i] && now < 0) {
                now = i;
            }
        }
        if (now >= 0) {
            pass.writeTimestamp(stamps, 2 * now);
        }
    }

    private void read(int i) {
        OptionalLong[] times = stamps.getValues(2 * i, 2);
        if (times[0].isEmpty() || times[1].isEmpty()) {
            return;
        }
        awaited[i] = false;
        double took = (times[1].getAsLong() - times[0].getAsLong())
                * (double) RenderSystem.getDevice().getDeviceInfo().timestampPeriod() / 1.0E6;
        millis = Double.isNaN(millis) ? took : millis + (took - millis) * NEW;
    }
}
