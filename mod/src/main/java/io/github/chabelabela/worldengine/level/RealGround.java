package io.github.chabelabela.worldengine.level;

import com.mojang.serialization.DynamicOps;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.far.FarTile;
import io.github.chabelabela.worldengine.far.LookList;
import io.github.chabelabela.worldengine.far.TileKey;
import io.github.chabelabela.worldengine.level.ChunkLooks.Cell;
import io.github.chabelabela.worldengine.nativebridge.FarColumns;
import io.github.chabelabela.worldengine.nativebridge.SeamCrossing;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;

/**
 * What the chunks that have been there at some time look like from above, for all levels of the far terrain (M4e), kept
 * with the world: in region files as Minecraft's, one folder a planet, whose "chunks" are tiles. Tiles nobody has been
 * to aren't there. Thread-safe.
 */
final class RealGround implements AutoCloseable {
    /** Tiles kept in memory, each up to 20 KB, most of them next to nothing. */
    private static final int KEPT = 2_048;

    private static final class Entry {
        /** Null until it is loaded; then {@link #loaded} is done. */
        RealTile tile;
        final CompletableFuture<RealTile> loaded = new CompletableFuture<>();
        final List<Consumer<RealTile>> waiting = new ArrayList<>();
        boolean dirty;
    }

    /** A cell of a tile, 0 to 63 each way. */
    record Place(TileKey tile, int x, int z) {
    }

    private final Map<Long, Entry> tiles = new LinkedHashMap<>(64, 0.75F, true);
    private final Map<Integer, SimpleRegionStorage> storages = new HashMap<>();
    private final DynamicOps<Tag> ops;
    private final Consumer<TileKey> changed;

    /** {@code changed} hears of every tile that now looks different, on any thread. */
    RealGround(Path folder, ResourceKey<Level> dimension, HolderLookup.Provider registries, boolean sync,
            Consumer<TileKey> changed) {
        this.ops = registries.createSerializationContext(NbtOps.INSTANCE);
        this.changed = changed;
        for (int body = 0; body < Planets.ALL.size(); body++) {
            String name = Planets.ALL.get(body).name();
            storages.put(body, new SimpleRegionStorage(new RegionStorageInfo("world engine", dimension, "far " + name),
                    folder.resolve(name), DataFixers.getDataFixer(), sync, DataFixTypes.CHUNK));
        }
    }

    /** Where a tile is in its planet's files: faces next to each other, coarser levels after finer ones. */
    private static ChunkPos slot(TileKey key) {
        int across = key.planet().cells() / FarColumns.TILE;
        return new ChunkPos(key.face().id() * across + key.x(), 2 * across - (2 * across >> key.level()) + key.z());
    }

    private Entry entry(TileKey key) {
        synchronized (tiles) {
            Entry there = tiles.get(key.pack());
            if (there != null) {
                return there;
            }
            Entry entry = new Entry();
            tiles.put(key.pack(), entry);
            storages.get(key.body()).read(slot(key)).whenComplete((tag, failure) -> {
                if (failure != null) {
                    WorldEngineMod.LOGGER.error("World Engine could not read what the ground of {} looks like", key,
                            failure);
                }
                loaded(entry, tag);
            });
            if (tiles.size() > KEPT) {
                forgetOne();
            }
            return entry;
        }
    }

    private void loaded(Entry entry, Optional<CompoundTag> tag) {
        synchronized (entry) {
            entry.tile = tag == null || tag.isEmpty() ? new RealTile() : RealTile.load(tag.get(), ops);
            entry.waiting.forEach(update -> update.accept(entry.tile));
            entry.waiting.clear();
        }
        entry.loaded.complete(entry.tile);
    }

    private void forgetOne() {
        for (Iterator<Map.Entry<Long, Entry>> all = tiles.entrySet().iterator(); all.hasNext();) {
            Map.Entry<Long, Entry> oldest = all.next();
            if (oldest.getValue().loaded.isDone()) {
                all.remove();
                save(TileKey.unpack(oldest.getKey()), oldest.getValue());
                return;
            }
        }
    }

    /** Takes in what a chunk looks like: the one at ({@code chunkX}, {@code chunkZ}) of a face, from its corner. */
    void put(PlanetSpec planet, PlanetFace face, int chunkX, int chunkZ, ChunkLooks looks) {
        int body = Planets.ALL.indexOf(planet);
        for (int level = 0; level <= TileKey.top(planet); level++) {
            int beyond = level - ChunkLooks.WHOLE;
            int middle = beyond > 0 ? 1 << beyond - 1 : 0;
            int mask = beyond > 0 ? (1 << beyond) - 1 : 0;
            if ((chunkX & mask) != middle || (chunkZ & mask) != middle) {
                continue; // cells this large stand for another chunk
            }
            int cells = Math.max(ChunkLooks.ACROSS >> level, 1);
            int x0 = (chunkX << ChunkLooks.WHOLE) >> level;
            int z0 = (chunkZ << ChunkLooks.WHOLE) >> level;
            int at = level;
            TileKey key = new TileKey(body, face, level, x0 / FarColumns.TILE, z0 / FarColumns.TILE);
            Entry entry = entry(key);
            Consumer<RealTile> update = tile -> {
                boolean news = false;
                Set<TileKey> also = new LinkedHashSet<>();
                for (int z = 0; z < cells; z++) {
                    for (int x = 0; x < cells; x++) {
                        int i = x0 + x & FarColumns.TILE - 1;
                        int j = z0 + z & FarColumns.TILE - 1;
                        if (tile.set(i, j, looks.cell(at, x, z))) {
                            news = true;
                            seenFrom(key, i, j, also);
                        }
                    }
                }
                if (news) {
                    entry.dirty = true;
                    changed.accept(key);
                    also.forEach(changed);
                }
            };
            synchronized (entry) {
                if (entry.tile == null) {
                    entry.waiting.add(update);
                } else {
                    update.accept(entry.tile);
                }
            }
        }
    }

