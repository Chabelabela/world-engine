package io.github.chabelabela.worldengine.client.air;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import io.github.chabelabela.worldengine.client.air.Clouds.Cell;
import io.github.chabelabela.worldengine.nativebridge.NativeFar;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.util.Util;

/**
 * How dense the clouds' air is: at the moment before now, at the next one, and at the one after that, worked out in the
 * background and brought to the GPU face by face. Render thread only.
 */
final class CloudField {
    private static final int FACES = 6;
    /** The faces lie in a texture in rows of so many. */
    private static final int IN_A_ROW = 3;

    /** All clouds at one moment. */
    private static final class Moment {
        final long epoch;
        final List<CompletableFuture<ByteBuffer>> faces = new ArrayList<>();
        final GpuTexture texture;
        final GpuTextureView view;
        int uploaded;

        Moment(NativeFar core, long seed, long epoch) {
            this.epoch = epoch;
            for (int i = 0; i < FACES; i++) {
                int face = i;
                faces.add(CompletableFuture.supplyAsync(() -> core.clouds(seed, face, epoch),
                        Util.backgroundExecutor()));
            }
            var device = RenderSystem.getDevice();
            texture = device.createTexture(() -> "World Engine clouds " + epoch,
                    GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.R8_UNORM,
                    IN_A_ROW * Clouds.CELLS, FACES / IN_A_ROW * Clouds.CELLS, 1, NativeFar.CLOUD_LEVELS);
            view = device.createTextureView(texture);
        }

        /** Brings one more face to the GPU, if there is one. */
        boolean upload() {
            if (uploaded == FACES || !faces.get(uploaded).isDone()) {
                return false;
            }
            ByteBuffer bytes = faces.get(uploaded).join();
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            int from = 0;
            for (int level = 0; level < NativeFar.CLOUD_LEVELS; level++) {
                int cells = Clouds.CELLS >> level;
                encoder.writeToTexture(texture, bytes.slice(from, cells * cells), level, 0,
                        uploaded % IN_A_ROW * cells, uploaded / IN_A_ROW * cells, cells, cells);
                from += cells * cells;
            }
            uploaded++;
            return true;
        }

        double density(Cell cell) {
            return (faces.get(cell.face()).join().get(cell.z() * Clouds.CELLS + cell.x()) & 0xFF) / 255.0;
        }

        void close() {
            faces.forEach(face -> face.cancel(false));
            view.close();
            texture.close();
        }
    }

    private final NativeFar core;
    private final long seed;
    private final List<Moment> moments = new ArrayList<>();
    private long now;
    private double part;

    CloudField(NativeFar core, long seed) {
        this.core = core;
        this.seed = seed;
    }

    long seed() {
        return seed;
    }

    /** Takes in what time it is, and gets what is needed for it, and soon will be. */
    void at(double ticks) {
        now = (long) Math.floor(ticks / Clouds.MOMENT);
        part = ticks / Clouds.MOMENT - now;
        moments.removeIf(moment -> {
            boolean over = moment.epoch < now || moment.epoch > now + 2;
            if (over) {
                moment.close();
            }
            return over;
        });
        for (long epoch = now; epoch <= now + 2; epoch++) {
            // The last can wait until the others are there.
            if (find(epoch) == null && (epoch < now + 2 || ready())) {
                moments.add(new Moment(core, seed, epoch));
            }
        }
    }

    private Moment find(long epoch) {
        for (Moment moment : moments) {
            if (moment.epoch == epoch) {
                return moment;
            }
        }
        return null;
    }

    /** Whether the clouds of now are on the GPU. */
    boolean ready() {
        Moment before = find(now);
        Moment after = find(now + 1);
        return before != null && after != null && before.uploaded == FACES && after.uploaded == FACES;
    }

    /** Brings a face to the GPU: not all at once, as that would take long. */
    void upload() {
        for (long epoch = now; epoch <= now + 2; epoch++) {
            Moment moment = find(epoch);
            if (moment != null && moment.upload()) {
                return;
            }
        }
    }

    /** The clouds of the moment before now, and of the next. */
    GpuTextureView view(boolean next) {
        return find(next ? now + 1 : now).view;
    }

    /** How much of the way from the one moment to the next has gone by. */
    double part() {
        return part;
    }

    /** How dense the air in a cell is now. */
    double density(Cell cell) {
        return find(now).density(cell) * (1 - part) + find(now + 1).density(cell) * part;
    }

    void close() {
        moments.forEach(Moment::close);
        moments.clear();
    }
}
