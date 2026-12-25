package io.github.chabelabela.worldengine.nativebridge;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * The far terrain (M4): the core's {@code far.rs}. Stateless and thread-safe. Get it from {@link NativeCore#far}.
 */
public final class NativeFar {
    /** Cells across what a tile needs of its parent. Keep equal to {@code we_planet::PARENT_DATA}. */
    public static final int PARENT_ACROSS = FarColumns.TILE / 2 + 2;
    /** Bytes a quad takes. */
    public static final int QUAD_BYTES = 16;
    /** Keep equal to {@code WE_FAR_MAX_QUADS}. */
    private static final int MAX_QUADS = FarColumns.TILE * FarColumns.TILE * 19;
    /** Keep equal to {@code WE_TREE_INTS}. */
    private static final int TREE_INTS = 5;
    /** The most blocks a crown reaches from its trunk. */
    private static final int MAX_CROWN = 3;
    private static final int COLUMNS = FarColumns.ACROSS * FarColumns.ACROSS;
    /** Cells of clouds along a face's edge. Keep equal to {@code we_planet::CLOUD_CELLS}. */
    public static final int CLOUD_CELLS = 1_024;
    /** Levels of detail of the clouds. Keep equal to {@code we_planet::CLOUD_LEVELS}. */
    public static final int CLOUD_LEVELS = 8;
    /** Keep equal to {@code we_planet::CLOUD_BYTES}. */
    private static final int CLOUD_BYTES = 1_398_080;

    private final MethodHandle tileFn;
    private final MethodHandle treesFn;
    private final MethodHandle quadsFn;
    private final MethodHandle directionsFn;
    private final MethodHandle cloudsFn;

    /**
     * What is seen of columns, row by row. {@code shapes} has 3 numbers for each, in metres above the datum: its top, and
     * for trees where their leaves begin and how high the ground is under them, elsewhere the same again. {@code paints}
     * has 5 colours (0xRRGGBB) for each: of its top and its sides, of the ground's top and sides, and of what is below,
     * with {@link #CLEAR} in it for water.
     */
    public record Surface(short[] shapes, int[] paints) {
        static final int SHAPE = 3;
        static final int PAINT = 5;
        /** {@code we_planet::CLEAR}: one may look through the column's top. */
        public static final int CLEAR = 1 << 24;

        /** Room for {@code across} by {@code across} columns. */
        public Surface(int across) {
            this(new short[SHAPE * across * across], new int[PAINT * across * across]);
        }

        public void set(int column, int top, int leaves, int ground) {
            shapes[SHAPE * column] = (short) top;
            shapes[SHAPE * column + 1] = (short) leaves;
            shapes[SHAPE * column + 2] = (short) ground;
        }

        public void paint(int column, int top, int side, int ground, int groundSide, int below) {
            paints[PAINT * column] = top;
            paints[PAINT * column + 1] = side;
            paints[PAINT * column + 2] = ground;
            paints[PAINT * column + 3] = groundSide;
            paints[PAINT * column + 4] = below;
        }

        private boolean has(int columns) {
            return shapes.length == SHAPE * columns && paints.length == PAINT * columns;
        }
    }

    /**
     * A tree: the column of its trunk on its face, how high the ground is there, how many blocks the tree is tall, and the
     * biome it belongs to.
     */
    public record Tree(int x, int z, int ground, int tall, PlanetBiome biome) {
    }

