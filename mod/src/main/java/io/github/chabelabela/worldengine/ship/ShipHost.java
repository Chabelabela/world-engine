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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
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
 *       ship needs are kept loaded;
 *   <li>sets each ship's gravity from the planet below it ({@link PlanetSpec#gravityAt}), none in empty space;
 *   <li>and queues the next three physics steps.
 * </ul>
 *
 * <p>The universe level has one host while the server runs (with the native core). GameTests make their own with
 * {@link #forTest}. Server thread only.
 */
public final class ShipHost implements AutoCloseable {
    /** Blocks around a ship's box whose terrain the physics world gets, besides two ticks of its travel. */
    public static final int MARGIN = 2;
    /** Ticks a terrain section stays in the physics world after no ship needs it any more. */
    public static final int FORGET_TICKS = 100;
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
    private final Map<Long, Long> fed = new HashMap<>(); // section → tick it was last needed
    private final Set<Long> dirty = new HashSet<>();
    private final Set<Integer> added = new HashSet<>(); // ships the physics world has
    private final Map<Integer, Double> lastGravity = new HashMap<>();
    private long ticks;
    private boolean stopped;

    private ShipHost(ServerLevel level, PhysicsThread physics, Ships ships, Gravity gravity) {
        this.level = level;
        this.physics = physics;
        this.ships = ships;
        this.gravity = gravity;
        LIVE.add(this);
    }

    /** Registers the ticket type and the server hooks. Call once, from the mod initializer, with the loaded core. */
    public static void register(NativeCore core) {
        shipTicket = Registry.register(BuiltInRegistries.TICKET_TYPE, WorldEngineMod.id("ship"),
                new TicketType(TICKET_TICKS, TicketType.FLAG_LOADING));
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ServerLevel overworld = server.overworld();
            if (overworld.getChunkSource().getGenerator() instanceof UniverseChunkGenerator) {
                try {
                    universe = new ShipHost(overworld, PhysicsThread.start(core),
                            overworld.getDataStorage().computeIfAbsent(Ships.TYPE), ShipHost::gravityAt);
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

    /**
     * For GameTests: a host for {@code level} with ships of its own, in plots from {@code firstPlot} on, its physics on
     * the calling thread, and {@link #TEST_GRAVITY} everywhere. The test calls {@link #tick()} and {@link #close()}.
     */
    public static ShipHost forTest(ServerLevel level, int firstPlot) {
        return new ShipHost(level, PhysicsThread.inline(WorldEngineMod.core()), Ships.startingAt(firstPlot),
                (x, y, z) -> TEST_GRAVITY);
    }

    /**
     * For GameTests: a host for {@code level} that takes over {@code ships}, as a starting server does with its saved
     * ships, with its physics on the calling thread.
     */
    public static ShipHost reloadForTest(ServerLevel level, Ships ships) {
        ShipHost host = new ShipHost(level, PhysicsThread.inline(WorldEngineMod.core()), ships,
                (x, y, z) -> TEST_GRAVITY);
        host.loadAll();
        return host;
    }

    /** Every block change sent to clients passes through here: sections the physics world has are sent again. */
    public static void onBlockUpdated(ServerLevel level, BlockPos pos) {
        for (ShipHost host : LIVE) {
            if (host.level == level) {
                long key = SectionPos.asLong(pos);
                if (host.fed.containsKey(key)) {
                    host.dirty.add(key);
                }
            }
        }
    }

    public ServerLevel level() {
        return level;
    }

    public Ships ships() {
        return ships;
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

    /** Adds every saved ship to the physics world, from its plot. */
    void loadAll() {
        for (ShipRecord ship : List.copyOf(ships.all())) {
            try {
                add(ship);
            } catch (RuntimeException e) {
                WorldEngineMod.LOGGER.error("Could not load ship {}; forgetting it", ship.id(), e);
                ships.remove(ship.id());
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
        if (ship == null || !added.contains(id)) {
            return false;
        }
        ShipMotion m = ship.motion();
        ShipMotion moved = new ShipMotion(m.x(), m.y(), m.z(), m.qx(), m.qy(), m.qz(), m.qw(), vx, vy, vz, m.wx(),
                m.wy(), m.wz());
        ship.setMotion(moved);
        physics.submit(world -> world.setShipMotion(id, moved));
        return true;
    }

    /** One server tick; see the class documentation. */
    public void tick() {
        if (stopped) {
            return;
        }
        Throwable failure = physics.failure();
        if (failure != null) {
            stopped = true;
            WorldEngineMod.LOGGER.error("World Engine's physics stopped; ships stay where they are until the server "
                    + "restarts", failure);
            return;
        }
        ticks++;
        if (takeMotions()) {
            ships.setDirty();
        }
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
        physics.tick();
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
        double[] box = worldBox(ship);
        int minSectionY = level.getMinSectionY();
        int maxSectionY = level.getMaxSectionY();
        int sy0 = Math.max(SectionPos.blockToSectionCoord(box[1]), minSectionY);
        int sy1 = Math.min(SectionPos.blockToSectionCoord(box[4]), maxSectionY);
        for (int sx = SectionPos.blockToSectionCoord(box[0]); sx <= SectionPos.blockToSectionCoord(box[3]); sx++) {
            for (int sz = SectionPos.blockToSectionCoord(box[2]); sz <= SectionPos.blockToSectionCoord(box[5]); sz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(sx, sz);
                long chunkKey = ((long) sx << 32) | (sz & 0xFFFFFFFFL);
                if (chunks.add(chunkKey) && (chunk == null || ticks % (TICKET_TICKS / 2) == 0)) {
                    level.getChunkSource().addTicketWithRadius(shipTicket, new ChunkPos(sx, sz), 0);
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

    /**
     * The world box (min x, y, z, max x, y, z) that {@code ship}'s blocks fill, grown by {@link #MARGIN} blocks and
     * two ticks of its travel.
     */
    private static double[] worldBox(ShipRecord ship) {
        ShipMotion m = ship.motion();
        int[] min = ship.min();
        int[] max = ship.max();
        double[] box = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE,
            -Double.MAX_VALUE};
        for (int corner = 0; corner < 8; corner++) {
            double[] local = {(corner & 1) == 0 ? min[0] : max[0] + 1, (corner & 2) == 0 ? min[1] : max[1] + 1,
                (corner & 4) == 0 ? min[2] : max[2] + 1};
            double[] world = rotate(m, local);
            for (int i = 0; i < 3; i++) {
                double v = world[i] + (i == 0 ? m.x() : i == 1 ? m.y() : m.z());
                box[i] = Math.min(box[i], v);
                box[i + 3] = Math.max(box[i + 3], v);
            }
        }
        double grow = MARGIN + 0.1 * Math.sqrt(m.vx() * m.vx() + m.vy() * m.vy() + m.vz() * m.vz());
        for (int i = 0; i < 3; i++) {
            box[i] -= grow;
            box[i + 3] += grow;
        }
        return box;
    }

    /** {@code v} turned by the motion's rotation. */
    static double[] rotate(ShipMotion m, double[] v) {
        double qx = m.qx();
        double qy = m.qy();
        double qz = m.qz();
        double qw = m.qw();
        // t = 2 (q × v); v' = v + w t + q × t
        double tx = 2 * (qy * v[2] - qz * v[1]);
        double ty = 2 * (qz * v[0] - qx * v[2]);
        double tz = 2 * (qx * v[1] - qy * v[0]);
        return new double[] {
            v[0] + qw * tx + (qy * tz - qz * ty),
            v[1] + qw * ty + (qz * tx - qx * tz),
            v[2] + qw * tz + (qx * ty - qy * tx),
        };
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
