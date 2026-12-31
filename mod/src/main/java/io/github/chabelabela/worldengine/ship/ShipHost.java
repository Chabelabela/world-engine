package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.content.DecouplerBlock;
import io.github.chabelabela.worldengine.content.TankBlock;
import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.level.SeamCrossingHandler;
import io.github.chabelabela.worldengine.level.UniverseChunkGenerator;
import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.OverGround;
import io.github.chabelabela.worldengine.nativebridge.ShipBlocks;
import io.github.chabelabela.worldengine.nativebridge.ShipMass;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.ShipOrbit;
import io.github.chabelabela.worldengine.nativebridge.ShipState;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.nativebridge.TerrainSection;
import io.github.chabelabela.worldengine.physics.PhysicsSnapshot;
import io.github.chabelabela.worldengine.physics.PhysicsThread;
import io.github.chabelabela.worldengine.planet.GroundWeight;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.planet.SeamBand;
import io.github.chabelabela.worldengine.planet.SeamBands;
import io.github.chabelabela.worldengine.ship.fly.Hold;
import io.github.chabelabela.worldengine.ship.fly.PilotKeys;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.fly.ShipFlight;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.fly.ShipStages;
import io.github.chabelabela.worldengine.ship.fly.StagePlan;
import io.github.chabelabela.worldengine.ship.ride.HostRiders;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.Pull;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.SeamJump;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import io.github.chabelabela.worldengine.ship.ride.ShipJump;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.github.chabelabela.worldengine.ship.sync.ShipSync;
import io.github.chabelabela.worldengine.ship.sync.SpacePayloads;
import it.unimi.dsi.fastutil.longs.Long2DoubleMap;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

