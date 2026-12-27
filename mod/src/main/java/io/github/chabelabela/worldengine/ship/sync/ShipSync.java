package io.github.chabelabela.worldengine.ship.sync;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.nativebridge.ShipHolds;
import io.github.chabelabela.worldengine.nativebridge.ShipMass;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.ship.ShipGeometry;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.Ships;
import io.github.chabelabela.worldengine.ship.Shipyard;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.HostRiders;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.SeamJump;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * Keeps every player near a ship supplied with a copy of its blocks and with where it is (ADR 0001, option B), however
 * far they are from its plot. Run by the level's {@code ShipHost}, on the server thread:
 * <ul>
 *   <li>Every {@link #TRACK_TICKS} ticks, and the tick after a ship is added, a player who has come within their view
 *       distance of a ship gets {@link ShipPayloads.Start}, the ship's blocks in {@link ShipPayloads.Sections} parts of
 *       about {@link #PART_BYTES}, and its pose; one who has gone {@link #HYSTERESIS} blocks beyond it gets
 *       {@link ShipPayloads.Forget}.
 *   <li>The server keeps its own {@link ShipCopy} of each ship someone sees. Block changes in its plot (every change
 *       sent to clients passes through {@link #onBlockUpdated}) are compared with it once a tick, and what changed goes
 *       out as {@link ShipPayloads.Edits}, with the block entities' update tags. Its plot chunks are kept loaded and
 *       ticking meanwhile, so its blocks work and their changes are seen.
 *   <li>Each tick, the ships that moved go out in one {@link ShipPayloads.Poses} per player, and then, for each ship,
 *       those aboard who moved in it, in {@link ShipPayloads.Riders}, and how the water in its hull stands, in
 *       {@link ShipPayloads.Holds} and {@link ShipPayloads.Levels}.
 * </ul>
 * A ship in orbit is in its plot, and seen by those who are there with it, and by everyone else as far as they are from
 * it in space ({@link SpaceSight}); from orbit, up to {@link #CLEAR} metres away. Where it is in space goes out as
 * {@link SpacePayloads.Orbit} only when it isn't where they work out by themselves that it is.
 *
 * <p>A player who changes level is dropped at once with {@link #forgetViewer}: their client forgot every ship, whatever
 * this sync last knew.
 */
public final class ShipSync {
    /**
     * A ship that comes into sight farther away than this is sent once its plot has loaded, without the server waiting
     * for it; whoever is nearer may be aboard, and gets it at once.
     */
    public static final double AT_ONCE = 16;
    /** How often who sees which ship is checked. */
    public static final int TRACK_TICKS = 10;
    /** A player stops seeing a ship this many blocks beyond their view distance. */
    public static final double HYSTERESIS = 16;
    /** Sections go out in parts of about this many bytes. */
    public static final int PART_BYTES = 256 * 1024;
    /**
     * A player gets a given ship again on request at most this often: half the client's own spacing of its requests (40
     * ticks), so that network jitter never makes the server drop one.
     */
    public static final int RESYNC_TICKS = 20;
    /** A tick's changes to a ship go out in {@link ShipPayloads.Edits} of at most this many blocks. */
    public static final int EDITS_PER_PAYLOAD = 4096;
    /** How often viewers are told of the water aboard, and by how much it must have moved: 2 mm. */
    static final int LEVEL_TICKS = 2;
    /** A ship's strain is told from so many percent on, and only as exactly as this. */
    private static final int STRAINED = 50;
    private static final int STRAIN_STEP = 5;
    private static final int LEVEL_CHANGE = 4;
    /** Those who sit in a ship are told how it lies in the water this often if that changed, and this often anyway. */
    private static final int GAUGE_TICKS = 4;
    private static final int GAUGE_AGAIN_TICKS = 40;
    /**
     * Where a ship in orbit is goes out again at most every 2 ticks, if it is this far off from where the last word of it
     * leads (metres, metres per second, radians, times home's gravity, seconds), and every 40 ticks anyway.
     */
    static final int ORBIT_TICKS = 2;
    static final int ORBIT_AGAIN_TICKS = 40;
    private static final double ORBIT_PLACE = 0.5;
    /** The same if someone sees it from elsewhere: then it isn't all of space that is off, but it alone. */
    private static final double ORBIT_NEAR = 0.05;
    /** While engines burn, a pilot goes by its speed: how much is left of a planned burn, and what orbit it makes. */
    private static final double ORBIT_SPEED = 0.3;
    private static final double ORBIT_TURN = 0.002;
    private static final double ORBIT_PULL = 0.01;
    private static final double ORBIT_SECONDS = 0.2;
    /** From orbit, ships are seen this far, whatever the view distance: nothing is in the way, nor to be loaded. */
    public static final double CLEAR = 1_000;
    /** The ticket on seen ships' plot chunks is renewed this often; it lasts twice as long. */
    static final int TICKET_REFRESH_TICKS = 20;

    /** Who can see ships: a player, or a GameTest's stand-in. */
    public interface Viewer {
        UUID id();

        /** Where the viewer is, in the host's level. */
        Vec3 position();

        /** How far, in blocks, the viewer sees ships. */
        double viewDistance();

        void send(CustomPacketPayload payload);
    }

    /**
     * The players in {@code level} whose client has World Engine, each seeing ships as far as they see chunks: their
     * view distance, capped by the server's, as chunks are sent.
     */
    public static Collection<Viewer> players(ServerLevel level) {
        int serverChunks = level.getServer().getPlayerList().getViewDistance();
        List<Viewer> players = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            if (ServerPlayNetworking.canSend(player, ShipPayloads.Start.TYPE)) {
                players.add(new PlayerViewer(player, level,
                        16.0 * Mth.clamp(player.requestedViewDistance(), 2, Math.max(2, serverChunks))));
            }
        }
        return players;
    }

    /** A player, seen from {@code level}: nothing is sent once they are in another level. */
    private record PlayerViewer(ServerPlayer player, ServerLevel level, double viewDistance) implements Viewer {
        @Override
        public UUID id() {
            return player.getUUID();
        }

        @Override
        public Vec3 position() {
            return player.position();
        }

        @Override
        public void send(CustomPacketPayload payload) {
            if (!player.hasDisconnected() && player.level() == level) {
                ServerPlayNetworking.send(player, payload);
            }
        }
    }

    /** A ship someone sees: the server's copy of it, who sees it, and what is still to send. */
    private static final class Watched {
        final ShipRecord ship;
        final ShipCopy copy;
        final Set<UUID> viewers = new HashSet<>();
        /** The tick each viewer last asked for this ship again. */
        final Object2LongOpenHashMap<UUID> lastResync = new Object2LongOpenHashMap<>();
        final LongLinkedOpenHashSet dirty = new LongLinkedOpenHashSet();
        /** Who is aboard, by entity id, as the viewers were last told. */
        final Int2ObjectMap<ShipPayloads.Rider> riders = new Int2ObjectOpenHashMap<>();
        ShipMotion sent;
        ShipPayloads.Controls controls;
        ShipPayloads.Slipstream slipstream;
        /** The spaces inside it and their levels, as the viewers were last told. */
        ShipPayloads.Holds holds;
        /** Where it is in space, as the viewers were last told, and in which tick; null while it isn't in orbit. */
        SpacePayloads.Orbit orbit;
        long orbitTold;
        /** Whether someone sees it who isn't aboard, but in orbit too or on the ground. */
        boolean fromOutside;

        Watched(ShipRecord ship, ShipCopy copy) {
            this.ship = ship;
            this.copy = copy;
            this.sent = ship.motion();
            this.controls = controlsOf(ship);
            this.slipstream = ShipPayloads.Slipstream.of(ship);
            this.holds = ShipPayloads.Holds.of(ship.id(), ship.holds());
        }
    }

    private final ServerLevel level;
    private final Ships ships;
    private final Supplier<Collection<Viewer>> viewers;
    private final TicketType ticket;
    /** What those who sit in ships were last told. */
    private Map<UUID, ShipPayloads.Gauges> gauges = Map.of();
    private final Int2ObjectMap<Watched> watched = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectMap<Watched> watchedByPlot = new Int2ObjectOpenHashMap<>();
    private final Map<UUID, Viewer> known = new HashMap<>();
    private long ticks;
    private boolean trackNext;
    private SpaceClock clock = SpaceClock.START;
    private double warp = 1;

    /**
     * Syncs {@code ships}, whose plots are in {@code level}, to {@code viewers} (asked every {@link #TRACK_TICKS}
     * ticks). {@code ticket} keeps seen ships' plot chunks loaded and ticking; null for none.
     */
    public ShipSync(ServerLevel level, Ships ships, Supplier<Collection<Viewer>> viewers, TicketType ticket) {
        this.level = level;
        this.ships = ships;
        this.viewers = viewers;
        this.ticket = ticket;
    }

    /** A block in the level changed: if it is part of a ship someone sees, it is compared next tick. */
    public void onBlockUpdated(BlockPos pos) {
        int plot = Shipyard.plotAt(pos.getX(), pos.getZ());
        if (plot < 0) {
            return;
        }
        Watched w = watchedByPlot.get(plot);
        if (w == null) {
            return;
        }
        BlockPos anchor = w.ship.anchor();
        w.dirty.add(ShipCells.pack(pos.getX() - anchor.getX(), pos.getY() - anchor.getY(),
                pos.getZ() - anchor.getZ()));
    }

    /** Sends what changed in the ships' plots so far, rather than with the next {@link #tick}. */
    public void sendChanges() {
        for (Watched w : watched.values()) {
            flush(w);
        }
    }

    /** A ship was added: who sees it is checked next tick rather than up to {@link #TRACK_TICKS} later. */
    public void added() {
        trackNext = true;
    }

    /** Sends the ships just added to whoever sees them, rather than with the next {@link #tick}. */
    public void sendAdded() {
        if (trackNext) {
            trackNext = false;
            track();
        }
    }

    /**
     * {@code ship} crosses a seam by {@code jump}: everyone who sees it is told at once, before anything that comes of
     * it. Who sees it is checked again next tick.
     */
    public void jump(ShipRecord ship, SeamJump jump) {
        trackNext = true;
        Watched w = watched.get(ship.id());
        if (w == null) {
            return;
        }
        w.sent = jump.move(w.sent);
        for (UUID viewer : w.viewers) {
            Viewer v = known.get(viewer);
            if (v != null) {
                v.send(new ShipPayloads.Jump(ship.id(), jump));
            }
        }
    }

    /**
     * {@code ship} goes to {@code to} at once, where it has nothing to do with where it was: into orbit or back.
     * Everyone who sees it is told at once, as for {@link #jump}.
     */
    public void handOff(ShipRecord ship, ShipMotion to) {
        trackNext = true;
        Watched w = watched.get(ship.id());
        if (w == null) {
            return;
        }
        w.sent = to;
        if (to.x() < Shipyard.ORIGIN_X) {
            w.orbit = null;
        }
        for (UUID viewer : w.viewers) {
            Viewer v = known.get(viewer);
            if (v != null) {
                v.send(new ShipPayloads.Handoff(ship.id(), to));
            }
        }
    }

    /**
     * {@code ship} goes into orbit about {@code body}, moving so in space at {@code clock}: everyone who sees it is told
     * before it is handed off, so that they never see it in orbit without knowing where.
     */
    public void toOrbit(ShipRecord ship, int body, ShipMotion motion, SpaceClock clock, double warp) {
        Watched w = watched.get(ship.id());
        if (w != null) {
            tellOrbit(w, orbitOf(ship, body, motion, clock, warp));
        }
    }

    /**
     * {@code piece} was a piece of {@code ship} until now, and {@code riders} are aboard it: everyone who sees the ship is
     * sent the piece, and told that it goes on from where they see the ship, before they are told that its blocks aren't
     * there any more.
     */
    public void part(ShipRecord ship, ShipRecord piece, List<Entity> riders) {
        trackNext = true;
        Watched w = watched.get(ship.id());
        if (w == null) {
            return;
        }
        Watched other = new Watched(piece, read(piece));
        if (piece.orbit() == null) {
            other.sent = w.sent; // they are shown it where they see the ship, and told next where it is
        } // else it is at its own plot, and so are its riders
        other.fromOutside = true;
        w.fromOutside = true;
        other.viewers.addAll(w.viewers);
        watched.put(piece.id(), other);
        watchedByPlot.put(piece.plot(), other);
        if (ticket != null) {
            keepPlotLoaded(piece);
        }
        w.orbit = null; // where its centre of mass is has changed: they are told that next
        ShipPayloads.Parted parted = new ShipPayloads.Parted(ship.id(), piece.id(),
                riders.stream().mapToInt(Entity::getId).toArray());
        for (UUID viewer : w.viewers) {
            Viewer v = known.get(viewer);
            if (v != null) {
                sendShip(v, other);
                v.send(parted);
            }
        }
        for (int id : parted.riders()) {
            ShipPayloads.Rider rider = w.riders.remove(id);
            if (rider != null) {
                other.riders.put(id, rider);
            }
        }
    }

    /** Whether {@code viewer} has been sent ship {@code id}, and not told to forget it. */
    public boolean sees(UUID viewer, int id) {
        Watched w = watched.get(id);
        return w != null && w.viewers.contains(viewer);
    }

    /** Ship {@code id} is gone: everyone who saw it forgets it. */
    public void removed(int id) {
        Watched w = watched.remove(id);
        if (w == null) {
            return;
        }
        watchedByPlot.remove(w.ship.plot());
        for (UUID viewer : w.viewers) {
            Viewer v = known.get(viewer);
            if (v != null) {
                v.send(new ShipPayloads.Forget(id));
            }
        }
    }

    /**
     * {@code viewer}'s client asks for ship {@code id} again, its copy having gone wrong: it gets the ship afresh, read
     * from the plot, at most once every {@link #RESYNC_TICKS} ticks for each ship. If the server's own copy had gone
     * wrong too, every other viewer of the ship gets it afresh as well.
     */
    public void resync(UUID viewer, int id) {
        Watched w = watched.get(id);
        Viewer v = known.get(viewer);
        if (w == null || v == null || !w.viewers.contains(viewer)) {
            return;
        }
        if (w.lastResync.containsKey(viewer) && ticks - w.lastResync.getLong(viewer) < RESYNC_TICKS) {
            return;
        }
        w.lastResync.put(viewer, ticks);
        flush(w);
        Watched fresh = new Watched(w.ship, read(w.ship));
        fresh.viewers.addAll(w.viewers);
        fresh.lastResync.putAll(w.lastResync);
        fresh.sent = w.sent;
        fresh.controls = w.controls;
        fresh.slipstream = w.slipstream;
        fresh.holds = w.holds;
        fresh.orbit = w.orbit;
        fresh.orbitTold = w.orbitTold;
        fresh.fromOutside = w.fromOutside;
        fresh.riders.putAll(w.riders);
        watched.put(id, fresh);
        watchedByPlot.put(w.ship.plot(), fresh);
        boolean everyone = fresh.copy.hash() != w.copy.hash();
        for (UUID other : fresh.viewers) {
            Viewer o = known.get(other);
            if (o != null && (everyone || other.equals(viewer))) {
                sendShip(o, fresh);
            }
        }
    }

    /**
     * One server tick, after the ships and those aboard ({@code riders}) have moved. {@code clock} is what the clocks
     * said when the ships were as they are now, and {@code warp} how much faster than usual time goes in orbit.
     */
    public void tick(HostRiders riders, SpaceClock clock, double warp) {
        ticks++;
        this.clock = clock;
        this.warp = warp;
        if (trackNext || ticks % TRACK_TICKS == 1) {
            trackNext = false;
            track();
        }
        sendChanges();
        sendPoses();
        for (Watched w : watched.values()) {
            sendRiders(w, riders.aboard(w.ship.id()));
            sendControls(w);
            sendSlipstream(w);
            sendHolds(w);
            sendOrbit(w);
        }
        sendGauges(riders.seats());
        if (ticket != null && ticks % TICKET_REFRESH_TICKS == 0) {
            for (Watched w : watched.values()) {
                keepPlotLoaded(w.ship);
            }
        }
    }

    /** The ids of the ships {@code viewer} has been sent and not told to forget. */
    public Set<Integer> seenBy(UUID viewer) {
        Set<Integer> seen = new HashSet<>();
        for (Watched w : watched.values()) {
            if (w.viewers.contains(viewer)) {
                seen.add(w.ship.id());
            }
        }
        return seen;
    }

    /** The server's copy of ship {@code id}, or null if no one sees it. */
    public ShipCopy copyOf(int id) {
        Watched w = watched.get(id);
        return w == null ? null : w.copy;
    }

    /**
     * {@code viewer} has changed level, so their client has forgotten every ship: they are dropped from every ship they
     * saw, without a {@link ShipPayloads.Forget}, and are sent them afresh when they next come within sight of one.
     */
    public void forgetViewer(UUID viewer) {
        known.remove(viewer);
        var it = watched.values().iterator();
        while (it.hasNext()) {
            Watched w = it.next();
            if (w.viewers.remove(viewer)) {
                w.lastResync.removeLong(viewer);
                if (w.viewers.isEmpty()) {
                    it.remove();
                    watchedByPlot.remove(w.ship.plot());
                }
            }
        }
    }

    /** Checks who sees which ship; see the class documentation. */
    private void track() {
        known.clear();
        for (Viewer v : viewers.get()) {
            known.put(v.id(), v);
        }
        for (Watched w : List.copyOf(watched.values())) {
            if (ships.get(w.ship.id()) != w.ship) {
                removed(w.ship.id());
            }
        }
        Map<Integer, ShipRecord> berths = new HashMap<>();
        for (ShipRecord ship : ships.all()) {
            if (ship.berthed()) {
                berths.put(ship.plot(), ship);
            }
        }
        SpaceSight space = berths.isEmpty() ? null : new SpaceSight(WorldEngineMod.core().orbits(), clock);
        Map<UUID, ShipRecord> aboard = new HashMap<>(); // those in orbit
        Map<UUID, Vec3> inSpace = new HashMap<>();
        for (Viewer v : berths.isEmpty() ? List.<Viewer>of() : known.values()) {
            Vec3 at = v.position();
            ShipRecord in = berths.get(Shipyard.plotAt(Mth.floor(at.x), Mth.floor(at.z)));
            if (in != null) {
                aboard.put(v.id(), in);
            }
            Vec3 there = in == null ? space.place(at) : space.frame(in).toWorld(Plots.toShip(in, at));
            if (there != null) {
                inSpace.put(v.id(), there);
            }
        }
        for (ShipRecord ship : ships.all()) {
            Watched w = watched.get(ship.id());
            if (w != null) {
                w.viewers.retainAll(known.keySet());
                w.lastResync.keySet().retainAll(w.viewers);
                w.fromOutside = false;
            }
            double[] box = ShipGeometry.worldBox(ship.motion(), ship.min(), ship.max(), 0);
            ShipFrame frame = space == null || !ship.berthed() && aboard.isEmpty() ? null : space.frame(ship);
            for (Viewer v : known.values()) {
                Vec3 at = v.position();
                ShipRecord in = aboard.get(v.id());
                boolean outside = in != ship && (in != null || ship.berthed());
                double sight = in == null ? v.viewDistance() : CLEAR;
                Vec3 there = inSpace.get(v.id());
                double d = !outside ? distance(box, at) : there == null || frame == null ? Double.POSITIVE_INFINITY
                        : distance(ShipGeometry.box(ship.min(), ship.max()), frame.toShip(there));
                boolean sees = w != null && w.viewers.contains(v.id());
                if (!sees && d <= sight) {
                    if (w == null && d > AT_ONCE && !plotLoaded(ship, 0)) {
                        keepPlotLoaded(ship);
                        trackNext = true;
                        continue;
                    }
                    if (w == null) {
                        w = new Watched(ship, read(ship));
                        watched.put(ship.id(), w);
                        watchedByPlot.put(ship.plot(), w);
                        if (ticket != null) {
                            keepPlotLoaded(ship);
                        }
                    }
                    w.viewers.add(v.id());
                    sendShip(v, w);
                } else if (sees && d > sight + HYSTERESIS) {
                    w.viewers.remove(v.id());
                    w.lastResync.removeLong(v.id());
                    v.send(new ShipPayloads.Forget(ship.id()));
                }
                if (w != null && outside && w.viewers.contains(v.id())) {
                    w.fromOutside = true;
                }
            }
            if (w != null && w.viewers.isEmpty()) {
                watched.remove(ship.id());
                watchedByPlot.remove(ship.plot());
            }
        }
    }

    /** The distance from {@code p} to {@code box} (min x, y, z, max x, y, z); 0 inside. */
    static double distance(double[] box, Vec3 p) {
        double dx = Math.max(0, Math.max(box[0] - p.x, p.x - box[3]));
        double dy = Math.max(0, Math.max(box[1] - p.y, p.y - box[4]));
        double dz = Math.max(0, Math.max(box[2] - p.z, p.z - box[5]));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Sends {@code w}'s copy to {@code v}: a start, its sections in parts, and where it was last sent to be. */
    private void sendShip(Viewer v, Watched w) {
        ShipRecord ship = w.ship;
        Long2ObjectMap<List<ShipPayloads.BlockEntityTag>> tags = new Long2ObjectOpenHashMap<>();
        for (var be : w.copy.blockEntities().long2ObjectEntrySet()) {
            long pos = be.getLongKey();
            int x = ShipCells.x(pos);
            int y = ShipCells.y(pos);
            int z = ShipCells.z(pos);
            tags.computeIfAbsent(ShipCells.sectionOf(x, y, z), k -> new ArrayList<>())
                    .add(new ShipPayloads.BlockEntityTag(ShipCells.indexIn(x, y, z), be.getValue()));
        }
        var all = w.copy.sections();
        v.send(new ShipPayloads.Start(ship.id(), ship.anchor(), ship.min(), ship.max(), all.size(), w.copy.hash()));
        List<ShipPayloads.Section> part = new ArrayList<>();
        int bytes = 0;
        for (var entry : all.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            ShipPayloads.Section section = new ShipPayloads.Section(key, entry.getValue(),
                    tags.getOrDefault(key, List.of()));
            if (!part.isEmpty() && bytes + section.estimatedSize() > PART_BYTES) {
                v.send(new ShipPayloads.Sections(ship.id(), List.copyOf(part)));
                part.clear();
                bytes = 0;
            }
            part.add(section);
            bytes += section.estimatedSize();
        }
        if (!part.isEmpty()) {
            v.send(new ShipPayloads.Sections(ship.id(), List.copyOf(part)));
        }
        v.send(posesOf(List.of(w), true));
        v.send(w.controls);
        if (w.slipstream.speed() > 0 || w.slipstream.hottest() > 0) {
            v.send(w.slipstream);
        }
        if (ship.orbit() != null) {
            v.send(orbitOf(ship, ship.orbit().body(), ship.inOrbit(), clock, warp));
        }
        if (w.holds.boxes().length > 0) {
            v.send(w.holds);
        }
        if (!w.riders.isEmpty()) {
            v.send(new ShipPayloads.Riders(ship.id(), List.copyOf(w.riders.values()), new int[0]));
        }
    }

    /** Reads {@code ship}'s blocks and block entities from its plot, loading its chunks if needed. */
    private ShipCopy read(ShipRecord ship) {
        ShipCopy copy = new ShipCopy();
        BlockPos anchor = ship.anchor();
        int[] min = ship.min();
        int[] max = ship.max();
        int x0 = anchor.getX() + min[0];
        int y0 = Math.max(anchor.getY() + min[1], level.getMinY());
        int z0 = anchor.getZ() + min[2];
        int x1 = anchor.getX() + max[0];
        int y1 = Math.min(anchor.getY() + max[1], level.getMaxY());
        int z1 = anchor.getZ() + max[2];
        for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
            for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                LevelChunk chunk = level.getChunk(cx, cz);
                for (int sy = y0 >> 4; sy <= y1 >> 4; sy++) {
                    LevelChunkSection section = chunk.getSection(level.getSectionIndexFromSectionY(sy));
                    if (section.hasOnlyAir()) {
                        continue;
                    }
                    for (int y = Math.max(y0, sy << 4); y <= Math.min(y1, (sy << 4) + 15); y++) {
                        for (int z = Math.max(z0, cz << 4); z <= Math.min(z1, (cz << 4) + 15); z++) {
                            for (int x = Math.max(x0, cx << 4); x <= Math.min(x1, (cx << 4) + 15); x++) {
                                BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                                if (!state.isAir()) {
                                    copy.set(x - anchor.getX(), y - anchor.getY(), z - anchor.getZ(), state);
                                }
                            }
                        }
                    }
                }
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    BlockPos p = be.getBlockPos();
                    if (p.getX() >= x0 && p.getX() <= x1 && p.getY() >= y0 && p.getY() <= y1 && p.getZ() >= z0
                            && p.getZ() <= z1) {
                        copy.setBlockEntity(p.getX() - anchor.getX(), p.getY() - anchor.getY(),
                                p.getZ() - anchor.getZ(), be.getUpdateTag(level.registryAccess()));
                    }
                }
            }
        }
        return copy;
    }

    /**
     * Sends what changed in {@code w}'s plot since last tick to everyone who sees it, in parts of at most
     * {@link #EDITS_PER_PAYLOAD} blocks, each with the hash after its own changes.
     */
    private void flush(Watched w) {
        if (w.dirty.isEmpty()) {
            return;
        }
        BlockPos anchor = w.ship.anchor();
        List<Long> positions = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        List<CompoundTag> tags = new ArrayList<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (long cell : w.dirty) {
            int x = ShipCells.x(cell);
            int y = ShipCells.y(cell);
            int z = ShipCells.z(cell);
            pos.set(anchor.getX() + x, anchor.getY() + y, anchor.getZ() + z);
            BlockState state = level.getBlockState(pos);
            BlockEntity be = level.getBlockEntity(pos);
            CompoundTag tag = be == null ? null : be.getUpdateTag(level.registryAccess());
            boolean changed = w.copy.set(x, y, z, state);
            changed |= w.copy.setBlockEntity(x, y, z, tag);
            if (changed) {
                positions.add(cell);
                states.add(state);
                tags.add(tag);
                if (positions.size() == EDITS_PER_PAYLOAD) {
                    sendEdits(w, positions, states, tags);
                }
            }
        }
        w.dirty.clear();
        sendEdits(w, positions, states, tags);
    }

    /** Sends everyone who sees {@code w} these changes, with the copy's hash as it is after them; nothing for none. */
    private void sendEdits(Watched w, List<Long> positions, List<BlockState> states, List<CompoundTag> tags) {
        if (positions.isEmpty()) {
            return;
        }
        ShipPayloads.Edits edits = new ShipPayloads.Edits(w.ship.id(), w.ship.min(), w.ship.max(),
                positions.stream().mapToLong(Long::longValue).toArray(), states.toArray(BlockState[]::new),
                tags.toArray(CompoundTag[]::new), w.copy.hash());
        for (UUID id : w.viewers) {
            Viewer v = known.get(id);
            if (v != null) {
                v.send(edits);
            }
        }
        positions.clear();
        states.clear();
        tags.clear();
    }

    /** Sends each viewer the poses of the ships they see that moved since they were last sent. */
    private void sendPoses() {
        List<Watched> moved = new ArrayList<>();
        for (Watched w : watched.values()) {
            if (!samePose(w.sent, w.ship.motion())) {
                moved.add(w);
            }
        }
        if (moved.isEmpty()) {
            return;
        }
        for (Viewer v : known.values()) {
            List<Watched> mine = new ArrayList<>();
            for (Watched w : moved) {
                if (w.viewers.contains(v.id())) {
                    mine.add(w);
                }
            }
            if (!mine.isEmpty()) {
                v.send(posesOf(mine, false));
            }
        }
        for (Watched w : moved) {
            w.sent = w.ship.motion();
        }
    }

    /** Tells everyone who sees {@code w} who of those now {@code aboard} it has moved in it, and who has left it. */
    private void sendRiders(Watched w, List<ShipPayloads.Rider> aboard) {
        if (aboard.isEmpty() && w.riders.isEmpty()) {
            return;
        }
        List<ShipPayloads.Rider> moved = new ArrayList<>();
        IntSet gone = new IntOpenHashSet(w.riders.keySet());
        for (ShipPayloads.Rider rider : aboard) {
            gone.remove(rider.entity());
            if (!rider.sameAs(w.riders.get(rider.entity()))) {
                w.riders.put(rider.entity(), rider);
                moved.add(rider);
            }
        }
        gone.forEach(w.riders::remove);
        if (moved.isEmpty() && gone.isEmpty()) {
            return;
        }
        ShipPayloads.Riders riders = new ShipPayloads.Riders(w.ship.id(), moved, gone.toIntArray());
        for (UUID id : w.viewers) {
            Viewer v = known.get(id);
            if (v != null) {
                v.send(riders);
            }
        }
    }

    private static ShipPayloads.Controls controlsOf(ShipRecord ship) {
        ShipMass mass = ship.mass();
        // Mass and gravity only so exactly: they change all the time as a ship climbs and burns.
        return new ShipPayloads.Controls(ship.id(), ship.throttle(), ship.assist(), ship.hold().heading(),
                ship.nose() == null ? new Vector3f() : ship.nose().toVector3f(), ship.helm(),
                mass == null ? 0 : roughly(mass.mass()), Math.round(ship.gravity() * 10) / 10F,
                (float) ship.weight(), ship.fed(), strain(ship.strain()), signs(ship.command()), signs(ship.push()));
    }

    /** In percent, and only so exactly; 0 while it isn't worth telling. */
    private static int strain(double share) {
        int percent = STRAIN_STEP * (int) Math.min(Math.round(100 * share / STRAIN_STEP), 200 / STRAIN_STEP);
        return percent < STRAINED ? 0 : percent;
    }

    private static float roughly(double mass) {
        float step = mass > 10_000 ? 100 : mass > 1_000 ? 10 : 1;
        return Math.max(1, Math.round(mass / step) * step);
    }

    private static Vec3i signs(Vec3 way) {
        return new Vec3i((int) Math.signum(way.x), (int) Math.signum(way.y), (int) Math.signum(way.z));
    }

    /** Tells everyone who sees {@code w} how it is set, what it lifts and what those aboard weigh, if that changed. */
    private void sendControls(Watched w) {
        ShipPayloads.Controls now = controlsOf(w.ship);
        if (now.equals(w.controls)) {
            return;
        }
        w.controls = now;
        for (UUID id : w.viewers) {
            Viewer v = known.get(id);
            if (v != null) {
                v.send(now);
            }
        }
    }

    /** Tells everyone who sees {@code w} how it goes through the air, if that shows and has changed. */
    private void sendSlipstream(Watched w) {
        ShipPayloads.Slipstream now = ShipPayloads.Slipstream.of(w.ship);
        if (now.equals(w.slipstream)) {
            return;
        }
        w.slipstream = now;
        for (UUID id : w.viewers) {
            Viewer v = known.get(id);
            if (v != null) {
                v.send(now);
            }
        }
    }

    private static SpacePayloads.Orbit orbitOf(ShipRecord ship, int body, ShipMotion motion, SpaceClock clock,
            double warp) {
        ShipMass mass = ship.mass();
        Vec3 centre = mass == null ? Vec3.ZERO : new Vec3(mass.cx(), mass.cy(), mass.cz());
        return new SpacePayloads.Orbit(ship.id(), body, clock, warp, motion, centre, ship.pull());
    }

    private void tellOrbit(Watched w, SpacePayloads.Orbit orbit) {
        w.orbit = orbit;
        w.orbitTold = ticks;
        for (UUID id : w.viewers) {
            Viewer v = known.get(id);
            if (v != null) {
                v.send(orbit);
            }
        }
    }

    /**
     * Tells everyone who sees {@code w} where it is in space, if it is in orbit: when it isn't where they would work out
     * that it is, and now and then in any case.
     */
    private void sendOrbit(Watched w) {
        if (w.ship.orbit() == null) {
            return;
        }
        SpacePayloads.Orbit now = orbitOf(w.ship, w.ship.orbit().body(), w.ship.inOrbit(), clock, warp);
        SpacePayloads.Orbit told = w.orbit;
        if (told == null || told.body() != now.body() || told.warp() != warp || told.clock().pace() != clock.pace()
                || told.pull().gravity() != now.pull().gravity() || ticks - w.orbitTold >= ORBIT_AGAIN_TICKS
                || ticks - w.orbitTold >= ORBIT_TICKS
                        && differs(told, now, w.fromOutside ? ORBIT_NEAR : ORBIT_PLACE)) {
            tellOrbit(w, now);
        }
    }

    /** Whether something of {@code now} can be seen to be off from where {@code told} leads, by {@code place} metres. */
    private static boolean differs(SpacePayloads.Orbit told, SpacePayloads.Orbit now, double place) {
        double seconds = now.clock().ships() - told.clock().ships();
        ShipMotion a = told.after(WorldEngineMod.core().orbits(), seconds);
        ShipMotion b = now.motion();
        double cos = Math.abs(a.qx() * b.qx() + a.qy() * b.qy() + a.qz() * b.qz() + a.qw() * b.qw());
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        double vx = a.vx() - b.vx();
        double vy = a.vy() - b.vy();
        double vz = a.vz() - b.vz();
        return dx * dx + dy * dy + dz * dz > place * place || cos < Math.cos(ORBIT_TURN / 2)
                || vx * vx + vy * vy + vz * vz > ORBIT_SPEED * ORBIT_SPEED
                || told.centre().distanceToSqr(now.centre()) > ORBIT_NEAR * ORBIT_NEAR
                || told.pull().aft().distanceToSqr(now.pull().aft()) > ORBIT_PULL * ORBIT_PULL
                || Math.abs(now.clock().planets() - told.clock().planets() - told.clock().pace() * seconds)
                        > ORBIT_SECONDS * now.warp();
    }

    /** Tells those who sit in a ship how it lies in the water, as it changes. */
    private void sendGauges(Collection<SeatEntity> seats) {
        if (ticks % GAUGE_TICKS != 0) {
            return;
        }
        Map<UUID, ShipPayloads.Gauges> now = new HashMap<>();
        for (SeatEntity seat : seats) {
            Viewer v = seat.getFirstPassenger() == null ? null : known.get(seat.getFirstPassenger().getUUID());
            if (v != null && seat.ship() instanceof ShipRecord ship && seenBy(v.id()).contains(ship.id())) {
                ShipPayloads.Gauges read = ShipPayloads.Gauges.of(ship);
                now.put(v.id(), read);
                if (ticks % GAUGE_AGAIN_TICKS == 0 || !read.equals(gauges.get(v.id()))) {
                    v.send(read);
                }
            }
        }
        gauges = now;
    }

    /** Tells of a new hull at once, and of water that rises and falls every {@link #LEVEL_TICKS} ticks. */
    private void sendHolds(Watched w) {
        ShipHolds now = w.ship.holds();
        CustomPacketPayload news;
        if (now.hull() != w.holds.hull()) {
            w.holds = ShipPayloads.Holds.of(w.ship.id(), now);
            news = w.holds;
        } else if (ticks % LEVEL_TICKS == 0 && now.size() > 0) {
            short[] levels = ShipPayloads.Levels.pack(now);
            if (!differ(levels, w.holds.levels())) {
                return;
            }
            w.holds = new ShipPayloads.Holds(w.ship.id(), now.hull(), w.holds.boxes(), levels);
            news = new ShipPayloads.Levels(w.ship.id(), now.hull(), levels);
        } else {
            return;
        }
        for (UUID id : w.viewers) {
            Viewer v = known.get(id);
            if (v != null) {
                v.send(news);
            }
        }
    }

    private static boolean differ(short[] a, short[] b) {
        if (a.length != b.length) {
            return true;
        }
        for (int i = 0; i < a.length; i++) {
            if (Math.abs(a[i] - b[i]) > LEVEL_CHANGE) {
                return true;
            }
        }
        return false;
    }

    private static boolean samePose(ShipMotion a, ShipMotion b) {
        return a.x() == b.x() && a.y() == b.y() && a.z() == b.z() && a.qx() == b.qx() && a.qy() == b.qy()
                && a.qz() == b.qz() && a.qw() == b.qw();
    }

    /**
     * The poses of {@code ships}: where they are this tick or, with {@code lastSent}, where they were last sent to be,
     * as of the tick before, so this tick's poses still count.
     */
    private ShipPayloads.Poses posesOf(List<Watched> ships, boolean lastSent) {
        int n = ships.size();
        int[] ids = new int[n];
        double[] positions = new double[3 * n];
        long[] rotations = new long[n];
        for (int i = 0; i < n; i++) {
            Watched w = ships.get(i);
            ShipMotion m = lastSent ? w.sent : w.ship.motion();
            ids[i] = w.ship.id();
            positions[3 * i] = m.x();
            positions[3 * i + 1] = m.y();
            positions[3 * i + 2] = m.z();
            rotations[i] = PoseCodec.pack(m.qx(), m.qy(), m.qz(), m.qw());
        }
        return new ShipPayloads.Poses(lastSent ? ticks - 1 : ticks, ids, positions, rotations);
    }

    /**
     * Whether {@code ship}'s blocks can be changed without the server waiting for their chunks, or for those next to them,
     * which hear of it. If not, they are loaded.
     */
    public boolean isPlotReady(ShipRecord ship) {
        if (plotLoaded(ship, 2)) {
            return true;
        }
        keepPlotLoaded(ship);
        return false;
    }

    /** Whether {@code ship}'s blocks and those {@code around} it can be read without waiting for their chunks. */
    private boolean plotLoaded(ShipRecord ship, int around) {
        BlockPos anchor = ship.anchor();
        int[] min = ship.min();
        int[] max = ship.max();
        for (int cx = (anchor.getX() + min[0] - around) >> 4; cx <= (anchor.getX() + max[0] + around) >> 4; cx++) {
            for (int cz = (anchor.getZ() + min[2] - around) >> 4; cz <= (anchor.getZ() + max[2] + around) >> 4; cz++) {
                if (level.getChunkSource().getChunkNow(cx, cz) == null) {
                    return ticket == null; // nothing would load it
                }
            }
        }
        return true;
    }

    /**
     * Keeps {@code ship}'s plot chunks, and those it may be built into next, loaded and ticking: radius 1, as a chunk
     * only ticks (and vanilla only reports its block changes) one ticket level above merely loaded.
     */
    public void keepPlotLoaded(ShipRecord ship) {
        if (ticket == null) {
            return;
        }
        BlockPos anchor = ship.anchor();
        int[] min = ship.min();
        int[] max = ship.max();
        for (int cx = (anchor.getX() + min[0] - 1) >> 4; cx <= (anchor.getX() + max[0] + 1) >> 4; cx++) {
            for (int cz = (anchor.getZ() + min[2] - 1) >> 4; cz <= (anchor.getZ() + max[2] + 1) >> 4; cz++) {
                level.getChunkSource().addTicketWithRadius(ticket, new ChunkPos(cx, cz), 1);
            }
        }
    }
}