    /** Adds the tiles beside {@code key} that have its cell ({@code x}, {@code z}) in the frame around their own. */
    private static void seenFrom(TileKey key, int x, int z, Set<TileKey> all) {
        if (x > 0 && x < FarColumns.TILE - 1 && z > 0 && z < FarColumns.TILE - 1) {
            return;
        }
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                Place beside = place(key, x + dx, z + dz);
                if (beside != null && !beside.tile.equals(key)) {
                    all.add(beside.tile);
                }
            }
        }
    }

    /**
     * Where cell ({@code x}, {@code z}) of a tile is, which may be one of those around it: -1 and 64. Beyond a face's
     * edge it is on the next one; null beyond its corners.
     */
    static Place place(TileKey key, int x, int z) {
        long i = (long) key.x() * FarColumns.TILE + x;
        long j = (long) key.z() * FarColumns.TILE + z;
        PlanetSpec planet = key.planet();
        int cells = planet.cells() >> key.level();
        PlanetFace face = key.face();
        if (i < 0 || j < 0 || i >= cells || j >= cells) {
            if ((i < 0 || i >= cells) && (j < 0 || j >= cells)) {
                return null;
            }
            double cell = key.cell();
            SeamCrossing there = PlanetTerrain.folder().fold(planet.cells(), face, (i + 0.5) * cell, (j + 0.5) * cell,
                    0, 0, 0);
            if (there == null) {
                return null;
            }
            face = PlanetFace.fromId(there.face());
            i = Math.clamp((long) Math.floor(there.x() / cell), 0, cells - 1);
            j = Math.clamp((long) Math.floor(there.z() / cell), 0, cells - 1);
        }
        return new Place(new TileKey(key.body(), face, key.level(), (int) i / FarColumns.TILE,
                (int) j / FarColumns.TILE), (int) i % FarColumns.TILE, (int) j % FarColumns.TILE);
    }

    /** {@code made} with what is known of the real ground in place of the generator's. */
    CompletableFuture<FarTile> onto(TileKey key, FarTile made) {
        Map<TileKey, CompletableFuture<RealTile>> needed = new HashMap<>();
        needed.put(key, entry(key).loaded);
        Place[] places = new Place[FarTile.COLUMNS];
        for (int z = -1; z <= FarColumns.TILE; z++) {
            boolean edge = z < 0 || z == FarColumns.TILE;
            for (int x = -1; x <= FarColumns.TILE; x += edge ? 1 : FarColumns.TILE + 1) {
                Place place = place(key, x, z);
                places[FarTile.index(x, z)] = place;
                if (place != null) {
                    needed.computeIfAbsent(place.tile, tile -> entry(tile).loaded);
                }
            }
        }
        return CompletableFuture.allOf(needed.values().toArray(CompletableFuture[]::new)).thenApply(done -> {
            if (needed.values().stream().allMatch(tile -> tile.join().isEmpty())) {
                return made;
            }
            LookList looks = new LookList(made.looks());
            byte[] cells = made.cells().clone();
            short[] heights = made.heights().clone();
            byte[] hollow = made.hollow().clone();
            byte[] crown = made.crown().clone();
            RealTile own = needed.get(key).join();
            for (int z = -1; z <= FarColumns.TILE; z++) {
                for (int x = -1; x <= FarColumns.TILE; x++) {
                    int index = FarTile.index(x, z);
                    Place place = places[index];
                    boolean within = x >= 0 && x < FarColumns.TILE && z >= 0 && z < FarColumns.TILE;
                    Cell cell = within ? own.get(x, z)
                            : place == null ? null : needed.get(place.tile).join().get(place.x, place.z);
                    if (cell != null) {
                        cells[index] = (byte) looks.index(cell.look());
                        heights[index] = (short) cell.height();
                        hollow[index] = (byte) cell.hollow();
                        crown[index] = (byte) cell.crown();
                    }
                }
            }
            return new FarTile(looks.all(), cells, heights, hollow, crown);
        });
    }

    /** Writes down whatever is new. */
    void save() {
        List<Map.Entry<Long, Entry>> all;
        synchronized (tiles) {
            all = new ArrayList<>(tiles.entrySet());
        }
        all.forEach(entry -> save(TileKey.unpack(entry.getKey()), entry.getValue()));
    }

    private void save(TileKey key, Entry entry) {
        CompoundTag tag;
        synchronized (entry) {
            if (!entry.dirty) {
                return;
            }
            entry.dirty = false;
            tag = entry.tile.save(ops);
        }
        storages.get(key.body()).write(slot(key), tag).exceptionally(failure -> {
            WorldEngineMod.LOGGER.error("World Engine could not write down what the ground of {} looks like", key,
                    failure);
            return null;
        });
    }

    /** Writes down whatever is new, and waits until that is done. */
    @Override
    public void close() {
        List<Entry> all;
        synchronized (tiles) {
            all = new ArrayList<>(tiles.values());
        }
        all.forEach(entry -> entry.loaded.join());
        save();
        for (SimpleRegionStorage storage : storages.values()) {
            try {
                storage.synchronize(true).join();
                storage.close();
            } catch (IOException e) {
                WorldEngineMod.LOGGER.error("World Engine could not close its files of the far terrain", e);
            }
        }
    }
}