/**
 * Runs the ships of one level. It owns their physics world, on its own {@link PhysicsThread}, and every server tick:
 * <ul>
 *   <li>takes the ships' latest motion from the physics thread into {@link Ships}, which is saved with the level;
 *   <li>takes what changed in the ships' plots: a ship whose shape or mass changed is built again for the physics
 *       world, where it is and moving as it was ({@link #takeChanges}), and one whose blocks don't hold together any
 *       more comes apart ({@link #comeApart});
 *   <li>gives the physics world the terrain and water around each ship, 16x16x16 section by section, sends a section again when
 *       a block in it changes, and drops it once no ship has needed it for {@link #FORGET_TICKS} ticks; chunks a
 *       ship needs are kept loaded and ticking (vanilla reports block changes only in ticking chunks);
 *   <li>loads the ground ahead of fast ships ({@link #loadAhead}), and where a ship is there first gives the physics
 *       world the ground as the generator will make it ({@link GuessedGround});
 *   <li>takes ships that climb above {@link #ORBIT_FROM} into orbit, and back once they are below {@link #GROUND_FROM},
 *       with everyone aboard ({@link #handOver});
 *   <li>has time go as fast as the pilots in orbit wish ({@link SpaceTime});
 *   <li>moves those aboard with the ships ({@link HostRiders});
 *   <li>flies the ships as their pilots say ({@link ShipFlight});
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
    /** A changed ship is built again at most every tick, and one tick less often for each this many blocks. */
    static final int BLOCKS_PER_TICK = 4096;
    /** The chunks a ship needs stay loaded this long after it last needed them. */
    static final long TICKET_TICKS = 40;
    /** The ground is loaded as far ahead of a ship as it flies in this time, and at most this far, in blocks. */
    static final double AHEAD_SECONDS = 4;
    static final double MAX_AHEAD = 512;
    /** Slower than this, in m/s, the ground around a ship is enough. */
    static final double AHEAD_SPEED = 10;
    /** Ships above this altitude, in metres, go into orbit; those in orbit come down below the second (ADR 0001). */
    public static final double ORBIT_FROM = 1_500;
    public static final double GROUND_FROM = 1_200;
    /** Ground is made ready for a ship in orbit that will come down to it within this many seconds. */
    private static final double LANDING_SECONDS = 15;
    /** So many plots are ready for ships to come: loading one takes far longer than a tick. */
    private static final int PLOTS_READY = 4;
    /** Decouplers push what they let go of away at so many m/s, but each with at most so many N s. */
    static final double APART = 1.5;
    static final double DECOUPLER = 25_000;
    /** Farther than this from where its middle last was over a planet, a ship was put there. */
    private static final double PUT = 128;
    /** GameTest hosts' gravity everywhere: their level puts tests far from every planet. */
    public static final double TEST_GRAVITY = 9.81;

    /** Gravity in m/s² at a point of the level. */
    @FunctionalInterface
    public interface Gravity {
        double at(double x, double y, double z);
    }

    /** What changed in a ship's plot since it was last taken. */
    private static final class Changes {
        /** The ship's shape or mass changed. */
        boolean body;
        /** Where liquids got to: there are none in a ship's blocks, the core keeps the water aboard. */
        final Set<BlockPos> liquids = new HashSet<>();
        /** Where in the ship there was a block, by its packed place. */
        final LongSet gone = new LongOpenHashSet();
        /** The decouplers that were fired, and those that are to be, as they got a signal. */
        final LongSet fired = new LongOpenHashSet();
        final LongSet signals = new LongOpenHashSet();
        final ShipJoints.Torn torn = new ShipJoints.Torn();
        /** Something broke: the physics world waits for the ship to be built again without that. */
        boolean broke;
    }

    private static TicketType shipTicket;
    private static TicketType aheadTicket;
    private static final List<ShipHost> LIVE = new CopyOnWriteArrayList<>();
    private static ShipHost universe;

    private final ServerLevel level;
    private final PhysicsThread physics;
    private final Ships ships;
    private final Gravity gravity;
    private final ShipSync sync;
    private final HostRiders riders;
    private final ShipFlight flight;
    private final ShipBurns burns;
    private final ShipWrecks wrecks;
    private final Map<Long, Long> fed = new HashMap<>(); // section → tick it was last needed
    private final Set<Long> dirty = new HashSet<>();
    private final Set<Integer> added = new HashSet<>(); // ships the physics world has
    private final Map<Integer, Double> lastGravity = new HashMap<>();
    private final Map<Integer, Changes> changed = new TreeMap<>();
    /** The ships that come apart in this tick, and into what. */
    private final Map<ShipRecord, ShipPieces> apart = new LinkedHashMap<>();
    /** Sections of {@link #fed} that the physics world has as {@link GuessedGround}. */
    private final Set<Long> guessed = new HashSet<>();
    /** What the generator last said of the ground of chunks that weren't there. */
    private final Map<Long, PlanetTerrain.ChunkTerrain> terrains = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, PlanetTerrain.ChunkTerrain> eldest) {
            return size() > 256;
        }
    };
    /** Where ships may cross to a neighbouring face, or null where there are no planets. */
    private final SeamBands seams;
    /** Time in orbit, or null where ships stay in the level, with {@link #gravity}. */
    private final SpaceTime time;
    /** What the physics world told last, which the ships' records are as of. */
    private PhysicsSnapshot taken = PhysicsSnapshot.EMPTY;
    /** Physics ticks that had been queued when a ship was told to go into orbit or come down: its answer is newer. */
    private final Map<Integer, Long> handedOver = new HashMap<>();
    private final Map<Integer, SeamJumps> jumps = new HashMap<>();
    /** Physics ticks that had been queued when a ship was last put somewhere: what they tell of it is older. */
    private final Map<Integer, Long> put = new HashMap<>();
    /** Where each ship's middle last was over a face, or a band short of its middle. */
    private final Map<Integer, Vec3> lastGood = new HashMap<>();
    private final Map<Integer, Long> built = new HashMap<>(); // ship → tick its body was last built again
    private long ticks;
    private boolean stopped;
    private boolean showing; // while the gauges of tanks are set

    private ShipHost(ServerLevel level, PhysicsThread physics, Ships ships, Gravity gravity,
            Supplier<Collection<ShipSync.Viewer>> viewers, SeamBands seams, SpaceTime.DayClock day) {
        this.level = level;
        this.physics = physics;
        this.ships = ships;
        this.gravity = gravity;
        this.sync = new ShipSync(level, ships, viewers, shipTicket);
        this.riders = new HostRiders(level);
        this.flight = new ShipFlight(level, physics);
        this.burns = new ShipBurns(level, sync);
        this.wrecks = new ShipWrecks(level, sync);
        this.seams = seams;
        this.time = day == null ? null : new SpaceTime(day, ships);
        if (time != null) {
            SpaceClock now = time.now();
            physics.submit(world -> world.setClock(now));
        }
        LIVE.add(this);
    }

    /**
     * Registers the ticket types, the server hooks and the answer to clients asking for a ship again. Call once, from
     * the mod initializer, with the loaded core, after {@link ShipPayloads#register()}.
     */
    public static void register(NativeCore core) {
        shipTicket = Registry.register(BuiltInRegistries.TICKET_TYPE, WorldEngineMod.id("ship"),
                new TicketType(TICKET_TICKS, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION));
        aheadTicket = Registry.register(BuiltInRegistries.TICKET_TYPE, WorldEngineMod.id("ship_ahead"),
                new TicketType(TICKET_TICKS, TicketType.FLAG_LOADING));
        HostRiders.register();
        ServerPlayNetworking.registerGlobalReceiver(ShipPayloads.Resync.TYPE, (payload, context) -> {
            ShipHost host = of(context.player().level());
            if (host != null) {
                host.sync.resync(context.player().getUUID(), payload.id());
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(ShipPayloads.Pilot.TYPE, (payload, context) -> {
            SeatEntity seat = SeatEntity.of(context.player());
            if (seat != null) {
                seat.press(new PilotKeys(payload.keys()));
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(ShipPayloads.HoldNow.TYPE, (payload, context) -> {
            SeatEntity seat = SeatEntity.of(context.player());
            if (seat != null) {
                seat.hold(Hold.of(payload.heading(), payload.way()));
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(SpacePayloads.Warp.TYPE, (payload, context) -> {
            ShipHost host = of(context.player().level());
            if (host != null) {
                host.wish(context.player(), payload.times());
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
                            () -> ShipSync.players(overworld), PlanetTerrain.bands(),
                            SpaceTime.DayClock.of(overworld));
                    universe.loadAll();
                } catch (RuntimeException e) {
                    WorldEngineMod.LOGGER.error("World Engine could not start its ship host; ships stay still this "
                            + "session", e);
                    universe = null;
                }
            }
        });
        // Before vanilla confirms the players' own changes to them, which it does right after ticking the levels.
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (universe != null && universe.level == level) {
                universe.takeChanges(false);
                universe.sync.sendChanges();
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
                viewers, null, null);
    }

    /**
     * For GameTests: as {@link #forTest(ServerLevel, int, Supplier, Gravity)}, whose ships cross the planets' seams,
     * with its physics on the calling thread or, {@code threaded}, on one of its own.
     */
    public static ShipHost forSeamTest(ServerLevel level, int firstPlot, Supplier<Collection<ShipSync.Viewer>> viewers,
            Gravity gravity, boolean threaded) {
        return new ShipHost(level, threaded ? PhysicsThread.start(WorldEngineMod.core())
                : PhysicsThread.inline(WorldEngineMod.core()), Ships.startingAt(firstPlot), gravity, viewers,
                PlanetTerrain.bands(), null);
    }

    /**
     * For GameTests: a host for {@code level} as the universe has it, with {@code ships}, which fly over the planets and
     * into orbit, by the day clock {@code day}, with {@code physics}, one of {@link PhysicsThread}'s ways to run.
     */
    public static ShipHost forOrbitTest(ServerLevel level, Ships ships, Supplier<Collection<ShipSync.Viewer>> viewers,
            SpaceTime.DayClock day, Function<NativeCore, PhysicsThread> physics) {
        ShipHost host = new ShipHost(level, physics.apply(WorldEngineMod.core()), ships, ShipHost::gravityAt, viewers,
                PlanetTerrain.bands(), day);
        host.loadAll();
        return host;
    }

    /**
     * For GameTests: a host for {@code level} that takes over {@code ships}, as a starting server does with its saved
     * ships, with its physics on the calling thread.
     */
    public static ShipHost reloadForTest(ServerLevel level, Ships ships) {
        ShipHost host = new ShipHost(level, PhysicsThread.inline(WorldEngineMod.core()), ships,
                (x, y, z) -> TEST_GRAVITY, List::of, null, null);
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

    /** Every block that is set passes through here: ships hear of what changes in their plots. */
    public static void onBlockChanged(ServerLevel level, BlockPos pos, BlockState old, BlockState now) {
        int plot = Shipyard.plotAt(pos.getX(), pos.getZ());
        if (plot < 0 || old == now) {
            return;
        }
        for (ShipHost host : LIVE) {
            ShipRecord ship = host.level == level ? host.ships.inPlot(plot) : null;
            if (ship != null && host.added.contains(ship.id())) {
                host.changed(ship, pos, old, now);
            }
        }
    }

    private void changed(ShipRecord ship, BlockPos pos, BlockState old, BlockState now) {
        Changes changes = changed.computeIfAbsent(ship.id(), id -> new Changes());
        ship.setBlockCount(ship.blockCount() + (now.isAir() ? 0 : 1) - (old.isAir() ? 0 : 1));
        if (!now.getFluidState().isEmpty()) {
            changes.liquids.add(pos.immutable());
        }
        if (!now.isAir() && !(now.getBlock() instanceof LiquidBlock)) {
            BlockPos anchor = ship.anchor();
            ship.reachTo(pos.getX() - anchor.getX(), pos.getY() - anchor.getY(), pos.getZ() - anchor.getZ());
        }
        ship.parts().set(pos.getX() - ship.anchor().getX(), pos.getY() - ship.anchor().getY(),
                pos.getZ() - ship.anchor().getZ(), now);
        long cell = ShipCells.pack(pos.getX() - ship.anchor().getX(), pos.getY() - ship.anchor().getY(),
                pos.getZ() - ship.anchor().getZ());
        if (now.getBlock() instanceof TankBlock && !showing) {
            ship.propellant().fill(cell, TankBlock.amount(now));
        } else if (old.getBlock() instanceof TankBlock && !(now.getBlock() instanceof TankBlock)) {
            ship.propellant().forget(cell);
        }
        changes.body |= !BlockShapes.sameBody(level, pos, old, now);
        if (now.isAir() && !(old.getBlock() instanceof LiquidBlock)) {
            changes.gone.add(cell);
        }
        if (old.getBlock() instanceof DecouplerBlock && old.is(now.getBlock()) && !old.getValue(DecouplerBlock.FIRED)) {
            if (now.getValue(DecouplerBlock.FIRED)) {
                changes.fired.add(cell);
            } else if (now.getValue(DecouplerBlock.POWERED) && !old.getValue(DecouplerBlock.POWERED)) {
                changes.signals.add(cell);
            }
        }
        ships.setDirty();
        sync.onBlockUpdated(pos);
    }

    /** The gauges of {@code ship}'s tanks show what is in them. */
    private void showTanks(ShipRecord ship) {
        if (!added.contains(ship.id()) || !ship.propellant().takeStale()) {
            return;
        }
        showing = true;
        try {
            for (ShipParts.Tank tank : List.copyOf(ship.parts().tanks())) {
                BlockPos pos = at(ship, tank.key());
                BlockState state = level.getBlockState(pos);
                int shows = TankBlock.level(ship.propellant().in(tank), tank.capacity());
                if (state.getBlock() instanceof TankBlock && state.getValue(TankBlock.LEVEL) != shows) {
                    level.setBlock(pos, state.setValue(TankBlock.LEVEL, shows),
                            Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
            }
        } finally {
            showing = false;
        }
    }

    /** What is in the tank {@code state} at {@code pos}, in kg: in a ship, what the physics world last told. */
    public static double inTank(ServerLevel level, BlockPos pos, BlockState state) {
        if (Plots.at(level, pos) instanceof ShipRecord ship) {
            long cell = ShipCells.pack(pos.getX() - ship.anchor().getX(), pos.getY() - ship.anchor().getY(),
                    pos.getZ() - ship.anchor().getZ());
            for (ShipParts.Tank tank : ship.parts().tanks()) {
                if (tank.key() == cell) {
                    return ship.propellant().in(tank);
                }
            }
        }
        return TankBlock.amount(state);
    }

    /** From now on {@code amount} is in the tank {@code state} at {@code pos}, in kg. */
    public static void setInTank(ServerLevel level, BlockPos pos, BlockState state, double amount) {
        level.setBlock(pos, state.setValue(TankBlock.LEVEL,
                TankBlock.level(amount, ((TankBlock) state.getBlock()).capacity())), Block.UPDATE_ALL);
        if (Plots.at(level, pos) instanceof ShipRecord ship) {
            ship.propellant().fill(ShipCells.pack(pos.getX() - ship.anchor().getX(), pos.getY() - ship.anchor().getY(),
                    pos.getZ() - ship.anchor().getZ()), amount); // more exactly than its gauge tells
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

    /** True if {@code player} has been sent the ship {@code id} (0 for none), and so may see who is aboard. */
    public static boolean showsAboard(ServerPlayer player, int id) {
        ShipHost host = id == 0 ? null : of(player.level());
        return host != null && host.sync.sees(player.getUUID(), id);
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

    /** Whether the physics world has the terrain of the section that block column (x, z) is in at height {@code y}. */
    public boolean hasTerrain(double x, double y, double z) {
        return fed.containsKey(SectionPos.asLong(BlockPos.containing(x, y, z)));
    }

    /** For tests: waits until the physics world has done all it was told. */
    public void settle() {
        physics.ask(world -> true);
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
            if (there && ship.orbit() == null) {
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
        ship.parts().clear();
        boolean solid = readPlot(ship, blocks, null, null);
        restage(ship);
        if (!solid) {
            WorldEngineMod.LOGGER.error("Ship {}'s plot {} has nothing to collide with; forgetting the ship", id,
                    ship.plot());
            ships.remove(id);
            return false;
        }
        ShipOrbit orbit = ship.orbit();
        ShipMotion inOrbit = ship.inOrbit();
        if (orbit != null && (time == null || !isFinite(inOrbit) || orbit.body() < 0
                || orbit.body() >= Planets.ALL.size())) {
            WorldEngineMod.LOGGER.error("Ship {}'s orbit makes no sense; forgetting the ship", id);
            ships.remove(id);
            return false;
        }
        double g = gravityOf(ship);
        lastGravity.put(id, g);
        ship.setGravity(g);
        double[] water = ship.water();
        physics.submit(world -> {
            world.addShip(id, motion, blocks);
            if (water.length > 0) {
                world.setShipWater(id, water);
            }
            if (time == null) {
                world.setShipGravity(id, g);
            } else {
                world.setShipOverPlanet(id, true);
            }
            if (orbit != null) {
                world.putInOrbit(id, orbit.body(), inOrbit);
            }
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

    /**
     * Adds the blocks of {@code ship}'s plot to {@code blocks}, in the ship's frame, and widens the box from
     * {@code low} to {@code high} (null for none) to hold them; true if any collides.
     */
    private boolean readPlot(ShipRecord ship, ShipBlocks blocks, int[] low, int[] high) {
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
                    if (state.isAir()) {
                        continue;
                    }
                    collides |= BlockShapes.addToShip(blocks, dx, dy, dz, level, pos, state);
                    ship.parts().set(dx, dy, dz, state);
                    if (state.getBlock() instanceof TankBlock) {
                        ship.propellant().found(ShipCells.pack(dx, dy, dz), TankBlock.amount(state));
                    }
                    if (low != null) {
                        low[0] = Math.min(low[0], dx);
                        low[1] = Math.min(low[1], dy);
                        low[2] = Math.min(low[2], dz);
                        high[0] = Math.max(high[0], dx);
                        high[1] = Math.max(high[1], dy);
                        high[2] = Math.max(high[2], dz);
                    }
                }
            }
        }
        return collides;
    }

    /**
     * Takes what changed in the ships' plots since the last time: liquids run off, and ships whose shape or mass
     * changed are built again. Those that may come apart by it wait for the next tick to {@code begin}, right after:
     * then decouplers with a signal are fired too, and what doesn't hold together any more is kept in {@link #apart}.
     */
    void takeChanges(boolean begin) {
        if (changed.isEmpty()) {
            return;
        }
        for (Changes changes : List.copyOf(changed.values())) {
            List<BlockPos> liquids = List.copyOf(changes.liquids);
            changes.liquids.clear();
            for (BlockPos pos : liquids) {
                BlockState state = level.getBlockState(pos);
                BlockState dry = state.getBlock() instanceof LiquidBlock ? Blocks.AIR.defaultBlockState()
                        : ShipAssembly.dry(state);
                if (dry != state) {
                    level.setBlock(pos, dry, ShipAssembly.REMOVE_FLAGS);
                }
            }
        }
        for (int id : List.copyOf(changed.keySet())) {
            ShipRecord ship = ships.get(id);
            Changes changes = changed.get(id);
            if (ship != null && begin) {
                for (long cell : changes.signals.toLongArray()) {
                    ShipFlight.fire(level, ship, ship.parts().stages().with(cell));
                }
                changes.signals.clear();
            }
            boolean loose = ship != null && (!changes.fired.isEmpty() || !changes.torn.isEmpty()
                    || mayComeLoose(ship, changes.gone));
            if (ship == null || !changes.body && !loose && changes.signals.isEmpty()) {
                changed.remove(id);
            } else if ((begin || !loose && changes.signals.isEmpty()) && (!changes.fired.isEmpty() || changes.broke
                    || ticks - built.getOrDefault(id, Long.MIN_VALUE / 2) > ship.blockCount() / BLOCKS_PER_TICK)) {
                changed.remove(id);
                built.put(id, ticks);
                ShipPieces pieces = loose ? new ShipPieces(blocksOf(ship), changes.fired, changes.torn,
                        (cell, state) -> BlockShapes.collides(level, at(ship, cell), state)) : null;
                if (pieces != null && !pieces.pieces().isEmpty() && !pieces.whole()) {
                    apart.put(ship, pieces);
                } else if (changes.body) {
                    rebuild(ship);
                } else {
                    restage(ship);
                }
            }
        }
    }

    /** Something of {@code ship} broke: blocks that are gone already, and what is {@code torn}. */
    private void broke(ShipRecord ship, ShipJoints.Torn torn) {
        Changes changes = changed.computeIfAbsent(ship.id(), id -> new Changes());
        changes.broke = true;
        changes.torn.addAll(torn);
    }

    private static BlockPos at(ShipRecord ship, long cell) {
        return ship.anchor().offset(ShipCells.x(cell), ShipCells.y(cell), ShipCells.z(cell));
    }

    /**
     * Whether something of {@code ship} may have come loose as its blocks at {@code gone} aren't there any more. It
     * hasn't if around each of them those that were next to it still hang together, unless two of them were neighbours.
     */
    private boolean mayComeLoose(ShipRecord ship, LongSet gone) {
        for (long cell : gone) {
            Long2ObjectMap<BlockState> around = new Long2ObjectOpenHashMap<>();
            for (BlockPos pos : BlockPos.betweenClosed(-1, -1, -1, 1, 1, 1)) {
                long near = ShipCells.pack(ShipCells.x(cell) + pos.getX(), ShipCells.y(cell) + pos.getY(),
                        ShipCells.z(cell) + pos.getZ());
                BlockState state = level.getBlockState(at(ship, near));
                if (!state.isAir()) {
                    around.put(near, state);
                }
            }
            if (around.containsKey(cell)) {
                continue; // there is another one by now
            }
            Long2IntMap parts = ShipJoints.parts(around, ShipJoints::joined);
            int part = -1;
            for (Direction way : Direction.values()) {
                long next = ShipJoints.next(cell, way);
                int beside = parts.get(next);
                if (gone.contains(next) && beside < 0 || beside >= 0 && part >= 0 && beside != part) {
                    return true;
                }
                part = Math.max(part, beside);
            }
        }
        return false;
    }

    /** The blocks of {@code ship}, by their packed places in it. */
    private Long2ObjectMap<BlockState> blocksOf(ShipRecord ship) {
        Long2ObjectMap<BlockState> blocks = new Long2ObjectOpenHashMap<>(ship.blockCount());
        int[] min = ship.min();
        int[] max = ship.max();
        BlockPos anchor = ship.anchor();
        for (BlockPos pos : BlockPos.betweenClosed(anchor.offset(min[0], min[1], min[2]),
                anchor.offset(max[0], max[1], max[2]))) {
            BlockState state = level.getBlockState(pos);
            if (!state.isAir()) {
                blocks.put(ShipCells.pack(pos.getX() - anchor.getX(), pos.getY() - anchor.getY(),
                        pos.getZ() - anchor.getZ()), state);
            }
        }
        return blocks;
    }

    /** Finds out anew how the parts of {@code ship} are held together, and what its stages are good for. */
    private void restage(ShipRecord ship) {
        ShipParts parts = ship.parts();
        Long2DoubleMap masses = new Long2DoubleOpenHashMap();
        if (parts.staged()) {
            Long2ObjectMap<BlockState> blocks = blocksOf(ship);
            parts.setStages(ShipStages.of(blocks));
            for (Long2ObjectMap.Entry<BlockState> block : blocks.long2ObjectEntrySet()) {
                masses.put(block.getLongKey(), BlockShapes.mass(level, at(ship, block.getLongKey()), block.getValue()));
            }
        } else {
            parts.setStages(ShipStages.WHOLE);
        }
        ship.setPlan(StagePlan.of(parts, masses));
    }

    /**
     * Builds {@code ship}'s body again from its plot, moving as it was, with the water aboard where it was. A ship with
     * nothing left is gone; one with nothing left to collide with falls apart.
     */
    private void rebuild(ShipRecord ship) {
        int id = ship.id();
        if (ship.blockCount() > ShipBlocks.MAX_BLOCKS) {
            WorldEngineMod.LOGGER.warn("Ship {} has {} blocks, over the {} it may have; it moves as it did before",
                    id, ship.blockCount(), ShipBlocks.MAX_BLOCKS);
            return;
        }
        ShipBlocks blocks = new ShipBlocks();
        int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] high = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        if (!readPlot(ship, blocks, low, high)) {
            if (blocks.size() > 0) {
                BlockPos anchor = ship.anchor();
                for (BlockPos pos : BlockPos.betweenClosed(anchor.offset(low[0], low[1], low[2]),
                        anchor.offset(high[0], high[1], high[2]))) {
                    level.destroyBlock(pos, true);
                }
            }
            remove(id);
            return;
        }
        ship.setBox(low, high);
        ship.setBlockCount(blocks.size());
        restage(ship);
        ship.weighedSince(physics.queuedTicks());
        physics.submit(world -> {
            world.rebuildShip(id, blocks);
            ship.setMass(world.shipMass(id));
        });
    }

    // ------------------------------------------------------------------------------------------------ coming apart

    /**
     * {@code ship} falls into {@code pieces}. The first goes on as the ship it was; each other one is a new ship in a plot
     * of its own from now on, with the same places in it, and moves on from where it is as it moved. Whoever is aboard
     * stays with what is next to them. Fired decouplers push apart what they held together, and crumbs become items.
     *
     * <p>The physics world has done all that was queued, and the ship's record is as of that.
     */
    private void comeApart(ShipRecord ship, ShipPieces pieces) {
        List<ShipRecord> all = new ArrayList<>(List.of(ship));
        Long2ObjectMap<BlockState> left = new Long2ObjectOpenHashMap<>();
        pieces.pieces().forEach(piece -> left.putAll(piece.blocks()));
        for (long cell : pieces.crumbs()) {
            level.destroyBlock(at(ship, cell), true);
        }
        double ballast = ship.parts().ballastTanks() == 0 ? 0 : ship.ballast() / ship.parts().ballastTanks();
        for (ShipPieces.Piece piece : pieces.pieces().subList(1, pieces.pieces().size())) {
            ShipRecord other = ships.create(ship.anchorY(), piece.min(), piece.max(), piece.blocks().size(),
                    ship.motion());
            other.comeFrom(ship);
            other.propellant().takeOver(ship.propellant(), piece.blocks().keySet()); // before they leave its plot
            // Its body is made of what is in the old plot, as shapes may depend on neighbours; then all moves.
            ShipBlocks blocks = new ShipBlocks();
            boolean[] goes = new boolean[left.size()];
            int i = 0;
            for (var block : left.long2ObjectEntrySet()) {
                long cell = block.getLongKey();
                goes[i++] = piece.blocks().containsKey(cell);
                BlockShapes.addToShip(blocks, ShipCells.x(cell), ShipCells.y(cell), ShipCells.z(cell), level,
                        at(ship, cell), block.getValue());
            }
            ShipAssembly.move(level, piece.blocks().keySet(), ship.anchor(), other.anchor());
            piece.blocks().forEach((cell, state) -> {
                other.parts().set(ShipCells.x(cell), ShipCells.y(cell), ShipCells.z(cell), state);
                left.remove(cell);
            });
            restage(other);
            other.setBallast(ballast * other.parts().ballastTanks());
            physics.submit(world -> {
                world.splitShip(ship.id(), other.id(), blocks, goes);
                if (time == null) {
                    world.setShipGravity(other.id(), other.gravity());
                }
            });
            added.add(other.id());
            if (lastGood.containsKey(ship.id())) {
                lastGood.put(other.id(), lastGood.get(ship.id()));
            }
            lastGravity.put(other.id(), other.gravity());
            all.add(other);
        }
        changed.remove(ship.id()); // all that has just changed is known here
        ship.setBallast(ballast * ship.parts().ballastTanks());
        ship.setBox(pieces.pieces().getFirst().min(), pieces.pieces().getFirst().max());
        ship.setBlockCount(pieces.pieces().getFirst().blocks().size());
        restage(ship);
        if (all.size() == 1) {
            rebuild(ship);
            return;
        }
        goOn(all, pieces.joints());
        Map<ShipRecord, List<Entity>> moved = riders.part(ship, (place, on) -> all.get(pieces.at(place, on)),
                player -> sync.sees(player.getUUID(), ship.id()));
        for (ShipRecord other : all.subList(1, all.size())) {
            sync.part(ship, other, moved.getOrDefault(other, List.of()));
        }
        for (ShipPieces.Joint joint : pieces.joints()) {
            Vec3 middle = joint.middle().add(Vec3.atLowerCornerOf(ship.anchor()));
            level.sendParticles(ParticleTypes.CLOUD, middle.x, middle.y, middle.z, Math.min(10 * joint.count(), 60),
                    0.4 * Math.sqrt(joint.count()), 0.1, 0.4 * Math.sqrt(joint.count()), 0.05);
        }
        ships.setDirty();
    }

    /** The ships {@code all}, which were one, go on from where they are, pushed apart at {@code joints}. */
    private void goOn(List<ShipRecord> all, List<ShipPieces.Joint> joints) {
        record Now(ShipState state, ShipMass mass) {
        }
        for (ShipRecord ship : all) {
            flight.shareTanks(ship); // first, as they weigh so much
        }
        List<Now> now = physics.ask(world -> {
            for (ShipPieces.Joint joint : joints) {
                int one = all.get(joint.one()).id();
                int other = all.get(joint.other()).id();
                double a = world.shipMass(one).mass();
                double b = world.shipMass(other).mass();
                Vec3 push = joint.way().scale(Math.min(a * b / (a + b) * APART, joint.count() * DECOUPLER));
                Vec3 at = joint.middle();
                world.pushShip(other, push.x, push.y, push.z, at.x, at.y, at.z);
                world.pushShip(one, -push.x, -push.y, -push.z, at.x, at.y, at.z);
            }
            Map<Integer, ShipState> states = new HashMap<>();
            world.ships().forEach(state -> states.put(state.id(), state));
            return all.stream().map(ship -> new Now(states.get(ship.id()), world.shipMass(ship.id()))).toList();
        });
        if (now == null) {
            return; // the world has stopped, and all ships with it
        }
        for (int i = 0; i < all.size(); i++) {
            ShipRecord ship = all.get(i);
            ShipState state = now.get(i).state();
            ship.setMass(now.get(i).mass());
            if (state.orbit() == null) {
                ship.setMotion(state.motion());
            } else {
                ship.setOrbit(state.orbit(), state.motion());
            }
            ship.weighedSince(physics.queuedTicks());
            put.put(ship.id(), physics.queuedTicks());
        }
    }

    /** Removes ship {@code id} and clears its plot; false if there is no such ship. */
    public boolean remove(int id) {
        ShipRecord ship = ships.get(id);
        if (ship == null) {
            return false;
        }
        riders.leave(ship);
        ships.remove(id);
        changed.remove(id);
        built.remove(id);
        sync.removed(id);
        clearPlot(ship);
        lastGravity.remove(id);
        lastGood.remove(id);
        jumps.remove(id);
        put.remove(id);
        handedOver.remove(id);
        flight.forget(id);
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

    /** Gives ship {@code id} this velocity (m/s), where it is; false if there is no such ship on the ground's side. */
    public boolean setVelocity(int id, double vx, double vy, double vz) {
        ShipRecord ship = ships.get(id);
        if (ship == null || ship.orbit() != null) {
            return false;
        }
        ShipMotion m = ship.motion();
        return setMotion(id, new ShipMotion(m.x(), m.y(), m.z(), m.qx(), m.qy(), m.qz(), m.qw(), vx, vy, vz, m.wx(),
                m.wy(), m.wz()));
    }

    /**
     * Puts ship {@code id} somewhere else in the level, moving as {@code motion} says, also from orbit; false if there
     * is no such ship.
     */
    public boolean setMotion(int id, ShipMotion motion) {
        ShipRecord ship = ships.get(id);
        if (ship == null || !added.contains(id)) {
            return false;
        }
        if (ship.orbit() != null) {
            comeDown(ship, motion);
        } else {
            ship.setMotion(motion);
        }
        told(id);
        physics.submit(world -> world.setShipMotion(id, motion));
        return true;
    }

    /**
     * Puts ship {@code id}, wherever it is, in orbit about the planet {@code body} (its index in {@link Planets#ALL}),
     * moving as {@code motion} says ({@link ShipOrbit}); false if there is no such ship, or no space here.
     */
    public boolean putInOrbit(int id, int body, ShipMotion motion) {
        ShipRecord ship = ships.get(id);
        if (ship == null || !added.contains(id) || time == null) {
            return false;
        }
        goUp(ship, new ShipOrbit(body, 0, 0), motion);
        told(id);
        physics.submit(world -> world.putInOrbit(id, body, motion));
        return true;
    }

    /** Ship {@code id} was just put somewhere: whatever the physics world told of it before is out of date. */
    private void told(int id) {
        put.put(id, physics.queuedTicks());
        handedOver.remove(id);
        jumps.remove(id);
        ships.setDirty();
    }

    /** Time in orbit, or null where there is no space. */
    public SpaceTime time() {
        return time;
    }

    /** The clocks as of the last physics tick. */
    public SpaceClock clock() {
        return physics.latest().clock();
    }

    /**
     * Fills ship {@code id}'s inside with {@code water}, four numbers each (a place in the ship, then m³), instead of
     * what is there; false if there is no such ship.
     */
    public boolean setWater(int id, double[] water) {
        ShipRecord ship = ships.get(id);
        if (ship == null || !added.contains(id)) {
            return false;
        }
        ship.setWater(water);
        physics.submit(world -> world.setShipWater(id, water));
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
        if (!stopped) {
            burns.blocks(ships, physics, ticks);
            wrecks.obey(physics);
            wrecks.blocks(ships, this::broke);
            takeChanges(true);
            if (!apart.isEmpty()) {
                physics.ask(world -> true); // so that they are where the physics world has them
            }
        }
        if (!stopped && takeMotions()) {
            ships.setDirty();
        }
        apart.forEach(this::comeApart);
        apart.clear();
        all = ships.all();
        if (!stopped && seams != null) {
            for (ShipRecord ship : all) {
                if (added.contains(ship.id()) && !(time != null && handOver(ship)) && ship.orbit() == null) {
                    crossSeam(ship);
                }
            }
        }
        riders.tick(all);
        burns.crew(all, riders, ticks);
        wrecks.crew(ships, riders);
        wrecks.creak(all, ticks);
        if (!stopped) {
            for (ShipRecord ship : all) {
                if (added.contains(ship.id()) && flight.tick(ship, riders.seats())) {
                    ships.setDirty();
                }
            }
        }
        all.forEach(this::showTanks);
        sync.tick(riders, taken.clock(), warp());
        if (stopped) {
            return;
        }
        ticks++;
        if (this == universe && ticks % (TICKET_TICKS / 4) == 0) {
            readyPlots();
        }
        Set<Long> chunks = new HashSet<>();
        for (ShipRecord ship : ships.all()) {
            if (ship.orbit() != null) {
                ship.setPull(pullOf(ship));
                if (ticks % GRAVITY_TICKS == 0) {
                    updateGravity(ship);
                }
                if (ticks % (TICKET_TICKS / 4) == 0) {
                    prepareLanding(ship);
                }
                continue;
            }
            needTerrainAround(ship, ship.motion(), chunks);
            if (ticks % (TICKET_TICKS / 4) == 0) {
                loadAhead(ship);
                if (time != null && altitude(ship) > GROUND_FROM) {
                    sync.keepPlotLoaded(ship); // those aboard may soon be there
                }
            }
            if (seams != null) {
                needTerrainAcross(ship, chunks);
            }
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
            guessed.remove(key);
            physics.submit(world -> world.clearSection(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key)));
            return true;
        });
        double warp = 1;
        if (time != null) {
            time.tick(taken, riders.seats());
            warp = time.warp();
            SpaceClock now = time.now();
            physics.submit(world -> world.setPlanets(now.planets(), now.pace()));
        }
        if (physics.pendingTicks() < MAX_PENDING_TICKS) {
            physics.tick(warp, wrecks::look);
            if (time != null) {
                time.ticked();
            }
        }
    }

    /**
     * {@code pilot} would like time in orbit to go {@code times} as fast, if they fly a ship there. All others who do
     * and want it slower are told, as it is up to them now. With burning engines or in the air there is no warp, so then
     * nothing is wished for, and they are told that.
     */
    public void wish(ServerPlayer pilot, double times) {
        ShipRecord flown = inOrbit(pilot);
        if (time == null || flown == null) {
            return;
        }
        if (times > 1 && flown.burns()) {
            pilot.sendOverlayMessage(Component.translatable("hud.worldengine.wish.engines"));
            return;
        }
        if (times > 1 && flown.air().density() > 0) {
            pilot.sendOverlayMessage(Component.translatable("hud.worldengine.wish.air"));
            return;
        }
        double before = time.wish(pilot.getUUID());
        time.wish(pilot.getUUID(), times);
        double wish = time.wish(pilot.getUUID());
        for (SeatEntity seat : riders.seats()) {
            if (seat.getFirstPassenger() instanceof ServerPlayer other && other != pilot && wish > before
                    && inOrbit(other) != null && time.wish(other.getUUID()) < wish) {
                other.sendOverlayMessage(Component.translatable("hud.worldengine.wish", pilot.getDisplayName(),
                        Math.round(wish), Component.keybind("key.worldengine.warp_up")));
            }
        }
    }

    /** The ship in orbit that {@code player} flies, or null. */
    private static ShipRecord inOrbit(ServerPlayer player) {
        SeatEntity seat = SeatEntity.of(player);
        return seat != null && seat.ship() instanceof ShipRecord ship && ship.orbit() != null ? ship : null;
    }

    private double warp() {
        return time == null ? 1 : time.warp();
    }

    /** Copies the physics world's latest states into the ship records; true if any ship moved, or its water did. */
    private boolean takeMotions() {
        boolean moved = false;
        PhysicsSnapshot latest = physics.latest();
        taken = latest;
        for (ShipState state : latest.ships()) {
            ShipRecord ship = ships.get(state.id());
            if (ship == null) {
                continue;
            }
            moved |= ship.setAfloat(state.afloat(), state.holds());
            moved |= ship.propellant().take(state.tanks(), latest.tick());
            ship.setAir(state.air());
            ship.setSkin(state.skin());
            ship.setStress(state.stress());
            ShipMass mass = ship.mass();
            if (mass != null && latest.tick() > ship.weighedSince() && (mass.mass() != state.mass() || mass.cx() != state.cx() || mass.cy() != state.cy()
                    || mass.cz() != state.cz())) {
                ship.setMass(new ShipMass(state.mass(), state.cx(), state.cy(), state.cz(), mass.inertia()));
            }
            if (latest.tick() <= put.getOrDefault(ship.id(), -1L)) {
                continue;
            }
            if (state.orbit() != null) {
                int body = ship.orbit() == null ? -1 : ship.orbit().body();
                goUp(ship, state.orbit(), state.motion());
                ship.setWeight(0, 1, false); // for when it comes down again: clients then know it already
                if (body != state.orbit().body()) {
                    updateGravity(ship);
                }
                moved = true;
                continue;
            }
            if (ship.orbit() != null) {
                comeDown(ship, state.motion());
                ship.setWeight(state.weight(), GroundWeight.share(ship.motion().x(), ship.motion().z()), true);
                updateGravity(ship);
                moved = true;
                continue;
            }
            ship.setWeight(state.weight(), GroundWeight.share(ship.motion().x(), ship.motion().z()), false);
            SeamJumps jumped = jumps.get(state.id());
            ShipMotion motion = jumped == null ? state.motion() : jumped.catchUp(latest.tick(), state.motion());
            if (!motion.equals(ship.motion())) {
                ship.setMotion(motion);
                moved = true;
            }
        }
        return moved;
    }

    // ------------------------------------------------------------------------------------------------ orbit

    /** How high {@code ship} is above the datum of the planet it is at, in metres. */
    public static double altitude(ShipRecord ship) {
        if (ship.orbit() == null) {
            return middle(ship).y - LevelShape.SEA_LEVEL;
        }
        ShipMotion at = ship.inOrbit();
        return Math.sqrt(at.x() * at.x() + at.y() * at.y() + at.z() * at.z())
                - Planets.ALL.get(ship.orbit().body()).radius();
    }

    /**
     * Has the physics world take {@code ship} into orbit once it is high enough, or down once it is low enough; true
     * until that has answered. By altitude alone: a fast ship that is low has to be able to hit the ground.
     */
    private boolean handOver(ShipRecord ship) {
        int id = ship.id();
        Long told = handedOver.get(id);
        if (told != null) {
            if (taken.tick() <= told) { // not what may have come since: the record isn't of that
                return true;
            }
            handedOver.remove(id);
        }
        boolean up = ship.orbit() == null;
        double altitude = altitude(ship);
        if (up ? altitude < ORBIT_FROM : altitude > GROUND_FROM) {
            return false;
        }
        handedOver.put(id, physics.queuedTicks());
        physics.submit(world -> {
            if (up) {
                world.enterOrbit(id); // or not yet, by a planet's corner, where there is no ground
            } else {
                world.leaveOrbit(id);
            }
        });
        return true;
    }

    /** {@code ship} is in {@code orbit}, at its plot; if it wasn't before, everyone aboard goes there with it. */
    private void goUp(ShipRecord ship, ShipOrbit orbit, ShipMotion inOrbit) {
        if (ship.orbit() == null) {
            sync.toOrbit(ship, orbit.body(), inOrbit, taken.clock(), warp());
            jump(ship, ship.berth());
            jumps.remove(ship.id());
            lastGood.remove(ship.id());
        }
        ship.setOrbit(orbit, inOrbit);
    }

    /** {@code ship} comes back from orbit, moving as {@code motion}, with all there is at its plot. */
    private void comeDown(ShipRecord ship, ShipMotion motion) {
        List<Entity> others = riders.gather(ship);
        ShipJump jump = jump(ship, motion);
        ship.comeDown(motion);
        for (Entity other : others) {
            riders.bring(other, ship, jump);
        }
    }

    /** Everyone aboard {@code ship} goes to where it will be, at {@code to}. */
    private ShipJump jump(ShipRecord ship, ShipMotion to) {
        ShipJump jump = ship.frame().jumpTo(ShipRecord.frameOf(to));
        sync.handOff(ship, to); // first, as in crossSeam
        riders.jump(ship, jump, player -> sync.sees(player.getUUID(), ship.id()));
        return jump;
    }

    /** What pulls on those aboard {@code ship}, which is in orbit. */
    private static Pull pullOf(ShipRecord ship) {
        ShipMass mass = ship.mass();
        Vec3 aft = mass == null ? Vec3.ZERO
                : ship.thrust().scale(-1 / (mass.mass() * Planets.HOME.surfaceGravity()));
        return new Pull(ship.parts().gravity(), aft);
    }

    /** Has the ground loaded where {@code ship}, in orbit, is about to come down. */
    private void prepareLanding(ShipRecord ship) {
        ShipMotion m = ship.inOrbit();
        int body = ship.orbit().body();
        PlanetSpec planet = Planets.ALL.get(body);
        SpaceState now = new SpaceState(m.x(), m.y(), m.z(), m.vx(), m.vy(), m.vz());
        double sinking = -(m.x() * m.vx() + m.y() * m.vy() + m.z() * m.vz()) / now.distance();
        double after = (now.distance() - planet.radius() - GROUND_FROM) / sinking;
        if (!(sinking > 0) || after > LANDING_SECONDS) {
            return;
        }
        NativeOrbits orbits = WorldEngineMod.core().orbits();
        OverGround there = orbits.toSurface(body, orbits.propagate(body, now, after), clock().after(after));
        PlanetFace face = PlanetFace.fromId(there.face());
        level.getChunkSource().addTicketWithRadius(aheadTicket, new ChunkPos(
                Mth.floor(planet.layout().faceOriginX(face) + there.x()) >> 4,
                Mth.floor(planet.layout().faceOriginZ(face) + there.z()) >> 4), 3);
        // What is aboard, or floats beside it, must be there to come along.
        sync.keepPlotLoaded(ship);
        level.getChunkSource().addTicketWithRadius(aheadTicket, ChunkPos.containing(ship.anchor()),
                Mth.ceil(ShipRides.ORBIT_REACH / 16) + 1);
    }

    // ------------------------------------------------------------------------------------------------ seams

    /** The middle of {@code ship}'s mass in the world: where it is, to a seam. */
    private static Vec3 middle(ShipRecord ship) {
        ShipMass mass = ship.mass();
        return ship.frame().toWorld(mass == null ? ship.box().getCenter() : new Vec3(mass.cx(), mass.cy(), mass.cz()));
    }

    /**
     * Takes {@code ship} to the neighbouring face once its middle has got to the middle of an overlap band, where
     * everything crosses ({@link SeamCrossingHandler}). Near a planet's corner there is nothing to cross to: there it
     * stays where it last was, without its speed along the ground.
     */
    private void crossSeam(ShipRecord ship) {
        int id = ship.id();
        Vec3 at = middle(ship);
        int bx = Mth.floor(at.x);
        int bz = Mth.floor(at.z);
        SeamBand here = seams.at(bx, bz);
        SeamBand band = here == null && Planets.at(bx, bz) == null ? passed(lastGood.get(id), at) : here;
        if (band != null && band.depth(at.x, at.z) >= SeamBands.TELEPORT_DEPTH) {
            SeamJump jump = SeamJump.across(band);
            sync.jump(ship, jump); // first, so that all vanilla sends of whom it takes along is of the other side
            riders.jump(ship, jump, player -> sync.sees(player.getUUID(), id));
            UnaryOperator<ShipMotion> across = m -> SeamSpeed.across(WorldEngineMod.core().orbits(), band, m);
            ShipMotion there = across.apply(ship.motion());
            ship.jump(jump);
            ship.setMotion(there);
            jumps.computeIfAbsent(id, i -> new SeamJumps()).add(physics.queuedTicks(), across);
            physics.submit(world -> world.setShipMotion(id, across.apply(motionOf(world, id))));
            lastGood.put(id, jump.move(at));
            ships.setDirty();
        } else if (band != null || Planets.at(bx, bz) != null) {
            lastGood.put(id, at);
        } else {
            Vec3 good = lastGood.get(id);
            if (!near(good, at)) {
                lastGood.remove(id); // put where nothing is
                return;
            }
            ShipMotion m = ship.motion();
            setMotion(id, new ShipMotion(m.x() + good.x - at.x, m.y(), m.z() + good.z - at.z, m.qx(), m.qy(), m.qz(),
                    m.qw(), 0, m.vy(), 0, m.wx(), m.wy(), m.wz()));
        }
    }

    /** Whether a ship may have flown from {@code good} to {@code at} in a tick. */
    private static boolean near(Vec3 good, Vec3 at) {
        return good != null && Math.abs(good.x - at.x) <= PUT && Math.abs(good.z - at.z) <= PUT;
    }

    /** The band that a ship flew all the way over within a tick, from {@code good} to {@code at}, or null. */
    private SeamBand passed(Vec3 good, Vec3 at) {
        if (near(good, at)) {
            for (int i = 1; i < 32; i++) {
                Vec3 on = good.lerp(at, i / 32.0);
                SeamBand band = seams.at(Mth.floor(on.x), Mth.floor(on.z));
                if (band != null && band.depth(on.x, on.z) >= SeamBands.TELEPORT_DEPTH) {
                    return band;
                }
            }
        }
        return null;
    }

    private static ShipMotion motionOf(NativeCore.PhysicsWorld world, int id) {
        return world.ships().stream().filter(s -> s.id() == id).findFirst().orElseThrow().motion();
    }

    /**
     * Gets the ground ready on the other side of every seam that {@code ship} is near: around where it would be there
     * now, which is the same ground, and around where it will come out.
     */
    private void needTerrainAcross(ShipRecord ship, Set<Long> chunks) {
        Vec3 at = middle(ship);
        ShipMotion m = ship.motion();
        for (SeamBand band : seams.near(at.x, at.z, SeamBands.WIDTH)) {
            needTerrainAround(ship, SeamJump.across(band).move(m), chunks);
        }
        if (ticks % SeamCrossingHandler.PRELOAD_REFRESH_TICKS == 0) {
            double wide = Math.max(ship.worldBox().getXsize(), ship.worldBox().getZsize()) / 2;
            for (double[] target : seams.preloadTargets(at.x, at.z, m.vx(), m.vz())) {
                SeamCrossingHandler.preload(level, target, Math.min(8, SeamCrossingHandler.PRELOAD_RADIUS
                        + Mth.ceil(wide / 16)), level.players().stream().anyMatch(p -> Riding.ship(p) == ship.id()));
            }
        }
    }

    /**
     * Marks the sections around {@code ship}, moving as {@code motion}, needed, feeds the new ones, and keeps their
     * chunks loaded.
     */
    private void needTerrainAround(ShipRecord ship, ShipMotion motion, Set<Long> chunks) {
        double[] box = ShipGeometry.worldBox(motion, ship.min(), ship.max(), MARGIN);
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
                    if (time != null) {
                        guess(sx, sz, sy0, sy1);
                    }
                    continue;
                }
                // A submarine must know how deep it is, so the water above goes along up to its surface.
                for (int sy = sy0; sy <= maxSectionY && (sy <= sy1 || hasFluid(chunk, sy - 1)); sy++) {
                    long key = SectionPos.asLong(sx, sy, sz);
                    if (fed.put(key, ticks) == null || guessed.remove(key)) {
                        feed(key, chunk);
                    }
                }
            }
        }
    }

    /**
     * Gives the physics world sections {@code sy0} to {@code sy1} of a chunk that isn't loaded yet, as the generator will
     * make them, until it is there.
     */
    private void guess(int sx, int sz, int sy0, int sy1) {
        for (int sy = sy0; sy <= sy1; sy++) {
            long key = SectionPos.asLong(sx, sy, sz);
            if (fed.put(key, ticks) == null) {
                guessed.add(key);
                PlanetTerrain.ChunkTerrain terrain = terrains.computeIfAbsent(ChunkPos.pack(sx, sz),
                        chunk -> PlanetTerrain.chunk(sx << 4, sz << 4, level.getSeed()));
                if (terrain != null) {
                    TerrainSection section = GuessedGround.section(terrain, sy);
                    int y = sy;
                    physics.submit(world -> world.setSection(sx, y, sz, section));
                }
            }
        }
    }

    private boolean hasFluid(LevelChunk chunk, int sy) {
        return sy >= level.getMinSectionY() && chunk.getSection(level.getSectionIndexFromSectionY(sy)).hasFluid();
    }

    /**
     * Loads the ground where {@code ship} is going. It is generated about as fast as a ship flies at 100 m/s, so what
     * it may hit comes before what is only seen: a ticket of radius 2 comes before most of a player's.
     */
    private void loadAhead(ShipRecord ship) {
        ShipMotion m = ship.motion();
        double speed = Math.hypot(m.vx(), m.vz());
        if (speed < AHEAD_SPEED) {
            return;
        }
        Vec3 at = middle(ship);
        double reach = Math.min(speed * AHEAD_SECONDS, MAX_AHEAD);
        for (double d = 16; d <= reach; d += 16) {
            double t = d / speed;
            if (at.y + m.vy() * t - ship.gravity() * t * t / 2 > level.getMaxY() + 64) {
                continue; // it will still be over all there is
            }
            level.getChunkSource().addTicketWithRadius(aheadTicket, new ChunkPos(
                    Mth.floor(at.x + m.vx() * t) >> 4, Mth.floor(at.z + m.vz() * t) >> 4), 2);
        }
    }

    /** Loads the next few plots, wherever there are blocks in one now: each piece of a ship that breaks needs one. */
    private void readyPlots() {
        int[] box = null;
        for (ShipRecord ship : ships.all()) {
            int[] min = ship.min();
            int[] max = ship.max();
            box = box == null ? new int[] {min[0], min[2], max[0], max[2]} : new int[] {Math.min(box[0], min[0]),
                Math.min(box[1], min[2]), Math.max(box[2], max[0]), Math.max(box[3], max[2])};
        }
        if (box == null) {
            return;
        }
        for (int plot = ships.nextPlot(); plot < ships.nextPlot() + PLOTS_READY; plot++) {
            int x = Shipyard.anchorX(plot);
            int z = Shipyard.anchorZ(plot);
            for (int cx = x + box[0] - 1 >> 4; cx <= x + box[2] + 1 >> 4; cx++) {
                for (int cz = z + box[1] - 1 >> 4; cz <= z + box[3] + 1 >> 4; cz++) {
                    level.getChunkSource().addTicketWithRadius(aheadTicket, new ChunkPos(cx, cz), 1);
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
        double g = gravityOf(ship);
        Double last = lastGravity.get(ship.id());
        if (last == null || Math.abs(last - g) > 1e-6) {
            lastGravity.put(ship.id(), g);
            ship.setGravity(g);
            int id = ship.id();
            if (time == null) { // otherwise the core knows
                physics.submit(world -> world.setShipGravity(id, g));
            }
        }
    }

    /** How strongly the planet pulls {@code ship} where it is, in m/s². */
    private double gravityOf(ShipRecord ship) {
        if (ship.orbit() != null) {
            return Planets.ALL.get(ship.orbit().body()).gravityAt(altitude(ship));
        }
        ShipMotion m = ship.motion();
        return gravity.at(m.x(), m.y(), m.z());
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
        try {
            physics.close();
            if (takeMotions()) { // whoever is aboard still goes along if that takes a ship into orbit or down
                ships.setDirty();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        riders.close();
        if (time != null) {
            time.close();
        }
        LIVE.remove(this);
    }
}
