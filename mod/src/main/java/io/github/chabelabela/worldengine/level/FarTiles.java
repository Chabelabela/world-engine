package io.github.chabelabela.worldengine.level;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.far.FarPayloads;
import io.github.chabelabela.worldengine.far.FarTile;
import io.github.chabelabela.worldengine.far.TileKey;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends clients the tiles of the far terrain they ask for (M4). They are made in the background and kept for a while,
 * since players near each other want the same. Clients get so many a tick and no more. All of it on the server's
 * thread, but for the making.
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

    /** The running server's, or null if it has no universe or nobody asked yet. */
    private static FarTiles instance;

    private final FarTileMaker maker;
    private final ExecutorService workers;
    private final Map<Long, CompletableFuture<FarTile>> tiles = new LinkedHashMap<>(64, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, CompletableFuture<FarTile>> eldest) {
            return size() > KEPT;
        }
    };
    private final Map<UUID, ArrayDeque<Long>> waiting = new HashMap<>();

    private FarTiles(FarTileMaker maker) {
        this.maker = maker;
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
                instance.send(server);
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (instance != null) {
                instance.waiting.remove(handler.player.getUUID());
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            if (instance != null) {
                instance.workers.shutdownNow();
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
            instance = new FarTiles(new FarTileMaker(biomes, universe.getSeed()));
        }
        return instance;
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
                workers));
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
                }
            }
        }
    }
}
