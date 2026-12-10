package io.github.chabelabela.worldengine.ship.sync;

/**
 * Block and section positions in a ship's frame, packed into a long the way {@code BlockPos.asLong} packs them: 26
 * bits of x, 26 of z and 12 of y, so x and z may be ±33 million and y ±2048. Sections are 16x16x16 blocks, packed the
 * same way by their section coordinates; a block's index inside its section is {@code y << 8 | z << 4 | x}.
 */
public final class ShipCells {
    /** Blocks in one section. */
    public static final int SECTION_BLOCKS = 4096;

    private static final int XZ_BITS = 26;
    private static final int Y_BITS = 12;
    private static final long XZ_MASK = (1L << XZ_BITS) - 1;
    private static final long Y_MASK = (1L << Y_BITS) - 1;
    private static final int X_SHIFT = Y_BITS + XZ_BITS;
    private static final int Z_SHIFT = Y_BITS;

    private ShipCells() {
    }

    public static long pack(int x, int y, int z) {
        return (x & XZ_MASK) << X_SHIFT | (z & XZ_MASK) << Z_SHIFT | (y & Y_MASK);
    }

    public static int x(long packed) {
        return (int) (packed << (64 - X_SHIFT - XZ_BITS) >> (64 - XZ_BITS));
    }

    public static int y(long packed) {
        return (int) (packed << (64 - Y_BITS) >> (64 - Y_BITS));
    }

    public static int z(long packed) {
        return (int) (packed << (64 - Z_SHIFT - XZ_BITS) >> (64 - XZ_BITS));
    }

    /** The key of the section holding block (x, y, z). */
    public static long sectionOf(int x, int y, int z) {
        return pack(x >> 4, y >> 4, z >> 4);
    }

    /** Block (x, y, z)'s index inside its section. */
    public static int indexIn(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | (x & 15);
    }
}
