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

/**
 * The far terrain (M4): the core's {@code far.rs}. Stateless and thread-safe. Get it from {@link NativeCore#far}.
 */
public final class NativeFar {
    /** Cells across what a tile needs of its parent. Keep equal to {@code we_planet::PARENT_DATA}. */
    public static final int PARENT_ACROSS = FarColumns.TILE / 2 + 2;
    /** Bytes a quad takes. */
    public static final int QUAD_BYTES = 16;
    /** Keep equal to {@code WE_FAR_MAX_QUADS}. */
    private static final int MAX_QUADS = FarColumns.TILE * FarColumns.TILE * 5;
    private static final int COLUMNS = FarColumns.ACROSS * FarColumns.ACROSS;

    private final MethodHandle tileFn;
    private final MethodHandle quadsFn;
    private final MethodHandle directionsFn;

    /** What is seen of columns, row by row: their tops' heights, and the colours (0xRRGGBB) of their tops and sides. */
    public record Surface(short[] heights, int[] tops, int[] sides) {
        /** Room for {@code across} by {@code across} columns. */
        public Surface(int across) {
            this(new short[across * across], new int[across * across], new int[across * across]);
        }
    }

    NativeFar(SymbolLookup lib) {
        tileFn = NativeCore.handle(lib, "we_far_tile", FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_INT, JAVA_INT,
                JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS));
        quadsFn = NativeCore.handle(lib, "we_far_quads", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS,
                ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT));
        directionsFn = NativeCore.handle(lib, "we_sphere_directions",
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS));
    }

    /**
     * The columns of tile ({@code x}, {@code z}) of {@code level} on {@code face}, as generated from {@code seed}, with
     * trees that stand for the real ones except within {@code bare} blocks of the face's edges.
     */
    public FarColumns tile(long seed, int cells, PlanetKind kind, int face, int level, int x, int z, int bare) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment heights = arena.allocate(JAVA_SHORT, COLUMNS);
            MemorySegment cover = arena.allocate(JAVA_BYTE, COLUMNS);
            NativeCore.check((int) tileFn.invokeExact(seed, cells, kind.id(), face, level, x, z, bare, heights, cover),
                    "we_far_tile");
            return new FarColumns(heights.toArray(JAVA_SHORT), cover.toArray(JAVA_BYTE));
        } catch (Throwable t) {
            throw NativeCore.wrap(t);
        }
    }

    /**
     * The quads to draw a tile with, {@link #QUAD_BYTES} each, as the shader {@code core/far_terrain} reads them.
     * {@code own} are the tile's columns ({@link FarColumns#ACROSS} squared), {@code parent} those of the next coarser
     * level over the same ground and one more on every side ({@link #PARENT_ACROSS} squared).
     */
    public byte[] quads(Surface own, Surface parent) {
        if (own.heights.length != COLUMNS || parent.heights.length != PARENT_ACROSS * PARENT_ACROSS) {
            throw new NativeCoreException("Wrong number of columns: " + own.heights.length + " and "
                    + parent.heights.length);
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate((long) MAX_QUADS * QUAD_BYTES, Integer.BYTES);
            int count = (int) quadsFn.invokeExact(arena.allocateFrom(JAVA_SHORT, own.heights),
                    arena.allocateFrom(JAVA_INT, own.tops), arena.allocateFrom(JAVA_INT, own.sides),
                    arena.allocateFrom(JAVA_SHORT, parent.heights), arena.allocateFrom(JAVA_INT, parent.tops),
                    arena.allocateFrom(JAVA_INT, parent.sides), out, MAX_QUADS);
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
