package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.chabelabela.worldengine.client.space.SpacePlace;
import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.ship.Shipyard;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.RideShips;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import io.github.chabelabela.worldengine.ship.sync.PoseCodec;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.github.chabelabela.worldengine.ship.sync.SpacePayloads;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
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
    /** Ships this near to the player, in blocks, have their torches burn and their leaves drip. */
    private static final double ANIMATED = 16;

    private static final Int2ObjectMap<ClientShip> SHIPS = new Int2ObjectOpenHashMap<>();
    private static final PlotChunks PLOTS = new PlotChunks();
    private static final OrbitClock ORBIT_CLOCK = new OrbitClock();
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
    /** The ships have gone on to the next tick, but the entities haven't yet. */
    private static boolean entitiesWait;
    /** A ship that isn't there for now ({@link #seeThrough}), or null. */
    private static ClientShip seenThrough;
    /** How far through the tick whoever aims does so. */
    private static float aimAt = 1;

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
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Controls.TYPE, (payload, context) -> {
            currentLevel();
            ClientShip ship = SHIPS.get(payload.ship());
            if (ship != null) {
                ship.setControls(payload);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Slipstream.TYPE, (payload, context) -> {
            currentLevel();
            ClientShip ship = SHIPS.get(payload.ship());
            if (ship != null) {
                ship.air.tell(payload);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Gauges.TYPE, (payload, context) -> {
            currentLevel();
            ClientShip ship = SHIPS.get(payload.ship());
            if (ship != null) {
                ship.setGauges(payload);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Holds.TYPE, (payload, context) -> {
            currentLevel();
            ClientShip ship = SHIPS.get(payload.ship());
            if (ship != null) {
                ship.setHolds(payload.unpack());
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Levels.TYPE, (payload, context) -> {
            currentLevel();
            ClientShip ship = SHIPS.get(payload.ship());
            if (ship != null) {
                ship.setLevels(payload);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(SpacePayloads.Orbit.TYPE, (payload, context) -> {
            currentLevel();
            ClientShip ship = SHIPS.get(payload.ship());
            if (ship != null) {
                if (!inOrbit()) {
                    ORBIT_CLOCK.stop();
                }
                ORBIT_CLOCK.tell(payload);
                ship.tell(payload, ORBIT_CLOCK);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Parted.TYPE, (payload, context) -> parted(payload));
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Jump.TYPE, (payload, context) -> jump(payload));
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Handoff.TYPE, (payload, context) -> handOff(payload));
        PilotSeat.register();
        FlightPanel.register();
        RideShips.setClient(asked -> asked != level ? List.of() : seenThrough == null ? placed
                : placed.stream().filter(ship -> ship != seenThrough).toList());
        ClientTickEvents.START_CLIENT_TICK.register(ClientShips::advance);
        ClientTickEvents.END_CLIENT_TICK.register(ClientShips::tick);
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

    /**
     * Where in space the place {@code at} of the client's level is, {@code partialTick} of the way through the tick, if
     * it is at a ship in orbit; otherwise null.
     */
    public static SpacePlace inSpace(Vec3 at, float partialTick) {
        if (SHIPS.isEmpty() || !(at.x >= Shipyard.ORIGIN_X) || !(Plots.at(level, at.x, at.z) instanceof ClientShip ship)
                || !ship.berthed() || ship.orbit() == null) {
            return null;
        }
        SpacePlace centre = ship.orbit().at(partialTick);
        Vec3 from = ship.frame().toShip(at).subtract(ship.orbit().centre());
        return new SpacePlace(centre.body(), centre.turn().transform(new Vector3d(from.x, from.y, from.z))
                .add(centre.place()), centre.turn(), centre.clock());
    }

    /**
     * For tests: where the place {@code at} of ship {@code id} is seen from {@code camera}, as a place in ship
     * {@code other} as that is seen; null if one of them isn't.
     */
    public static Vec3 seenIn(int id, Vec3 at, int other, Vec3 camera, float partialTick) {
        ClientShip ship = SHIPS.get(id);
        ClientShip from = SHIPS.get(other);
        Vantage vantage = new Vantage(level, camera, partialTick);
        PoseTrack.Pose a = ship == null ? null : vantage.of(ship);
        PoseTrack.Pose b = from == null ? null : vantage.of(from);
        return a == null || b == null ? null : new ShipFrame(b.x(), b.y(), b.z(), b.qx(), b.qy(), b.qz(), b.qw())
                .toShip(new ShipFrame(a.x(), a.y(), a.z(), a.qx(), a.qy(), a.qz(), a.qw()).toWorld(at));
    }

    /** For tests: how many of ship {@code id}'s blocks here aren't as the server has them. */
    public static int guesses(int id) {
        ClientShip ship = SHIPS.get(id);
        return ship == null ? 0 : ship.guesses();
    }

    /** For tests: how many of ship {@code id}'s sections have meshes on the GPU (0 for no such ship). */
    public static int meshedSections(int id) {
        ClientShip ship = SHIPS.get(id);
        return ship == null ? 0 : ship.meshes().size();
    }

    /**
     * Forgets the ships if the client has changed or left its level, and returns the level (null for none). Fabric's
     * disconnect event won't do for that: it may come on the network's thread, while the ships are being drawn.
     */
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
        ClientLevel now = currentLevel();
        if (now != null) {
            SHIPS.computeIfAbsent(start.id(), id -> new ClientShip(id, PLOTS)).start(start, now);
        }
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
        } else if (ship.edits(edits, now, ticks)) {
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

    /**
     * A ship crosses a seam, and everyone aboard with it, at once and by the same move: to them, and in the picture
     * between two ticks, only the world around the ship is another.
     */
    private static void jump(ShipPayloads.Jump payload) {
        currentLevel();
        ClientShip ship = SHIPS.get(payload.ship());
        if (ship != null) {
            ship.jump(payload.jump());
            ClientRiders.jump(ship, payload.jump(), payload.jump(), level);
        }
        tellJumped();
    }

    /**
     * A ship goes into orbit or comes back. This client shows it a little behind the server, but from now on where it is
     * put, and everyone aboard with it: each stays where they are in it, and were a tick ago.
     */
    private static void handOff(ShipPayloads.Handoff payload) {
        currentLevel();
        ClientShip ship = SHIPS.get(payload.ship());
        if (ship != null) {
            ShipFrame now = ship.frame();
            ShipFrame before = ship.before();
            // Whoever is aboard another ship in orbit sees this one from there; the clock goes on as they know it.
            LocalPlayer player = Minecraft.getInstance().player;
            boolean elsewhere = player != null && Riding.ship(player) != ship.id()
                    && SHIPS.get(Riding.ship(player)) instanceof ClientShip other && other.orbit() != null;
            ship.put(payload.to(), level, !elsewhere);
            if (now != null) {
                ClientRiders.jump(ship, now.jumpTo(ship.frame()), before.jumpTo(ship.frame()), level);
            }
        }
        tellJumped();
    }

    /** A piece of a ship, which this client has just been sent, is a ship of its own from now on. */
    private static void parted(ShipPayloads.Parted payload) {
        currentLevel();
        ClientShip whole = SHIPS.get(payload.ship());
        ClientShip piece = SHIPS.get(payload.piece());
        if (whole != null && piece != null) {
            piece.partFrom(whole);
            findPlaced();
        }
        if (ClientRiders.part(whole, piece, payload.riders(), level)) {
            tellJumped();
        }
    }

    /** Whether any of the ships is in orbit. */
    private static boolean inOrbit() {
        for (ClientShip ship : SHIPS.values()) {
            if (ship.orbit() != null) {
                return true;
            }
        }
        return false;
    }

    private static void tellJumped() {
        if (ClientPlayNetworking.canSend(ShipPayloads.Jumped.TYPE)) {
            ClientPlayNetworking.send(new ShipPayloads.Jumped());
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
        ORBIT_CLOCK.tick();
        SHIPS.values().forEach(ClientShip::advance);
        findPlaced();
        entitiesWait = true;
    }

    /** The entities are about to go on to where they are at the end of this tick, as the ships have. */
    public static void entitiesMove() {
        entitiesWait = false;
    }

    // ------------------------------------------------------------------------------------------------ aiming

    /** What {@code look} sees, looking {@code partialTick} of the way through the tick, as the frame is drawn. */
    public static <T> T lookAt(float partialTick, Supplier<T> look) {
        float before = aimAt;
        aimAt = partialTick;
        try {
            return look.get();
        } finally {
            aimAt = before;
        }
    }

    /** What {@code look} sees through the ship this client's player flies. */
    public static <T> T seeThrough(Supplier<T> look) {
        seenThrough = PilotSeat.ship();
        try {
            return look.get();
        } finally {
            seenThrough = null;
        }
    }

    /**
     * How far behind the ship this client's player flies the camera can go, up to {@code distance}, if something but the
     * ship is there; {@code inLevel} tells how far that is in the level. In orbit there is nothing.
     */
    public static float roomBehind(float distance, UnaryOperator<Float> inLevel) {
        ClientShip ship = PilotSeat.ship();
        return ship != null && ship.berthed() ? distance : seeThrough(() -> inLevel.apply(distance));
    }

    /**
     * Where {@code ship} is for whoever aims at it now: with the entities, which go on to the next tick after the ships
     * do, or between ticks where the frame shows it.
     */
    static ShipFrame aimFrame(ClientShip ship) {
        if (entitiesWait) {
            return ship.before();
        }
        PoseTrack.Pose pose = aimAt == 1 ? null : ship.track.at(aimAt);
        return pose == null ? ship.frame()
                : new ShipFrame(pose.x(), pose.y(), pose.z(), pose.qx(), pose.qy(), pose.qz(), pose.qw());
    }

    // ------------------------------------------------------------------------------------------------ blocks

    /** The ship whose plot has {@code pos}, or null. */
    private static ClientShip at(BlockPos pos) {
        int plot = SHIPS.isEmpty() ? -1 : Shipyard.plotAt(pos.getX(), pos.getZ());
        if (plot >= 0) {
            for (ClientShip ship : SHIPS.values()) {
                if (Shipyard.plotAt(ship.anchor().getX(), ship.anchor().getZ()) == plot) {
                    return ship;
                }
            }
        }
        return null;
    }

    /** A block of {@code changed} was set; true if it is a ship's, which vanilla has nothing to draw of. */
    public static boolean blockChanged(ClientLevel changed, BlockPos pos) {
        ClientShip ship = changed == level ? at(pos) : null;
        if (ship == null) {
            return false;
        }
        BlockPos anchor = ship.anchor();
        ship.blockChanged(pos.getX() - anchor.getX(), pos.getY() - anchor.getY(), pos.getZ() - anchor.getZ(), changed,
                ticks);
        return true;
    }

    /** True if {@code pos} of {@code in} is in the plot of a ship this client has. */
    public static boolean isPlot(ClientLevel in, BlockPos pos) {
        return in == level && at(pos) != null;
    }

    /**
     * Moves {@code poseStack} to the block {@code pos} of a ship's plot, as that ship is drawn; false if it is in none.
     */
    public static boolean moveTo(BlockPos pos, PoseStack poseStack, Vec3 camera, float partialTick) {
        ClientShip ship = at(pos);
        PoseTrack.Pose pose = ship == null ? null : ship.track.at(partialTick);
        if (pose == null) {
            return false;
        }
        poseStack.translate(pose.x() - camera.x, pose.y() - camera.y, pose.z() - camera.z);
        poseStack.mulPose(new Matrix4f().rotation(new Quaternionf(pose.qx(), pose.qy(), pose.qz(), pose.qw())));
        BlockPos anchor = ship.anchor();
        poseStack.translate(pos.getX() - anchor.getX(), pos.getY() - anchor.getY(), pos.getZ() - anchor.getZ());
        return true;
    }

    /** The light at {@code at}, a place in {@code ship}'s frame, or -1 if it isn't known. */
    static int light(RideShip ship, Vec3 at) {
        ShipLight light = ship instanceof ClientShip client ? client.light() : null;
        if (light == null) {
            return -1;
        }
        int x = Mth.floor(at.x);
        int y = Mth.floor(at.y);
        int z = Mth.floor(at.z);
        return LightCoordsUtil.pack(light.block(x, y, z), light.sky(x, y, z));
    }

    /** What burns, drips or glitters around the player of {@code now}, in the ships near them, as in the world. */
    private static void animate(Minecraft minecraft, ClientLevel now) {
        if (minecraft.player == null || minecraft.isPaused()) {
            return;
        }
        Vec3 player = minecraft.player.position();
        for (ClientShip ship : placed) {
            if (ship.known() && ship.worldBox().inflate(ANIMATED).contains(player)) {
                BlockPos at = BlockPos.containing(ship.toPlot(ship.frame().toShip(player)));
                now.animateTick(at.getX(), at.getY(), at.getZ());
            }
        }
    }

    private static void findPlaced() {
        placed = SHIPS.values().stream().filter(ClientShip::placed).toList();
    }

    private static void tick(Minecraft minecraft) {
        ClientLevel now = currentLevel();
        ticks++;
        entitiesWait = false;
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
        animate(minecraft, now);
        for (ClientShip ship : SHIPS.values()) {
            ship.tick(now, ticks, settings, camera);
            if (!minecraft.isPaused()) {
                ship.air.tick(ship);
                ship.canopies.tick(ship);
                Plumes.tick(ship, now, minecraft.gameRenderer.mainCamera().position());
                MovingParts.tick(ship, now, minecraft.gameRenderer.mainCamera().position());
                ship.roar(minecraft.getSoundManager());
            }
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
        ORBIT_CLOCK.stop();
        placed = List.of();
        ClientRiders.clear();
        LAST_RESYNC.clear();
        RESYNC_TRIES.clear();
    }
}
