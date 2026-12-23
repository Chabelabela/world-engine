package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.ship.Shipyard;
import io.github.chabelabela.worldengine.ship.ride.RideShips;
import io.github.chabelabela.worldengine.ship.sync.PoseCodec;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.Collection;
import java.util.List;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import org.joml.Vector3d;

/**
 * The ships this client has been sent, by id: it takes the server's {@link ShipPayloads}, keeps each ship's
 * {@link ClientShip} up to date every client tick, and asks the server for a ship again when its copy has gone wrong.
 * Everything is forgotten when the client leaves the level. Render thread only, except {@link #hides}.
 */
public final class ClientShips {
    /**
     * A ship is asked for again at most this often, the wait doubling with each try (up to 32 times as long) until the
     * copy is right.
     */
    static final int RESYNC_TICKS = 40;

    private static final Int2ObjectMap<ClientShip> SHIPS = new Int2ObjectOpenHashMap<>();
    private static final PlotChunks PLOTS = new PlotChunks();
    /** The ships that are somewhere, for {@link RideShips}; worked out each tick and whenever one comes or goes. */
    private static List<ClientShip> placed = List.of();
    private static final Int2LongMap LAST_RESYNC = new Int2LongOpenHashMap();
    /** How many times each ship has been asked for since its copy was last right. */
    private static final Int2IntOpenHashMap RESYNC_TRIES = new Int2IntOpenHashMap();
    private static ClientLevel level;
    private static ShipMesher.Settings settings;
    private static long ticks;
    /** True while the client is in a World Engine universe: its shipyard is then not drawn as terrain. */
    private static volatile boolean universe;

    private ClientShips() {
    }

