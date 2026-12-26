package io.github.chabelabela.worldengine.nativebridge;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Java view of the Rust core's C ABI ({@code core/crates/we-ffi/src/lib.rs}).
 * Keep the descriptors here in lock-step with the Rust signatures and bump
 * {@link #EXPECTED_ABI_VERSION} together with {@code WE_ABI_VERSION}.
 */
public final class NativeCore {
    public static final int EXPECTED_ABI_VERSION = 20;

    /** Largest region {@link #terrainColumns} accepts, in columns. */
    public static final int MAX_COLUMNS = 1 << 20; // keep equal to we_planet::MAX_COLUMNS
    /** {@code WE_SEAM_NOT_FOLDABLE}: {@code we_seam_cross} left the point where it is. */
    private static final int SEAM_NOT_FOLDABLE = 1;
    /**
     * Doubles per ship record from {@code we_physics_read_ships}: the id, the motion, 1 if asleep, how it lies in the
     * water and its hull's number, its orbit, how much of its weight something holds up, its mass, the air around it, how it
     * moves through that, and its centre of mass.
     */
    private static final int SHIP_RECORD = 42;
    private static final double[] NO_TANKS = new double[0];

    private final MethodHandle abiVersionFn;
    private final MethodHandle terrainColumnsFn;
    private final MethodHandle terrainVersionFn;
    private final MethodHandle seamCrossFn;
    private final MethodHandle localSkyFn;
    private final MethodHandle physicsNewFn;
    private final MethodHandle physicsFreeFn;
    private final MethodHandle setSectionFn;
    private final MethodHandle clearSectionFn;
    private final MethodHandle addShipFn;
    private final MethodHandle removeShipFn;
    private final MethodHandle setShipMotionFn;
    private final MethodHandle setShipGravityFn;
    private final MethodHandle setShipControlsFn;
    private final MethodHandle setShipSteeringFn;
    private final MethodHandle setShipHeadingFn;
    private final MethodHandle setShipPartsFn;
    private final MethodHandle setShipTanksFn;
    private final MethodHandle readShipTanksFn;
    private final MethodHandle splitShipFn;
    private final MethodHandle pushShipFn;
    private final MethodHandle takeBurntFn;
    private final MethodHandle takeDamageFn;
    private final MethodHandle setBreakingFn;
    private final MethodHandle setShipOverPlanetFn;
    private final MethodHandle enterOrbitFn;
    private final MethodHandle leaveOrbitFn;
    private final MethodHandle putInOrbitFn;
    private final MethodHandle setClockFn;
    private final MethodHandle setPlanetsFn;
    private final MethodHandle readClockFn;
    private final MethodHandle advanceFn;
    private final MethodHandle shipCountFn;
    private final MethodHandle readShipsFn;
    private final MethodHandle shipMassFn;
    private final MethodHandle setSectionWaterFn;
    private final MethodHandle rebuildShipFn;
    private final MethodHandle setShipFittingsFn;
    private final MethodHandle setShipWaterFn;
    private final MethodHandle readShipWaterFn;
    private final MethodHandle readShipSpacesFn;
    private final MethodHandle readShipLevelsFn;
    private final NativeOrbits orbits;
    private final NativeFar far;

    private NativeCore(SymbolLookup lib) {
        abiVersionFn = handle(lib, "we_abi_version", FunctionDescriptor.of(JAVA_INT));
        terrainColumnsFn = handle(lib, "we_terrain_columns", FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT,
                        JAVA_INT, JAVA_INT, ADDRESS, ADDRESS));
        terrainVersionFn = handle(lib, "we_terrain_version", FunctionDescriptor.of(JAVA_INT));
        seamCrossFn = handle(lib, "we_seam_cross", FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE,
                        JAVA_FLOAT, ADDRESS));
        localSkyFn = handle(lib, "we_local_sky", FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_DOUBLE, JAVA_DOUBLE, ADDRESS));
        physicsNewFn = handle(lib, "we_physics_new", FunctionDescriptor.of(ADDRESS));
        physicsFreeFn = handle(lib, "we_physics_free", FunctionDescriptor.ofVoid(ADDRESS));
        setSectionFn = handle(lib, "we_physics_set_section", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));
        clearSectionFn = handle(lib, "we_physics_clear_section", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT));
        addShipFn = handle(lib, "we_physics_add_ship", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS,
                        JAVA_INT));
        removeShipFn = handle(lib, "we_physics_remove_ship", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        setShipMotionFn = handle(lib, "we_physics_set_ship_motion", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
        setShipGravityFn = handle(lib, "we_physics_set_ship_gravity", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_DOUBLE));
        setShipControlsFn = handle(lib, "we_physics_set_ship_controls", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
        setShipSteeringFn = handle(lib, "we_physics_set_ship_steering", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_DOUBLE, ADDRESS, JAVA_INT));
        setShipHeadingFn = handle(lib, "we_physics_set_ship_heading",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
        setShipPartsFn = handle(lib, "we_physics_set_ship_parts", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT,
                ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT));
        setShipTanksFn = handle(lib, "we_physics_set_ship_tanks",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
        splitShipFn = handle(lib, "we_physics_split_ship", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT,
                ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
        pushShipFn = handle(lib, "we_physics_push_ship", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_DOUBLE,
                JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE));
        FunctionDescriptor ofShip = FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT);
        setShipOverPlanetFn = handle(lib, "we_physics_set_ship_over_planet",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT));
        enterOrbitFn = handle(lib, "we_physics_enter_orbit", ofShip);
        leaveOrbitFn = handle(lib, "we_physics_leave_orbit", ofShip);
        putInOrbitFn = handle(lib, "we_physics_put_in_orbit",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
        setClockFn = handle(lib, "we_physics_set_clock",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE));
        setPlanetsFn = handle(lib, "we_physics_set_planets",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_DOUBLE, JAVA_DOUBLE));
        readClockFn = handle(lib, "we_physics_read_clock", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        advanceFn = handle(lib, "we_physics_advance",
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_DOUBLE));
        shipCountFn = handle(lib, "we_physics_ship_count", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        readShipsFn = handle(lib, "we_physics_read_ships", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));
        shipMassFn = handle(lib, "we_physics_ship_mass", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
        setSectionWaterFn = handle(lib, "we_physics_set_section_water", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS));
        rebuildShipFn = handle(lib, "we_physics_rebuild_ship", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
        setShipFittingsFn = handle(lib, "we_physics_set_ship_fittings", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT));
        setShipWaterFn = handle(lib, "we_physics_set_ship_water", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
        FunctionDescriptor readOfShip = FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT);
        readShipWaterFn = handle(lib, "we_physics_read_ship_water", readOfShip);
        takeBurntFn = handle(lib, "we_physics_take_burnt", readOfShip);
        takeDamageFn = handle(lib, "we_physics_take_damage", readOfShip);
        setBreakingFn = handle(lib, "we_physics_set_breaking", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        readShipTanksFn = handle(lib, "we_physics_read_ship_tanks", readOfShip);
        readShipSpacesFn = handle(lib, "we_physics_read_ship_spaces", readOfShip);
        readShipLevelsFn = handle(lib, "we_physics_read_ship_levels", readOfShip);
        orbits = new NativeOrbits(lib);
        far = new NativeFar(lib);
    }

    /** Load the library at {@code library} for the lifetime of the JVM and check its ABI version. */
    public static NativeCore load(Path library) {
        SymbolLookup lib;
        try {
            lib = SymbolLookup.libraryLookup(library, Arena.global());
        } catch (IllegalArgumentException e) {
            throw new NativeCoreException("Could not load the World Engine core from " + library, e);
        }
        // Check the version before looking up anything newer, so a stale library
        // reports a version mismatch instead of a missing symbol.
        int abi = readAbiVersion(lib);
        if (abi != EXPECTED_ABI_VERSION) {
            throw new NativeCoreException("World Engine core at " + library + " has ABI v" + abi
                    + ", but this mod needs v" + EXPECTED_ABI_VERSION);
        }
        return new NativeCore(lib);
    }

    private static int readAbiVersion(SymbolLookup lib) {
        MethodHandle abiVersion = handle(lib, "we_abi_version", FunctionDescriptor.of(JAVA_INT));
        try {
            return (int) abiVersion.invokeExact();
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    static MethodHandle handle(SymbolLookup lib, String name, FunctionDescriptor signature) {
        MemorySegment function = lib.find(name)
                .orElseThrow(() -> new NativeCoreException("Missing native symbol " + name));
        return Linker.nativeLinker().downcallHandle(function, signature);
    }

    static NativeCoreException wrap(Throwable t) {
        if (t instanceof Error e) {
            throw e; // OutOfMemoryError, StackOverflowError etc. must not be disguised
        }
        return t instanceof NativeCoreException e ? e : new NativeCoreException("Native call failed", t);
    }

    static void check(int status, String call) {
        if (status < 0) {
            throw new NativeCoreException(call + " failed with status " + status);
        }
    }

    /** Like {@link #check}, naming the statuses a physics call about ship {@code id} can return. */
    /** What the core says if there is no planet's surface at a ship. */
    private static final int NO_PLANET = -6;

    private static void checkShip(int status, String call, int id) {
        switch (status) {
            case -2 -> throw new NativeCoreException(call + ": no ship " + id);
            case -3 -> throw new NativeCoreException(call + ": invalid arguments for ship " + id);
            case -4 -> throw new NativeCoreException(call + ": ship " + id + " already exists");
            case -5 -> throw new NativeCoreException(call + ": ship " + id + " is in the other frame");
            case NO_PLANET -> throw new NativeCoreException(call + ": no planet's surface at ship " + id);
            default -> check(status, call);
        }
    }

    /** A segment holding {@code values}, or NULL if there are none (the core accepts NULL for an empty array). */
    private static MemorySegment doubles(Arena arena, double[] values) {
        return values.length == 0 ? MemorySegment.NULL : arena.allocateFrom(JAVA_DOUBLE, values);
    }

    public int abiVersion() {
        try {
            return (int) abiVersionFn.invokeExact();
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** The terrain model's version ({@code we_planet::TERRAIN_VERSION}); worlds record it. */
    public int terrainVersion() {
        try {
            return (int) terrainVersionFn.invokeExact();
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /**
     * Terrain for a {@code countX} by {@code countZ} block of columns whose north-west cell is
     * ({@code x0}, {@code z0}) on {@code face} (0-5, {@code we_frames::Face}) of a planet with
     * {@code cells} blocks per face edge, generated from {@code seed}.
     *
     * <p>Unlike {@link PhysicsWorld}, this is stateless and thread-safe: world-generation threads may
     * call it concurrently.
     */
    public TerrainColumns terrainColumns(
            long seed, int cells, PlanetKind kind, int face, int x0, int z0, int countX, int countZ) {
        Objects.requireNonNull(kind, "kind");
        if (countX < 0 || countZ < 0) {
            throw new NativeCoreException("Negative region size " + countX + " x " + countZ);
        }
        long n = (long) countX * countZ;
        if (n > MAX_COLUMNS) {
            throw new NativeCoreException("Region of " + n + " columns exceeds " + MAX_COLUMNS);
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment heights = arena.allocate(JAVA_INT, Math.max((int) n, 1));
            MemorySegment biomes = arena.allocate(JAVA_BYTE, Math.max((int) n, 1));
            check((int) terrainColumnsFn.invokeExact(
                    seed, cells, kind.id(), face, x0, z0, countX, countZ, heights, biomes),
                    "we_terrain_columns");
            return new TerrainColumns(countX, countZ,
                    heights.asSlice(0, n * Integer.BYTES).toArray(JAVA_INT),
                    biomes.asSlice(0, n).toArray(JAVA_BYTE));
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /**
     * Carries grid point ({@code x}, {@code z}) of {@code face} (0-5), which lies beyond one of the face's edges, onto
     * the neighbouring face of a planet with {@code cells} blocks per face edge, rotating the grid velocity
     * ({@code vx} east, {@code vz} south) and the Minecraft {@code yaw} with it. Returns null if the point can't be
     * folded: it is on its face, beyond a corner, or more than one face width out.
     *
     * <p>Stateless and thread-safe, like {@link #terrainColumns}.
     */
    public SeamCrossing seamCross(int cells, int face, double x, double z, double vx, double vz, float yaw) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_DOUBLE, 7);
            int status = (int) seamCrossFn.invokeExact(cells, face, x, z, vx, vz, yaw, out);
            if (status == SEAM_NOT_FOLDABLE) {
                return null;
            }
            check(status, "we_seam_cross");
            double[] r = out.toArray(JAVA_DOUBLE);
            return new SeamCrossing((int) r[0], r[1], r[2], (int) r[3], r[4], r[5], (float) r[6]);
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /**
     * The sky over grid point ({@code x}, {@code z}) of {@code face} (0-5) on a planet with {@code cells} blocks per
     * face edge: its longitude and latitude, and the tilt that turns Minecraft's equatorial sky into the sky there.
     *
     * <p>Stateless and thread-safe, like {@link #terrainColumns}.
     */
    public LocalSky localSky(int cells, int face, double x, double z) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_DOUBLE, 11);
            check((int) localSkyFn.invokeExact(cells, face, x, z, out), "we_local_sky");
            double[] r = out.toArray(JAVA_DOUBLE);
            return new LocalSky(r[0], r[1], Arrays.copyOfRange(r, 2, 11));
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** The celestial bodies and orbits about them. */
    public NativeOrbits orbits() {
        return orbits;
    }

    /** The far terrain: tiles of planets' ground, and what they are drawn with. */
    public NativeFar far() {
        return far;
    }

    /** A new, empty physics world (we-sim): terrain sections and ships, on planets and in orbit, stepped at 60 Hz. */
    public PhysicsWorld newPhysicsWorld() {
        MemorySegment handle;
        try {
            handle = (MemorySegment) physicsNewFn.invokeExact();
        } catch (Throwable t) {
            throw wrap(t);
        }
        if (handle.equals(MemorySegment.NULL)) {
            throw new NativeCoreException("we_physics_new returned null");
        }
        return new PhysicsWorld(handle);
    }

    /**
     * Owns one native physics world: terrain fed a 16x16x16 section at a time, and ships, each a rigid body made of
     * its blocks. Not thread-safe: calls must not overlap, though they may come from different threads in turn
     * ({@code physics.PhysicsThread} keeps it on one). It holds native memory, so always {@link #close()} it; there
     * is no cleaner.
     */
    public final class PhysicsWorld implements AutoCloseable {
        private MemorySegment handle;
        /** What was last read of each ship: spaces rarely change, and nothing does while it sleeps. */
        private final Map<Integer, ShipState> last = new HashMap<>();

        private PhysicsWorld(MemorySegment handle) {
            this.handle = handle;
        }

        private MemorySegment live() {
            if (handle == null) {
                throw new IllegalStateException("Physics world already closed");
            }
            return handle;
        }

        /**
         * Sets terrain section ({@code sx}, {@code sy}, {@code sz}), replacing what was there, and wakes ships near
         * it.
         */
        public void setSection(int sx, int sy, int sz, TerrainSection section) {
            MemorySegment h = live();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment full = arena.allocateFrom(JAVA_LONG, section.fullMask());
                MemorySegment boxes = doubles(arena, section.boxArray());
                check((int) setSectionFn.invokeExact(h, sx, sy, sz, full, boxes, section.boxCount()),
                        "we_physics_set_section(" + sx + ", " + sy + ", " + sz + ")");
                byte[] ninths = section.waterArray();
                MemorySegment water = ninths == null ? MemorySegment.NULL : arena.allocateFrom(JAVA_BYTE, ninths);
                check((int) setSectionWaterFn.invokeExact(h, sx, sy, sz, water),
                        "we_physics_set_section_water(" + sx + ", " + sy + ", " + sz + ")");
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** Removes terrain section ({@code sx}, {@code sy}, {@code sz}), if it was set. */
        public void clearSection(int sx, int sy, int sz) {
            MemorySegment h = live();
            try {
                check((int) clearSectionFn.invokeExact(h, sx, sy, sz), "we_physics_clear_section");
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /**
         * Ship {@code id} is made of {@code blocks} from now on. It moves on as it did, the water aboard stays where it
         * is, and its parts go on as they were set.
         */
        public void rebuildShip(int id, ShipBlocks blocks) {
            MemorySegment h = live();
            try (Arena arena = Arena.ofConfined()) {
                int[] codes = blocks.blockArray();
                MemorySegment b = codes.length == 0 ? MemorySegment.NULL : arena.allocateFrom(JAVA_INT, codes);
                MemorySegment matter = doubles(arena, blocks.matterArray());
                MemorySegment boxes = doubles(arena, blocks.boxArray());
                checkShip((int) rebuildShipFn.invokeExact(h, id, b, matter, blocks.size(), boxes, blocks.boxCount()),
                        "we_physics_rebuild_ship", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /**
         * Ship {@code id}, made of {@code blocks}, comes apart: those for which {@code gone} is true are ship {@code
         * other} from now on. Both go on as they moved, in the same frame, each with the water, parts and tanks at its
         * blocks.
         */
        public void splitShip(int id, int other, ShipBlocks blocks, boolean[] gone) {
            MemorySegment h = live();
            if (gone.length != blocks.size()) {
                throw new IllegalArgumentException(blocks.size() + " blocks, but " + gone.length + " to choose from");
            }
            byte[] flags = new byte[gone.length];
            for (int i = 0; i < gone.length; i++) {
                flags[i] = (byte) (gone[i] ? 1 : 0);
            }
            try (Arena arena = Arena.ofConfined()) {
                int[] codes = blocks.blockArray();
                MemorySegment b = codes.length == 0 ? MemorySegment.NULL : arena.allocateFrom(JAVA_INT, codes);
                MemorySegment matter = doubles(arena, blocks.matterArray());
                MemorySegment boxes = doubles(arena, blocks.boxArray());
                MemorySegment goes = arena.allocateFrom(JAVA_BYTE, flags);
                checkShip((int) splitShipFn.invokeExact(h, id, other, b, matter, goes, blocks.size(), boxes,
                        blocks.boxCount()), "we_physics_split_ship", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /**
         * Knocks ship {@code id}, wherever it is, with the impulse ({@code jx}, {@code jy}, {@code jz}) in N s at the point
         * ({@code x}, {@code y}, {@code z}), both in its frame.
         */
        public void pushShip(int id, double jx, double jy, double jz, double x, double y, double z) {
            MemorySegment h = live();
            try {
                checkShip((int) pushShipFn.invokeExact(h, id, jx, jy, jz, x, y, z), "we_physics_push_ship", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** What ship {@code id} has to fly with from now on, instead of what it had. */
        public void setShipParts(int id, FlightParts parts) {
            MemorySegment h = live();
            int[] n = parts.counts();
            try (Arena arena = Arena.ofConfined()) {
                checkShip((int) setShipPartsFn.invokeExact(h, id, doubles(arena, parts.values()), n[0], n[1], n[2],
                        n[3], n[4]), "we_physics_set_ship_parts", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /**
         * The tanks ship {@code id} has from now on. One that it had already, in the same block for the same thing, keeps
         * what is in it by now, whatever {@code tanks} says.
         */
        public void setShipTanks(int id, List<ShipTank> tanks) {
            MemorySegment h = live();
            Records records = new Records(7);
            for (ShipTank t : tanks) {
                records.add(t.x(), t.y(), t.z(), t.oxidizer() ? 1 : 0, t.number(), t.capacity(), t.amount());
            }
            try (Arena arena = Arena.ofConfined()) {
                checkShip((int) setShipTanksFn.invokeExact(h, id, doubles(arena, Records.all(records)), tanks.size()),
                        "we_physics_set_ship_tanks", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** What ship {@code id} has to work with in the water from now on, instead of what it had. */
        public void setShipFittings(int id, ShipFittings fittings) {
            MemorySegment h = live();
            int[] n = fittings.counts();
            try (Arena arena = Arena.ofConfined()) {
                checkShip((int) setShipFittingsFn.invokeExact(h, id, doubles(arena, fittings.values()), n[0], n[1],
                        n[2], n[3]), "we_physics_set_ship_fittings", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /**
         * Puts {@code water}, four numbers each (a place in the ship's frame, then m³), into the spaces inside ship
         * {@code id} instead of what is in them. What isn't inside is left out.
         */
        public void setShipWater(int id, double[] water) {
            MemorySegment h = live();
            if (water.length % 4 != 0) {
                throw new IllegalArgumentException("Water aboard is four numbers each");
            }
            try (Arena arena = Arena.ofConfined()) {
                checkShip((int) setShipWaterFn.invokeExact(h, id, doubles(arena, water), water.length / 4),
                        "we_physics_set_ship_water", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** What {@code read} tells of ship {@code id}: records of {@code width} doubles, at most {@code most}. */
        private double[] readOfShip(MethodHandle read, String name, int id, int width, int most) throws Throwable {
            MemorySegment h = live();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment out = arena.allocate(JAVA_DOUBLE, Math.max(1, (long) width * most));
                int count = (int) read.invokeExact(h, id, out, most);
                checkShip(count, name, id);
                return out.asSlice(0, (long) Double.BYTES * width * Math.min(count, most)).toArray(JAVA_DOUBLE);
            }
        }

        /** How much is in each of ship {@code id}'s tanks. */
        private double[] tanks(int id) throws Throwable {
            int count = (int) readShipTanksFn.invokeExact(live(), id, MemorySegment.NULL, 0);
            checkShip(count, "we_physics_read_ship_tanks", id);
            return count == 0 ? NO_TANKS : readOfShip(readShipTanksFn, "we_physics_read_ship_tanks", id, 1, count);
        }

        /** What is in ship {@code id}'s holds, {@code hull} being their number; {@code before} is what was. */
        private ShipHolds holds(int id, int hull, boolean dry, ShipHolds before) throws Throwable {
            if (hull == 0) {
                return ShipHolds.NONE;
            }
            ShipHolds holds = before;
            if (holds == null || holds.hull() != hull) {
                int count = (int) readShipSpacesFn.invokeExact(live(), id, MemorySegment.NULL, 0);
                checkShip(count, "we_physics_read_ship_spaces", id);
                holds = new ShipHolds(hull, readOfShip(readShipSpacesFn, "we_physics_read_ship_spaces", id, 6, count),
                        null, new double[0]);
            }
            if (dry) {
                return holds.isDry() ? holds : holds.with(null, new double[0]);
            }
            int n = holds.size();
            return holds.with(readOfShip(readShipLevelsFn, "we_physics_read_ship_levels", id, 1, n),
                    readOfShip(readShipWaterFn, "we_physics_read_ship_water", id, 4, n));
        }

        /**
         * Up to {@code most} blocks of ship {@code id} that have burnt through, three ints each (x, y, z on its grid), and
         * each once. They stay part of it until it is rebuilt or split without them.
         */
        public int[] takeBurnt(int id, int most) {
            MemorySegment h = live();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment out = arena.allocate(JAVA_INT, Math.max(1, 3L * most));
                int count = (int) takeBurntFn.invokeExact(h, id, out, most);
                checkShip(count, "we_physics_take_burnt", id);
                return out.asSlice(0, (long) Integer.BYTES * 3 * count).toArray(JAVA_INT);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /**
         * What broke of ship {@code id}, {@code broken} things as {@link ShipStress} says, four ints each and each once: a
         * block's place (x, y, z on its grid), then -1 if it was crushed, or the side of it that tore off the block beside it
         * (0 to 5 for -x, +x, -y, +y, -z, +z). They stay part of it until it is rebuilt or split without them; if that is
         * soon, each piece then goes on as the knock left it.
         */
        public int[] takeDamage(int id, int broken) {
            MemorySegment h = live();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment out = arena.allocate(JAVA_INT, Math.max(1, 4L * broken));
                int count = (int) takeDamageFn.invokeExact(h, id, out, broken);
                checkShip(count, "we_physics_take_damage", id);
                return out.asSlice(0, (long) Integer.BYTES * 4 * count).toArray(JAVA_INT);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** Whether ships break when they are knocked, strained or pressed by water; they do from the start. */
        public void setBreaking(boolean breaks) {
            MemorySegment h = live();
            try {
                check((int) setBreakingFn.invokeExact(h, breaks ? 1 : 0), "we_physics_set_breaking");
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** Adds ship {@code id}, made of {@code blocks}, moving as {@code motion} says. */
        public void addShip(int id, ShipMotion motion, ShipBlocks blocks) {
            MemorySegment h = live();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment m = arena.allocateFrom(JAVA_DOUBLE, motion.toArray());
                int[] codes = blocks.blockArray();
                MemorySegment b = codes.length == 0 ? MemorySegment.NULL : arena.allocateFrom(JAVA_INT, codes);
                MemorySegment matter = doubles(arena, blocks.matterArray());
                MemorySegment boxes = doubles(arena, blocks.boxArray());
                checkShip((int) addShipFn.invokeExact(h, id, m, b, matter, blocks.size(), boxes, blocks.boxCount()),
                        "we_physics_add_ship", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        public void removeShip(int id) {
            MemorySegment h = live();
            try {
                checkShip((int) removeShipFn.invokeExact(h, id), "we_physics_remove_ship", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /**
         * Moves ship {@code id} to {@code motion} in the level at once (a teleport), and wakes it if that changes its
         * pose or velocities. One in orbit leaves it for there.
         */
        public void setShipMotion(int id, ShipMotion motion) {
            MemorySegment h = live();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment m = arena.allocateFrom(JAVA_DOUBLE, motion.toArray());
                checkShip((int) setShipMotionFn.invokeExact(h, id, m), "we_physics_set_ship_motion", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** Ship {@code id}'s gravity, in m/s² along -Y; a new ship has 9.81. */
        public void setShipGravity(int id, double gravity) {
            MemorySegment h = live();
            try {
                checkShip((int) setShipGravityFn.invokeExact(h, id, gravity), "we_physics_set_ship_gravity", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /**
         * The forces and the torque ({@code tx}, {@code ty}, {@code tz}, N m), all in the ship's frame, that act on
         * ship {@code id} at every step until they are set again. No forces and no torque leave it coasting.
         */
        public void setShipControls(int id, List<ShipForce> forces, double tx, double ty, double tz) {
            MemorySegment h = live();
            double[] f = new double[6 * forces.size()];
            for (int i = 0; i < forces.size(); i++) {
                ShipForce force = forces.get(i);
                System.arraycopy(new double[] {force.fx(), force.fy(), force.fz(), force.px(), force.py(), force.pz()},
                        0, f, 6 * i, 6);
            }
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment torque = arena.allocateFrom(JAVA_DOUBLE, tx, ty, tz);
                checkShip((int) setShipControlsFn.invokeExact(h, id, doubles(arena, f), forces.size(), torque),
                        "we_physics_set_ship_controls", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /**
         * How ship {@code id} is steered from now on: its pilot turns it by ({@code cx}, {@code cy}, {@code cz}), each
         * from -1 to 1, about its axes. Reaction wheels do that, with at most {@code torque} N m about each, along with
         * its engines, jets and control surfaces. With {@code assist} they turn it at a steady rate while a command is
         * given, and hold the way it points while none is; without, a command is plain torque. Jets also push it by
         * ({@code px}, {@code py}, {@code pz}), each from -1 to 1, along its axes.
         */
        public void setShipSteering(int id, double torque, double cx, double cy, double cz, boolean assist, double px,
                double py, double pz) {
            MemorySegment h = live();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment command = arena.allocateFrom(JAVA_DOUBLE, cx, cy, cz, px, py, pz);
                checkShip((int) setShipSteeringFn.invokeExact(h, id, torque, command, assist ? 1 : 0),
                        "we_physics_set_ship_steering", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** The same for a ship that jets don't push. */
        public void setShipSteering(int id, double torque, double cx, double cy, double cz, boolean assist) {
            setShipSteering(id, torque, cx, cy, cz, assist, 0, 0, 0);
        }

        /**
         * Where ship {@code id} holds its nose, the unit vector ({@code nx}, {@code ny}, {@code nz}) in its frame, from
         * now on while its assist is on and its pilot doesn't turn it. The unit vector ({@code wx}, {@code wy}, {@code
         * wz}) is where to for {@link Heading#FIXED}, along axes that don't turn.
         */
        public void setShipHeading(int id, Heading heading, double nx, double ny, double nz, double wx, double wy,
                double wz) {
            MemorySegment h = live();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment vectors = arena.allocateFrom(JAVA_DOUBLE, nx, ny, nz, wx, wy, wz);
                checkShip((int) setShipHeadingFn.invokeExact(h, id, heading.ordinal(), vectors),
                        "we_physics_set_ship_heading", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /**
         * Whether ship {@code id} falls as the planet under it has it, instead of by {@link #setShipGravity}: with its
         * gravity, and with what comes of the planet's turning and the bent grid.
         */
        public void setShipOverPlanet(int id, boolean over) {
            MemorySegment h = live();
            try {
                checkShip((int) setShipOverPlanetFn.invokeExact(h, id, over ? 1 : 0),
                        "we_physics_set_ship_over_planet", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /**
         * Takes ship {@code id} into orbit about the planet under it, as it is and as it moves; false if there is no
         * planet under it.
         */
        public boolean enterOrbit(int id) {
            MemorySegment h = live();
            try {
                int status = (int) enterOrbitFn.invokeExact(h, id);
                if (status == NO_PLANET) {
                    return false;
                }
                checkShip(status, "we_physics_enter_orbit", id);
                return true;
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** Takes ship {@code id} from its orbit to the surface of the body it is at. */
        public void leaveOrbit(int id) {
            MemorySegment h = live();
            try {
                checkShip((int) leaveOrbitFn.invokeExact(h, id), "we_physics_leave_orbit", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** Puts ship {@code id}, wherever it is, in orbit about {@code body}; {@code motion} as {@link ShipOrbit} has it. */
        public void putInOrbit(int id, int body, ShipMotion motion) {
            MemorySegment h = live();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment m = arena.allocateFrom(JAVA_DOUBLE, motion.toArray());
                checkShip((int) putInOrbitFn.invokeExact(h, id, body, m), "we_physics_put_in_orbit", id);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** Sets both clocks. Ships in orbit stay where they are. */
        public void setClock(SpaceClock clock) {
            MemorySegment h = live();
            try {
                check((int) setClockFn.invokeExact(h, clock.ships(), clock.planets(), clock.pace()),
                        "we_physics_set_clock");
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** Sets the planets' clock alone, in seconds, and how fast it runs against the ships'. */
        public void setPlanets(double planets, double pace) {
            MemorySegment h = live();
            try {
                check((int) setPlanetsFn.invokeExact(h, planets, pace), "we_physics_set_planets");
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** The clocks as they are. */
        public SpaceClock clock() {
            MemorySegment h = live();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment out = arena.allocate(JAVA_DOUBLE, 3);
                check((int) readClockFn.invokeExact(h, out), "we_physics_read_clock");
                double[] r = out.toArray(JAVA_DOUBLE);
                return new SpaceClock(r[0], r[1], r[2]);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** Advances {@code steps} steps of 1/60 s each (at most 600). */
        public void step(int steps) {
            advance(steps, 1);
        }

        /**
         * As {@link #step}, with the clocks and the ships in orbit {@code warp} times as fast (1 to 1,000). Above 1,
         * those don't turn.
         */
        public void advance(int steps, double warp) {
            MemorySegment h = live();
            try {
                check((int) advanceFn.invokeExact(h, steps, warp), "we_physics_advance(" + steps + ", " + warp + ")");
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** Every ship's state, by id. */
        public List<ShipState> ships() {
            MemorySegment h = live();
            try (Arena arena = Arena.ofConfined()) {
                int count = (int) shipCountFn.invokeExact(h);
                check(count, "we_physics_ship_count");
                if (count == 0) {
                    last.clear();
                    return List.of();
                }
                MemorySegment out = arena.allocate(JAVA_DOUBLE, (long) SHIP_RECORD * count);
                check((int) readShipsFn.invokeExact(h, out, count), "we_physics_read_ships");
                double[] r = out.toArray(JAVA_DOUBLE);
                List<ShipState> ships = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    int o = SHIP_RECORD * i;
                    int id = (int) (long) r[o];
                    boolean asleep = r[o + 14] != 0;
                    int hull = (int) (long) r[o + 20];
                    ShipState before = last.get(id);
                    ShipHolds holds = before == null ? null : before.holds();
                    if (holds == null || !asleep || !before.sleeping() || holds.hull() != hull) {
                        holds = holds(id, hull, r[o + 18] <= 0, holds);
                    }
                    ships.add(new ShipState(id, ShipMotion.fromArray(r, o + 1), asleep,
                            new Afloat(r[o + 15], r[o + 16], r[o + 17], r[o + 18], r[o + 19]), holds,
                            r[o + 21] < 0 ? null
                                    : new ShipOrbit((int) r[o + 21], (int) (long) r[o + 22], r[o + 23]), r[o + 24],
                            r[o + 25], r[o + 26] == 0 ? ShipAir.NONE : new ShipAir(r[o + 26], r[o + 27], r[o + 28],
                                    r[o + 29], r[o + 30], r[o + 31]), r[o + 32], r[o + 33], r[o + 34],
                            r[o + 35] == 0 && r[o + 38] == 0 ? SkinHeat.COLD
                                    : new SkinHeat(r[o + 35], r[o + 36], r[o + 37], (int) r[o + 38]),
                            r[o + 39] == 0 && r[o + 40] == 0 && r[o + 41] == 0 ? ShipStress.NONE
                                    : new ShipStress(r[o + 39], r[o + 40], (int) r[o + 41]), tanks(id)));
                }
                last.clear();
                ships.forEach(ship -> last.put(ship.id(), ship));
                return List.copyOf(ships);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        /** Ship {@code id}'s mass properties, summed from its blocks. */
        public ShipMass shipMass(int id) {
            MemorySegment h = live();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment out = arena.allocate(JAVA_DOUBLE, 13);
                checkShip((int) shipMassFn.invokeExact(h, id, out), "we_physics_ship_mass", id);
                double[] r = out.toArray(JAVA_DOUBLE);
                return new ShipMass(r[0], r[1], r[2], r[3], Arrays.copyOfRange(r, 4, 13));
            } catch (Throwable t) {
                throw wrap(t);
            }
        }

        @Override
        public void close() {
            if (handle == null) {
                return;
            }
            MemorySegment h = handle;
            handle = null;
            try {
                physicsFreeFn.invokeExact(h);
            } catch (Throwable t) {
                throw wrap(t);
            }
        }
    }
}
