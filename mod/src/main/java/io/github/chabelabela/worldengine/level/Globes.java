package io.github.chabelabela.worldengine.level;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.sync.SpacePayloads;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;

/**
 * Has every client that joins a universe told what its planets look like from far away ({@link Globe}; M3c), once. They
 * are worked out in the background when the first one joins.
 */
public final class Globes {
    /** The planets of the running server's universe, in the order of {@link Planets#ALL}; null before anyone needs them. */
    private static List<CompletableFuture<Globe>> globes;

    private Globes() {
    }

    /** Registers the server's events. Call once, from the mod initializer, if the native core is there. */
    public static void register() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> send(handler.player, server));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> globes = null);
    }

    private static void send(ServerPlayer player, MinecraftServer server) {
        ServerLevel universe = server.overworld();
        if (!UniverseTime.isUniverse(universe)
                || !(universe.getChunkSource().getGenerator() instanceof UniverseChunkGenerator)
                || !ServerPlayNetworking.canSend(player, SpacePayloads.Planet.TYPE)) {
            return;
        }
        if (globes == null) {
            long seed = universe.getSeed();
            globes = Planets.ALL.stream().map(planet -> CompletableFuture.supplyAsync(() -> make(planet, seed),
                    Util.backgroundExecutor())).toList();
        }
        for (int i = 0; i < globes.size(); i++) {
            int body = i;
            globes.get(i).thenAcceptAsync(globe -> {
                if (globe != null && !player.hasDisconnected()) {
                    ServerPlayNetworking.send(player, new SpacePayloads.Planet(body, globe));
                }
            }, server);
        }
    }

    private static Globe make(PlanetSpec planet, long seed) {
        try {
            long start = System.nanoTime();
            Globe globe = Globe.of(planet, seed);
            WorldEngineMod.LOGGER.debug("Worked out how {} looks from space in {} ms", planet.name(),
                    (System.nanoTime() - start) / 1_000_000);
            return globe;
        } catch (RuntimeException e) {
            WorldEngineMod.LOGGER.error("World Engine could not work out how {} looks from space", planet.name(), e);
            return null;
        }
    }
}
