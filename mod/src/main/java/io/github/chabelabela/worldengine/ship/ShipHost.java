package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.level.UniverseChunkGenerator;
import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.ShipBlocks;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.ShipState;
import io.github.chabelabela.worldengine.nativebridge.TerrainSection;
import io.github.chabelabela.worldengine.physics.PhysicsThread;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.planet.SeamBand;
import io.github.chabelabela.worldengine.ship.ride.HostRiders;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.github.chabelabela.worldengine.ship.sync.ShipSync;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Runs the ships of one level. It owns their physics world, on its own {@link PhysicsThread}, and every server tick:
 * <ul>
 *   <li>takes the ships' latest motion from the physics thread into {@link Ships}, which is saved with the level;
 *   <li>gives the physics world the terrain around each ship, 16x16x16 section by section, sends a section again when
 *       a block in it changes, and drops it once no ship has needed it for {@link #FORGET_TICKS} ticks; chunks a
 *       ship needs are kept loaded and ticking (vanilla reports block changes only in ticking chunks);
 *   <li>sets each ship's gravity from the planet below it ({@link PlanetSpec#gravityAt}), none in empty space;
 *   <li>moves those aboard with the ships ({@link HostRiders});
 *   <li>has its {@link ShipSync} send players near each ship its blocks, where it is and who is aboard;
 *   <li>and queues the next three physics steps, unless the physics thread is already {@link #MAX_PENDING_TICKS}
 *       ticks behind: then the ships slow down rather than fall further behind.
 * </ul>
 * If the physics thread fails, the ships stay where they are, still synced to players.
 *
 * <p>The universe level has one host while the server runs (with the native core). GameTests make their own with
 * {@link #forTest}. Server thread only.
 */
public final class ShipHost implements AutoCloseable {
    /** Blocks around a ship's box whose terrain the physics world gets, besides two ticks of its travel and spin. */
    public static final int MARGIN = 2;
    /** Ticks a terrain section stays in the physics world after no ship needs it any more. */
    public static final int FORGET_TICKS = 100;
    /** Physics ticks may queue up this far behind; beyond, a server tick queues none. */
    public static final int MAX_PENDING_TICKS = 2;
    /** Gravity is checked this often. */
    public static final int GRAVITY_TICKS = 20;
    /** The chunks a ship needs stay loaded this long after it last needed them. */
    static final long TICKET_TICKS = 40;
    /** GameTest hosts' gravity everywhere: their level puts tests far from every planet. */
    public static final double TEST_GRAVITY = 9.81;

    /** Gravity in m/s² at a point of the level. */
    @FunctionalInterface
    public interface Gravity {
        double at(double x, double y, double z);
    }

    private static TicketType shipTicket;
    private static final List<ShipHost> LIVE = new CopyOnWriteArrayList<>();
    private static ShipHost universe;

    private final ServerLevel level;
    private final PhysicsThread physics;
    private final Ships ships;
    private final Gravity gravity;
    private final ShipSync sync;
    private final HostRiders riders;
    private final Map<Long, Long> fed = new HashMap<>(); // section → tick it was last needed
    private final Set<Long> dirty = new HashSet<>();
    private final Set<Integer> added = new HashSet<>(); // ships the physics world has
    private final Map<Integer, Double> lastGravity = new HashMap<>();
    private long ticks;
    private boolean stopped;

    private ShipHost(ServerLevel level, PhysicsThread physics, Ships ships, Gravity gravity,
            Supplier<Collection<ShipSync.Viewer>> viewers) {
        this.level = level;
        this.physics = physics;
        this.ships = ships;
        this.gravity = gravity;
        this.sync = new ShipSync(level, ships, viewers, shipTicket);
        this.riders = new HostRiders(level);
        LIVE.add(this);
    }

    /**
     * Registers the ticket type, the server hooks and the answer to clients asking for a ship again. Call once, from
     * the mod initializer, with the loaded core, after {@link ShipPayloads#register()}.
     */
    public static void register(NativeCore core) {
        shipTicket = Registry.register(BuiltInRegistries.TICKET_TYPE, WorldEngineMod.id("ship"),
                new TicketType(TICKET_TICKS, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION));
        HostRiders.register();
        ServerPlayNetworking.registerGlobalReceiver(ShipPayloads.Resync.TYPE, (payload, context) -> {
            ShipHost host = of(context.player().level());
            if (host != null) {
                host.sync.resync(context.player().getUUID(), payload.id());
            }
        });
        // A client forgets every ship when it changes level, so the sync must not think it still has them.
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> {
            ShipHost host = of(origin);
            if (host != null) {
                host.sync.forgetViewer(player.getUUID());
            }
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            if (oldPlayer.level() != newPlayer.level()) {
                ShipHost host = of(oldPlayer.level());
                if (host != null) {
                    host.sync.forgetViewer(newPlayer.getUUID());
                }
            }
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ServerLevel overworld = server.overworld();
            if (overworld.getChunkSource().getGenerator() instanceof UniverseChunkGenerator) {
                try {
                    universe = new ShipHost(overworld, PhysicsThread.start(core),
                            overworld.getDataStorage().computeIfAbsent(Ships.TYPE), ShipHost::gravityAt,
                            () -> ShipSync.players(overworld));
                    universe.loadAll();
                } catch (RuntimeException e) {
                    WorldEngineMod.LOGGER.error("World Engine could not start its ship host; ships stay still this "
                            + "session", e);
                    universe = null;
                }
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (universe != null) {
                universe.tick();
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (universe != null) {
                universe.close();
                universe = null;
            }
        });
    }

    /** The host of {@code level}'s ships, or null where there are none: outside a World Engine universe. */
    public static ShipHost of(ServerLevel level) {
        ShipHost host = universe;
        return host != null && host.level == level ? host : null;
    }

    /** Every ship whose blocks are in {@code level}, of every host. */
    public static Collection<ShipRecord> shipsIn(ServerLevel level) {
        List<ShipRecord> all = List.of();
        for (ShipHost host : LIVE) {
            if (host.level == level) {
                Collection<ShipRecord> ships = host.ships.all();
                if (all.isEmpty()) {
                    all = List.copyOf(ships);
                } else if (!ships.isEmpty()) {
                    all = new ArrayList<>(all);
                    all.addAll(ships);
                }
            }
        }
        return all;
    }

    /**
     * For GameTests: a host for {@code level} with ships of its own, in plots from {@code firstPlot} on, its physics on
     * the calling thread, {@link #TEST_GRAVITY} everywhere, and no one to see its ships. The test calls {@link #tick()}
     * and {@link #close()}.
     */
    public static ShipHost forTest(ServerLevel level, int firstPlot) {
        return forTest(level, firstPlot, List::of);
    }

    /** For GameTests: as {@link #forTest(ServerLevel, int)}, with {@code viewers} to see its ships. */
    public static ShipHost forTest(ServerLevel level, int firstPlot, Supplier<Collection<ShipSync.Viewer>> viewers) {
        return forTest(level, firstPlot, viewers, (x, y, z) -> TEST_GRAVITY);
    }

    /** For GameTests: as {@link #forTest(ServerLevel, int, Supplier)}, with a {@code gravity} of its own. */
    public static ShipHost forTest(ServerLevel level, int firstPlot, Supplier<Collection<ShipSync.Viewer>> viewers,
            Gravity gravity) {
        return new ShipHost(level, PhysicsThread.inline(WorldEngineMod.core()), Ships.startingAt(firstPlot), gravity,
                viewers);
    }

    /**
     * For GameTests: a host for {@code level} that takes over {@code ships}, as a starting server does with its saved
     * ships, with its physics on the calling thread.
     */
    public static ShipHost reloadForTest(ServerLevel level, Ships ships) {
        ShipHost host = new ShipHost(level, PhysicsThread.inline(WorldEngineMod.core()), ships,
                (x, y, z) -> TEST_GRAVITY, List::of);
        host.loadAll();
        return host;
    }

    /**
     * Every block change sent to clients passes through here: sections the physics world has are sent again, and
     * changes to ships players see are sent to them.
     */
    public static void onBlockUpdated(ServerLevel level, BlockPos pos) {
        for (ShipHost host : LIVE) {
            if (host.level == level) {
                long key = SectionPos.asLong(pos);
                if (host.fed.containsKey(key)) {
                    host.dirty.add(key);
                }
                host.sync.onBlockUpdated(pos);
            }
        }
    }

    public ServerLevel level() {
        return level;
    }

    public Ships ships() {
        return ships;
    }

    /** What players near the ships are sent. */
    public ShipSync sync() {
        return sync;
    }

    /** Those aboard the ships. */
    public HostRiders riders() {
        return riders;
    }

    /** Ship {@code id}'s state after the last physics tick, or null. */
    public ShipState latest(int id) {
        return physics.latest().ship(id);
    }

    /** What stopped the physics world, or null while it runs. */
    public Throwable failure() {
        return physics.failure();
    }

    /** The number of terrain sections the physics world has. */
    public int sectionCount() {
        return fed.size();
    }

    /** Adds every saved ship to the physics world, from its plot, and loads the terrain around it. */
    void loadAll() {
        for (ShipRecord ship : List.copyOf(ships.all())) {
            boolean there;
            try {
                there = add(ship);
            } catch (RuntimeException e) {
                WorldEngineMod.LOGGER.error("Could not load ship {}; forgetting it", ship.id(), e);
                ships.remove(ship.id());
                continue;
            }
            if (there) {
                loadTerrain(ship);
            }
        }
    }

    /**
     * Loads the chunks around {@code ship} now, rather than whenever their ticket gets to them. A saved ship must not
     * be stepped before its ground is there, or it falls into it or through it: in a server that has just started,
     * none of that ground is loaded.
     */
    private void loadTerrain(ShipRecord ship) {
        double[] box = ShipGeometry.worldBox(ship.motion(), ship.min(), ship.max(), MARGIN);
        for (int sx = SectionPos.blockToSectionCoord(box[0]); sx <= SectionPos.blockToSectionCoord(box[3]); sx++) {
            for (int sz = SectionPos.blockToSectionCoord(box[2]); sz <= SectionPos.blockToSectionCoord(box[5]); sz++) {
                level.getChunkSource().addTicketWithRadius(shipTicket, new ChunkPos(sx, sz), 1);
                level.getChunk(sx, sz);
            }
        }
    }

    /**
     * Adds {@code ship}, already in {@link #ships()}, to the physics world, built from its plot's blocks; false,
     * forgetting the ship, if its plot has nothing to collide with.
     */
    boolean add(ShipRecord ship) {
        int id = ship.id();
        ShipMotion motion = ship.motion();
        if (!isFinite(motion)) {
            WorldEngineMod.LOGGER.error("Ship {}'s motion is not finite; forgetting the ship", id);
            ships.remove(id);
            return false;
        }
        ShipBlocks blocks = new ShipBlocks();
        if (!readPlot(ship, blocks)) {
            WorldEngineMod.LOGGER.error("Ship {}'s plot {} has nothing to collide with; forgetting the ship", id,
                    ship.plot());
            ships.remove(id);
            return false;
        }
        double g = gravity.at(motion.x(), motion.y(), motion.z());
        lastGravity.put(id, g);
        physics.submit(world -> {
            world.addShip(id, motion, blocks);
            world.setShipGravity(id, g);
            ship.setMass(world.shipMass(id));
        });
        added.add(id);
        sync.added();
        return true;
    }

    private static boolean isFinite(ShipMotion m) {
        double[] values = {m.x(), m.y(), m.z(), m.qx(), m.qy(), m.qz(), m.qw(), m.vx(), m.vy(), m.vz(), m.wx(), m.wy(),
            m.wz()};
        for (double v : values) {
            if (!Double.isFinite(v)) {
                return false;
            }
        }
        return true;
    }

    /** Adds the blocks of {@code ship}'s plot to {@code blocks}, in the ship's frame; true if any collides. */
    private boolean readPlot(ShipRecord ship, ShipBlocks blocks) {
        BlockPos anchor = ship.anchor();
        int[] min = ship.min();
        int[] max = ship.max();
        boolean collides = false;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int dy = min[1]; dy <= max[1]; dy++) {
            for (int dz = min[2]; dz <= max[2]; dz++) {
                for (int dx = min[0]; dx <= max[0]; dx++) {
                    pos.set(anchor.getX() + dx, anchor.getY() + dy, anchor.getZ() + dz);
                    BlockState state = level.getBlockState(pos);
                    if (!state.isAir()) {
                        collides |= BlockShapes.addToShip(blocks, dx, dy, dz, level, pos, state);
                    }
                }
            }
        }
        return collides;
    }

    /** Removes ship {@code id} and clears its plot; false if there is no such ship. */
    public boolean remove(int id) {
        ShipRecord ship = ships.remove(id);
        if (ship == null) {
            return false;
        }
        sync.removed(id);
        clearPlot(ship);
        lastGravity.remove(id);
        if (added.remove(id)) {
            physics.submit(world -> world.removeShip(id));
        }
        return true;
    }

    /** Sets every block of {@code ship}'s plot to air. */
    void clearPlot(ShipRecord ship) {
        BlockPos anchor = ship.anchor();
        int[] min = ship.min();
        int[] max = ship.max();
        for (BlockPos pos : BlockPos.betweenClosed(anchor.offset(min[0], min[1], min[2]),
                anchor.offset(max[0], max[1], max[2]))) {
            if (!level.getBlockState(pos).isAir()) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), ShipAssembly.REMOVE_FLAGS);
            }
        }
    }

    /** Gives ship {@code id} this velocity (m/s), where it is; false if there is no such ship. */
    public boolean setVelocity(int id, double vx, double vy, double vz) {
        ShipRecord ship = ships.get(id);
        if (ship == null) {
            return false;
        }
        ShipMotion m = ship.motion();
        return setMotion(id, new ShipMotion(m.x(), m.y(), m.z(), m.qx(), m.qy(), m.qz(), m.qw(), vx, vy, vz, m.wx(),
                m.wy(), m.wz()));
    }

    /** Puts ship {@code id} somewhere else, moving as {@code motion} says; false if there is no such ship. */
    public boolean setMotion(int id, ShipMotion motion) {
        ShipRecord ship = ships.get(id);
        if (ship == null || !added.contains(id)) {
            return false;
        }
        ship.setMotion(motion);
        physics.submit(world -> world.setShipMotion(id, motion));
        return true;
    }

    /** One server tick; see the class documentation. */
    public void tick() {
        if (!stopped && physics.failure() != null) {
            stopped = true;
            WorldEngineMod.LOGGER.error("World Engine's physics stopped; ships stay where they are until the server "
                    + "restarts", physics.failure());
        }
        Collection<ShipRecord> all = ships.all();
        all.forEach(ShipRecord::nextTick);
        if (!stopped && takeMotions()) {
            ships.setDirty();
        }
        riders.tick(all);
        sync.tick(riders);
        if (stopped) {
            return;
        }
        ticks++;
        Set<Long> chunks = new HashSet<>();
        for (ShipRecord ship : ships.all()) {
            needTerrainAround(ship, chunks);
            if (ticks % GRAVITY_TICKS == 0) {
                updateGravity(ship);
            }
        }
        for (long key : dirty) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(SectionPos.x(key), SectionPos.z(key));
            if (chunk != null && fed.containsKey(key)) {
                feed(key, chunk);
            }
        }
        dirty.clear();
        fed.entrySet().removeIf(entry -> {
            if (ticks - entry.getValue() <= FORGET_TICKS) {
                return false;
            }
            long key = entry.getKey();
            physics.submit(world -> world.clearSection(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key)));
            return true;
        });
        if (physics.pendingTicks() < MAX_PENDING_TICKS) {
            physics.tick();
        }
    }

    /** Copies the physics world's latest motions into the ship records; true if any ship moved. */
    private boolean takeMotions() {
        boolean moved = false;
        for (ShipState state : physics.latest().ships()) {
            ShipRecord ship = ships.get(state.id());
            if (ship != null && !state.motion().equals(ship.motion())) {
                ship.setMotion(state.motion());
                moved = true;
            }
        }
        return moved;
    }

    /** Marks the sections around {@code ship} needed, feeds the new ones, and keeps their chunks loaded. */
    private void needTerrainAround(ShipRecord ship, Set<Long> chunks) {
        double[] box = ShipGeometry.worldBox(ship.motion(), ship.min(), ship.max(), MARGIN);
        int minSectionY = level.getMinSectionY();
        int maxSectionY = level.getMaxSectionY();
        int sy0 = Math.max(SectionPos.blockToSectionCoord(box[1]), minSectionY);
        int sy1 = Math.min(SectionPos.blockToSectionCoord(box[4]), maxSectionY);
        for (int sx = SectionPos.blockToSectionCoord(box[0]); sx <= SectionPos.blockToSectionCoord(box[3]); sx++) {
            for (int sz = SectionPos.blockToSectionCoord(box[2]); sz <= SectionPos.blockToSectionCoord(box[5]); sz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(sx, sz);
                long chunkKey = ((long) sx << 32) | (sz & 0xFFFFFFFFL);
                if (chunks.add(chunkKey) && (chunk == null || ticks % (TICKET_TICKS / 2) == 0)) {
                    // Radius 1: the chunk ticks (radius 0 only loads it), and its neighbours are loaded.
                    level.getChunkSource().addTicketWithRadius(shipTicket, new ChunkPos(sx, sz), 1);
                }
                if (chunk == null) {
                    continue; // fed once it has loaded
                }
                for (int sy = sy0; sy <= sy1; sy++) {
                    long key = SectionPos.asLong(sx, sy, sz);
                    if (fed.put(key, ticks) == null) {
                        feed(key, chunk);
                    }
                }
            }
        }
    }

    private void feed(long key, LevelChunk chunk) {
        int sx = SectionPos.x(key);
        int sy = SectionPos.y(key);
        int sz = SectionPos.z(key);
        TerrainSection terrain = BlockShapes.section(chunk.getSection(level.getSectionIndexFromSectionY(sy)), level,
                new BlockPos(SectionPos.sectionToBlockCoord(sx), SectionPos.sectionToBlockCoord(sy),
                        SectionPos.sectionToBlockCoord(sz)));
        physics.submit(world -> world.setSection(sx, sy, sz, terrain));
    }

    private void updateGravity(ShipRecord ship) {
        if (!added.contains(ship.id())) {
            return;
        }
        ShipMotion m = ship.motion();
        double g = gravity.at(m.x(), m.y(), m.z());
        Double last = lastGravity.get(ship.id());
        if (last == null || Math.abs(last - g) > 1e-6) {
            lastGravity.put(ship.id(), g);
            int id = ship.id();
            physics.submit(world -> world.setShipGravity(id, g));
        }
    }

    /**
     * Gravity in m/s² at (x, y, z) in the universe level: the planet's below a face or an overlap band, nothing in
     * empty space.
     */
    public static double gravityAt(double x, double y, double z) {
        int bx = Mth.floor(x);
        int bz = Mth.floor(z);
        PlanetHit hit = Planets.at(bx, bz);
        PlanetSpec planet = hit != null ? hit.planet() : null;
        if (planet == null) {
            SeamBand band = PlanetTerrain.bands().at(bx, bz);
            planet = band == null ? null : band.planet();
        }
        return planet == null ? 0 : planet.gravityAt(y - LevelShape.SEA_LEVEL);
    }

    /** Stops the physics thread, after the work it has queued. The ships keep their last motion. */
    @Override
    public void close() {
        stopped = true;
        LIVE.remove(this);
        try {
            physics.close();
            if (takeMotions()) {
                ships.setDirty();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
