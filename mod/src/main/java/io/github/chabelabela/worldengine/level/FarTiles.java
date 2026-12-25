package io.github.chabelabela.worldengine.level;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.far.FarPayloads;
import io.github.chabelabela.worldengine.far.FarTile;
import io.github.chabelabela.worldengine.far.TileKey;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Sends clients the tiles of the far terrain they ask for (M4). They are made in the background and kept for a while,
 * since players near each other want the same. Clients get so many a tick and no more. Where chunks have been, tiles
 * show those ({@link RealGround}), and when they change clients are told. All of it on the server's thread, but for the
 * making.
 */
public final class FarTiles {
    /** Tiles kept, each about 13 KB. */
    private static final int KEPT = 1_024;
    /** Tiles one player gets in a tick: at about 1 KB each, 160 KB a second at most. */
    static final int A_TICK = 8;
    /** The same for the player whose computer the server runs on. */
    private static final int A_TICK_AT_HOME = 64;
    /** Tiles a player may be waiting for. Whoever asks for more isn't heard. */
    public static final int MOST_WAITING = 512;
    /** Ticks from one time that clients are told what has changed to the next. */
    private static final int TELL = 40;

    /** The running server's, or null if it has no universe or nobody asked yet. */
    private static FarTiles instance;

    private final FarTileMaker maker;
    private final RealGround real;
    private final ChunkWatch watch;
    private final ExecutorService workers;
    private final Map<Long, CompletableFuture<FarTile>> tiles = new LinkedHashMap<>(64, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, CompletableFuture<FarTile>> eldest) {
            return size() > KEPT;
        }
    };
    private final Map<UUID, ArrayDeque<Long>> waiting = new HashMap<>();
    /** Tiles that look different from when they were made. */
    private final Queue<Long> changed = new ConcurrentLinkedQueue<>();
    /** Tiles that clients may have. */
    private final LongOpenHashSet sent = new LongOpenHashSet();
    /** Those of them that have changed. */
    private final LongLinkedOpenHashSet news = new LongLinkedOpenHashSet();

    private FarTiles(ServerLevel universe, FarTileMaker maker) {
        this.maker = maker;
        MinecraftServer server = universe.getServer();
        Path folder = DimensionType.getStorageFolder(universe.dimension(), server.getWorldPath(LevelResource.ROOT))
                .resolve("worldengine-far");
        real = new RealGround(folder, universe.dimension(), universe.registryAccess(), server.forceSynchronousWrites(),
                key -> changed.add(key.pack()));
        watch = new ChunkWatch(universe, real);
        int threads = Math.clamp(Runtime.getRuntime().availableProcessors() / 4, 1, 4);
        workers = Executors.newFixedThreadPool(threads, work -> {
            Thread thread = new Thread(work, "World Engine far terrain");
            thread.setDaemon(true);
            thread.setPriority(Thread.MIN_PRIORITY + 1);
            return thread;
        });
    }

    /** Registers the server's events. Call once, from the mod initializer, if the native core is there. */
    public static void register() {
        ServerPlayNetworking.registerGlobalReceiver(FarPayloads.Ask.TYPE, (payload, context) -> {
            FarTiles tiles = of(context.server());
            if (tiles != null) {
                tiles.ask(context.player(), payload.keys());
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (instance != null) {
                instance.watch.tick();
                instance.tell(server);
                instance.send(server);
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (instance != null) {
                instance.waiting.remove(handler.player.getUUID());
            }
        });
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, isNew) -> {
            FarTiles tiles = UniverseTime.isUniverse(level) ? of(level.getServer()) : null;
            if (tiles != null) {
                tiles.watch.loaded(chunk);
            }
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            if (instance != null && UniverseTime.isUniverse(level)) {
                instance.watch.unloaded(chunk);
            }
        });
        ServerLifecycleEvents.BEFORE_SAVE.register((server, flush, force) -> {
            if (instance != null) {
                instance.real.save();
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            if (instance != null) {
                instance.workers.shutdownNow();
                instance.real.close();
                instance = null;
            }
        });
    }

    /** The far terrain of {@code server}'s universe, or null if it has none. */
    static FarTiles of(MinecraftServer server) {
        ServerLevel universe = server.overworld();
        if (instance == null && UniverseTime.isUniverse(universe)
                && universe.getChunkSource().getGenerator() instanceof UniverseChunkGenerator generator
                && generator.getBiomeSource() instanceof UniverseBiomeSource biomes) {
            instance = new FarTiles(universe, new FarTileMaker(biomes, universe.getSeed()));
        }
        return instance;
    }

    /**
     * Every block that is set in a level comes by here, also those of chunks being generated, on other threads. These have
     * no chunk to be had now, and are looked at when they are loaded. Never waits for a chunk: generating may wait for us.
     */
    public static void onBlockChanged(ServerLevel level, BlockPos pos) {
        if (instance == null || !UniverseTime.isUniverse(level)) {
            return;
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk != null) {
            instance.watch.changed(chunk);
        }
    }

    private void ask(ServerPlayer player, long[] keys) {
        ArrayDeque<Long> queue = waiting.computeIfAbsent(player.getUUID(), id -> new ArrayDeque<>());
        for (long key : keys) {
            if (queue.size() < MOST_WAITING && TileKey.unpack(key) != null) {
                queue.add(key);
            }
        }
    }

    /** The tile, when it is made. */
    CompletableFuture<FarTile> tile(TileKey key) {
        return tiles.computeIfAbsent(key.pack(), packed -> CompletableFuture.supplyAsync(() -> maker.make(key),
                workers).thenCompose(made -> real.onto(key, made)));
    }

    /** Forgets tiles that have changed, and now and then tells the clients to do the same. */
    private void tell(MinecraftServer server) {
        for (Long key = changed.poll(); key != null; key = changed.poll()) {
            tiles.remove(key);
            if (sent.remove(key.longValue())) {
                news.add(key.longValue());
            }
        }
        if (news.isEmpty() || server.getTickCount() % TELL != 0) {
            return;
        }
        while (!news.isEmpty()) {
            long[] keys = new long[Math.min(news.size(), FarPayloads.MOST_KEYS)];
            for (int i = 0; i < keys.length; i++) {
                keys[i] = news.removeFirstLong();
            }
            FarPayloads.Changed payload = new FarPayloads.Changed(keys);
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (ServerPlayNetworking.canSend(player, FarPayloads.Changed.TYPE)) {
                    ServerPlayNetworking.send(player, payload);
                }
            }
        }
    }

    private void send(MinecraftServer server) {
        for (Iterator<Map.Entry<UUID, ArrayDeque<Long>>> all = waiting.entrySet().iterator(); all.hasNext();) {
            Map.Entry<UUID, ArrayDeque<Long>> one = all.next();
            ServerPlayer player = server.getPlayerList().getPlayer(one.getKey());
            if (player == null || one.getValue().isEmpty()) {
                all.remove();
                continue;
            }
            int most = server.isSingleplayerOwner(player.nameAndId()) ? A_TICK_AT_HOME : A_TICK;
            // Twice as many are being made as may be sent, so that the next tick finds some ready.
            int seen = 0;
            int sent = 0;
            for (Iterator<Long> keys = one.getValue().iterator(); keys.hasNext() && seen < 2 * most && sent < most; seen++) {
                long key = keys.next();
                CompletableFuture<FarTile> tile = tile(TileKey.unpack(key));
                if (!tile.isDone()) {
                    continue;
                }
                keys.remove();
                sent++;
                if (tile.isCompletedExceptionally()) {
                    tiles.remove(key);
                    WorldEngineMod.LOGGER.error("World Engine could not make far terrain tile {}", TileKey.unpack(key),
                            tile.exceptionNow());
                } else {
                    ServerPlayNetworking.send(player, new FarPayloads.Tile(key, tile.join()));
                    this.sent.add(key);
                }
            }
        }
    }
}