    NativeFar(SymbolLookup lib) {
        tileFn = NativeCore.handle(lib, "we_far_tile", FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_INT, JAVA_INT,
                JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        treesFn = NativeCore.handle(lib, "we_trees_over", FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_INT,
                JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT));
        quadsFn = NativeCore.handle(lib, "we_far_quads", FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, ADDRESS,
                ADDRESS, ADDRESS, ADDRESS, JAVA_INT));
        directionsFn = NativeCore.handle(lib, "we_sphere_directions",
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS));
        cloudsFn = NativeCore.handle(lib, "we_clouds",
                FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_INT, JAVA_LONG, ADDRESS, JAVA_INT));
    }

    /**
     * How thick the clouds over {@code face} are in the {@code epoch}th moment, one byte a cell, row by row:
     * {@link #CLOUD_CELLS} squared, and then the means of two by two of them, {@link #CLOUD_LEVELS} levels in all. In
     * native memory, as the GPU takes it.
     */
    public ByteBuffer clouds(long seed, int face, long epoch) {
        ByteBuffer out = ByteBuffer.allocateDirect(CLOUD_BYTES);
        try {
            NativeCore.check((int) cloudsFn.invokeExact(seed, face, epoch, MemorySegment.ofBuffer(out), CLOUD_BYTES),
                    "we_clouds");
            return out;
        } catch (Throwable t) {
            throw NativeCore.wrap(t);
        }
    }

    /**
     * The columns of tile ({@code x}, {@code z}) of {@code level} on {@code face}, as generated from {@code seed}, with
     * trees that stand for the real ones.
     */
    public FarColumns tile(long seed, int cells, PlanetKind kind, int face, int level, int x, int z) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment heights = arena.allocate(JAVA_SHORT, COLUMNS);
            MemorySegment cover = arena.allocate(JAVA_BYTE, COLUMNS);
            MemorySegment hollow = arena.allocate(JAVA_BYTE, COLUMNS);
            MemorySegment crown = arena.allocate(JAVA_BYTE, COLUMNS);
            NativeCore.check((int) tileFn.invokeExact(seed, cells, kind.id(), face, level, x, z, heights, cover, hollow,
                    crown), "we_far_tile");
            return new FarColumns(heights.toArray(JAVA_SHORT), cover.toArray(JAVA_BYTE), hollow.toArray(JAVA_BYTE),
                    crown.toArray(JAVA_BYTE));
        } catch (Throwable t) {
            throw NativeCore.wrap(t);
        }
    }

    /**
     * All trees with leaves over the {@code across} by {@code across} columns of {@code face} from ({@code x}, {@code z})
     * on: the ones that the finest tiles show. They only depend on the place.
     */
    public List<Tree> treesOver(long seed, int cells, PlanetKind kind, int face, int x, int z, int across) {
        // One in every four by four blocks at most, of one kind.
        int most = Math.ceilDiv(across + 2 * MAX_CROWN, 4) + 1;
        int capacity = 4 * most * most;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_INT, (long) capacity * TREE_INTS);
            int count = (int) treesFn.invokeExact(seed, cells, kind.id(), face, x, z, across, out, capacity);
            NativeCore.check(count, "we_trees_over");
            List<Tree> trees = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int at = i * TREE_INTS;
                trees.add(new Tree(out.getAtIndex(JAVA_INT, at), out.getAtIndex(JAVA_INT, at + 1),
                        out.getAtIndex(JAVA_INT, at + 2), out.getAtIndex(JAVA_INT, at + 3),
                        PlanetBiome.fromId(out.getAtIndex(JAVA_INT, at + 4))));
            }
            return trees;
        } catch (Throwable t) {
            throw NativeCore.wrap(t);
        }
    }

    /**
     * The quads to draw a tile with, {@link #QUAD_BYTES} each, as the shader {@code core/far_terrain} reads them.
     * {@code own} are the columns of a tile of {@code level} ({@link FarColumns#ACROSS} squared); {@code parent} are those
     * of the next coarser level over the same ground and one more on every side ({@link #PARENT_ACROSS} squared).
     */
    public byte[] quads(int level, Surface own, Surface parent) {
        if (!own.has(COLUMNS) || !parent.has(PARENT_ACROSS * PARENT_ACROSS)) {
            throw new NativeCoreException("Wrong number of columns: " + own.shapes.length + " and "
                    + parent.shapes.length + " numbers");
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate((long) MAX_QUADS * QUAD_BYTES, Integer.BYTES);
            int count = (int) quadsFn.invokeExact(level, arena.allocateFrom(JAVA_SHORT, own.shapes),
                    arena.allocateFrom(JAVA_INT, own.paints), arena.allocateFrom(JAVA_SHORT, parent.shapes),
                    arena.allocateFrom(JAVA_INT, parent.paints), out, MAX_QUADS);
            NativeCore.check(count, "we_far_quads");
            return out.asSlice(0, (long) count * QUAD_BYTES).toArray(JAVA_BYTE);
        } catch (Throwable t) {
            throw NativeCore.wrap(t);
        }
    }

    /**
     * Where grid points of {@code face} point to from the middle of a planet with {@code cells} blocks per face edge:
     * {@code points} are pairs of x and z, the result unit vectors along the planet's own axes.
     */
    public double[] directions(int cells, int face, double... points) {
        int count = points.length / 2;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_DOUBLE, Math.max(3L * count, 1));
            NativeCore.check((int) directionsFn.invokeExact(cells, face, count,
                    arena.allocateFrom(JAVA_DOUBLE, points), out), "we_sphere_directions");
            return out.asSlice(0, 3L * count * Double.BYTES).toArray(JAVA_DOUBLE);
        } catch (Throwable t) {
            throw NativeCore.wrap(t);
        }
    }
}