    /** Registers the payload handlers and the client tick. Call once, from the client initializer. */
    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Start.TYPE, (payload, context) -> start(payload));
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Sections.TYPE,
                (payload, context) -> sections(payload));
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Edits.TYPE, (payload, context) -> edits(payload));
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Poses.TYPE, (payload, context) -> poses(payload));
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Forget.TYPE, (payload, context) -> forget(payload));
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Riders.TYPE, (payload, context) -> {
            currentLevel();
            ClientRiders.riders(payload, level);
        });
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.PlaceAboard.TYPE, (payload, context) -> {
            currentLevel();
            ClientRiders.placeAboard(payload);
        });
        RideShips.setClient(asked -> asked == level ? placed : List.of());
        ClientTickEvents.START_CLIENT_TICK.register(ClientShips::advance);
        ClientTickEvents.END_CLIENT_TICK.register(ClientShips::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            clear();
            level = null;
            universe = false;
        });
    }

    /**
     * True if the block column (x, z) is in the shipyard of the universe level the client is in: ship plots are drawn
     * as ships, never as terrain. Any thread.
     */
    public static boolean hides(int x, int z) {
        return universe && x >= Shipyard.ORIGIN_X && Shipyard.plotAt(x, z) >= 0;
    }

    /**
     * The chunk at (x, z) of the plots of the ships this client has, or null ({@code ClientChunkCacheMixin}). Any
     * thread.
     */
    public static LevelChunk plotChunk(int x, int z) {
        return x < Shipyard.ORIGIN_X >> 4 ? null : PLOTS.get(x, z);
    }

    /** The ship with this id, or null. */
    static ClientShip get(int id) {
        return SHIPS.get(id);
    }

    /** The ships known to this client. */
    static Collection<ClientShip> all() {
        return SHIPS.values();
    }

    /** For tests: the ids of the ships this client has. */
    public static int[] ids() {
        return SHIPS.keySet().toIntArray();
    }

    /**
     * For tests: ship {@code id}'s copy's hash, or empty if the client doesn't have it complete, meshed and drawable.
     */
    public static java.util.OptionalLong drawnHash(int id) {
        ClientShip ship = SHIPS.get(id);
        if (ship == null || !ship.complete() || ship.meshing() || !ship.track.hasPose()) {
            return java.util.OptionalLong.empty();
        }
        return java.util.OptionalLong.of(ship.copy.hash());
    }

    /** For tests: how many of ship {@code id}'s sections have meshes on the GPU (0 for no such ship). */
    public static int meshedSections(int id) {
        ClientShip ship = SHIPS.get(id);
        return ship == null ? 0 : ship.meshes().size();
    }

    /** Forgets the ships if the client has changed level, and returns the level (null for none). */
    private static ClientLevel currentLevel() {
        ClientLevel now = Minecraft.getInstance().level;
        if (now != level) {
            clear();
            level = now;
            universe = now != null && UniverseTime.isUniverse(now);
        }
        return now;
    }

    private static void start(ShipPayloads.Start start) {
        if (currentLevel() == null) {
            return;
        }
        SHIPS.computeIfAbsent(start.id(), id -> new ClientShip(id, PLOTS)).start(start);
    }

    private static void sections(ShipPayloads.Sections sections) {
        ClientLevel now = currentLevel();
        ClientShip ship = SHIPS.get(sections.id());
        if (ship == null) {
            resync(sections.id());
        } else if (ship.sections(sections, now)) {
            resync(sections.id());
        }
    }

    private static void edits(ShipPayloads.Edits edits) {
        ClientLevel now = currentLevel();
        ClientShip ship = SHIPS.get(edits.id());
        if (ship == null) {
            resync(edits.id());
        } else if (ship.edits(edits, now)) {
            resync(edits.id());
        }
    }

    private static void poses(ShipPayloads.Poses poses) {
        currentLevel();
        for (int i = 0; i < poses.ids().length; i++) {
            int id = poses.ids()[i];
            ClientShip ship = SHIPS.get(id);
            if (ship == null) {
                resync(id);
                continue;
            }
            double[] q = PoseCodec.unpack(poses.rotations()[i]);
            ship.track.add(new PoseTrack.Pose(poses.tick(), poses.positions()[3 * i], poses.positions()[3 * i + 1],
                    poses.positions()[3 * i + 2], q[0], q[1], q[2], q[3]));
        }
    }

    private static void forget(ShipPayloads.Forget forget) {
        currentLevel();
        ClientShip ship = SHIPS.remove(forget.id());
        LAST_RESYNC.remove(forget.id());
        RESYNC_TRIES.remove(forget.id());
        if (ship != null) {
            ship.close();
            findPlaced();
        }
        ClientRiders.forget(forget.id(), level);
    }

    /**
     * Asks the server for ship {@code id} again, unless it was asked {@link #RESYNC_TICKS} ticks ago, or longer for
     * each earlier try.
     */
    private static void resync(int id) {
        int tries = RESYNC_TRIES.get(id);
        if (LAST_RESYNC.containsKey(id) && ticks - LAST_RESYNC.get(id) < (long) RESYNC_TICKS << Math.min(tries, 5)) {
            return;
        }
        LAST_RESYNC.put(id, ticks);
        RESYNC_TRIES.put(id, tries + 1);
        if (ClientPlayNetworking.canSend(ShipPayloads.Resync.TYPE)) {
            ClientPlayNetworking.send(new ShipPayloads.Resync(id));
        }
    }

    /** A client tick begins: every ship goes on to its next pose before anyone aboard moves. */
    private static void advance(Minecraft minecraft) {
        if (currentLevel() == null || SHIPS.isEmpty() || minecraft.isPaused()) {
            return;
        }
        SHIPS.values().forEach(ClientShip::advance);
        findPlaced();
    }

    private static void findPlaced() {
        placed = SHIPS.values().stream().filter(ClientShip::placed).toList();
    }

    private static void tick(Minecraft minecraft) {
        ClientLevel now = currentLevel();
        ticks++;
        if (now == null || SHIPS.isEmpty()) {
            return;
        }
        ShipMesher.Settings current = new ShipMesher.Settings(minecraft.options.ambientOcclusion().get(),
                minecraft.options.cutoutLeaves().get(), minecraft.getModelManager().getBlockStateModelSet(),
                minecraft.getModelManager().getFluidStateModelSet(), minecraft.getBlockColors());
        if (!current.equals(settings)) {
            settings = current;
            SHIPS.values().forEach(ClientShip::remeshAll);
        }
        Vector3d camera = new Vector3d(minecraft.gameRenderer.mainCamera().position().x,
                minecraft.gameRenderer.mainCamera().position().y, minecraft.gameRenderer.mainCamera().position().z);
        for (ClientShip ship : SHIPS.values()) {
            ship.tick(now, ticks, settings, camera);
            if (ship.complete()) {
                if (ship.wrong()) {
                    resync(ship.id);
                } else {
                    RESYNC_TRIES.remove(ship.id);
                }
            }
        }
    }

    private static void clear() {
        SHIPS.values().forEach(ClientShip::close);
        SHIPS.clear();
        PLOTS.clear();
        placed = List.of();
        ClientRiders.clear();
        LAST_RESYNC.clear();
        RESYNC_TRIES.clear();
    }
}
