package io.github.chabelabela.worldengine.level;

import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.planet.SeamBand;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Looks at chunks from above (M4e) once they are loaded, and again some time after a block in them has changed, a few in
 * every tick, and tells {@link RealGround}. Server thread only.
 */
final class ChunkWatch {
    /** Ticks after the first change in a chunk until it is looked at. */
    private static final int DELAY = 40;
    /** Nanoseconds a tick spent on this, but for a chunk that takes longer. */
    private static final long A_TICK = 1_500_000;

    private final ServerLevel level;
    private final RealGround real;
    private final Long2ObjectLinkedOpenHashMap<LevelChunk> waiting = new Long2ObjectLinkedOpenHashMap<>();
    private final Long2ObjectLinkedOpenHashMap<Change> changed = new Long2ObjectLinkedOpenHashMap<>();

    /**
     * A chunk with changes, and when it is to be looked at. By then the level may not hand it out any more: a busy server
     * takes its time from there to unloading it.
     */
    private record Change(LevelChunk chunk, long due) {
    }

    ChunkWatch(ServerLevel level, RealGround real) {
        this.level = level;
        this.real = real;
    }

    void loaded(LevelChunk chunk) {
        waiting.put(chunk.getPos().pack(), chunk);
    }

    void changed(LevelChunk chunk) {
        long pos = chunk.getPos().pack();
        if (!changed.containsKey(pos)) {
            changed.put(pos, new Change(chunk, level.getGameTime() + DELAY));
        }
    }

    /** The last look at a chunk, if there is still a reason for one. */
    void unloaded(LevelChunk chunk) {
        long pos = chunk.getPos().pack();
        boolean different = changed.remove(pos) != null;
        if (waiting.remove(pos) != null || different) {
            look(chunk);
        }
    }

    void tick() {
        while (!changed.isEmpty() && changed.get(changed.firstLongKey()).due <= level.getGameTime()) {
            LevelChunk chunk = changed.removeFirst().chunk;
            waiting.put(chunk.getPos().pack(), chunk);
        }
        long end = System.nanoTime() + A_TICK;
        while (!waiting.isEmpty() && System.nanoTime() < end) {
            look(waiting.removeFirst());
        }
    }

    private void look(LevelChunk chunk) {
        int x = chunk.getPos().getMinBlockX();
        int z = chunk.getPos().getMinBlockZ();
        PlanetHit hit = Planets.at(x, z);
        SeamBand band = hit == null ? PlanetTerrain.bands().at(x, z) : null;
        if (hit == null && band == null) {
            return;
        }
        ChunkLooks looks = ChunkLooks.of(chunk);
        if (band != null) {
            // What is in a band is the same as on the face it is a copy of, where there may be no chunk yet.
            looks = looks.onTwin(band, x, z);
            int[] twin = band.twinBlock(x, z);
            hit = Planets.at(twin[0], twin[1]);
        }
        real.put(hit.planet(), hit.cell().face(), hit.cell().x() >> 4, hit.cell().z() >> 4, looks);
    }
}
