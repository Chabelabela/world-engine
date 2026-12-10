package io.github.chabelabela.worldengine.ship.sync;

/**
 * A ship's blocks as one 64-bit number, which the server and each client keep up to date block by block: the sum of a
 * mix of every non-air block's position and state id. Adding a block adds its term and removing it subtracts it, so the
 * hash follows edits in any order, and a client whose copy has drifted from the server's sees a different number.
 * Block entities are not part of it.
 */
public final class ShipHash {
    private long value;

    /** The term of the block at (x, y, z) with state id {@code state}; air (state 0) adds nothing. */
    public static long term(int x, int y, int z, int state) {
        if (state == 0) {
            return 0;
        }
        return mix(ShipCells.pack(x, y, z) * 0x9E3779B97F4A7C15L ^ state);
    }

    /** SplitMix64's finaliser. */
    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** The block at (x, y, z) changes from state id {@code from} to {@code to}. */
    public void change(int x, int y, int z, int from, int to) {
        value += term(x, y, z, to) - term(x, y, z, from);
    }

    public long value() {
        return value;
    }

    public void reset() {
        value = 0;
    }
}
