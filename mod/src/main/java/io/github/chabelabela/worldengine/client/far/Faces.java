package io.github.chabelabela.worldengine.client.far;

import io.github.chabelabela.worldengine.nativebridge.NativeFar;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Which of a tile's quads can be seen from where. They come sorted by that (we_planet::quads): those that face north, east,
 * up, west and south, then what is under the leaves of trees, and last what is under the ground. Whoever is east of a wall
 * that faces west needn't draw it.
 */
final class Faces {
    static final int NORTH = 1;
    static final int EAST = 2;
    static final int UP = 4;
    static final int WEST = 8;
    static final int SOUTH = 16;
    /** What is under the leaves of trees, and can't be seen from above those. */
    static final int BELOW = 32;
    /** What is there to be seen, unless a chunk cuts the ground open; and all there is. */
    static final int OUTSIDE = 63;
    static final int ALL = 127;
    /** The core's numbers for them, in the order in which they come. */
    private static final int[] ORDER = {4, 1, 0, 2, 3, 5, 6};
    /** Looked at so much along a wall it counts as seen, for what bends between the points looked at. */
    static final double MARGIN = 0.05;

    /** Ways to face. */
    static final int WAYS = ORDER.length;

    private final int[] ends = new int[ORDER.length];

    Faces(byte[] quads) {
        ByteBuffer words = ByteBuffer.wrap(quads).order(ByteOrder.nativeOrder());
        int[] counts = new int[ORDER.length];
        for (int i = 0; i < quads.length; i += NativeFar.QUAD_BYTES) {
            int word = words.getInt(i);
            int seen = word >> 24 & 3;
            counts[seen > 0 ? 4 + Math.min(seen, 2) : word >> 20 & 7]++;
        }
        int end = 0;
        for (int i = 0; i < ORDER.length; i++) {
            end += counts[ORDER[i]];
            ends[i] = end;
        }
    }

    int count() {
        return ends[ORDER.length - 1];
    }

    /** The first quad of the {@code i}th way they face, or of all after them. */
    int start(int i) {
        return i == 0 ? 0 : ends[i - 1];
    }

    int end(int i) {
        return ends[i];
    }

    /**
     * What is seen of a tile that lies where {@code laid} has it from {@code from} on ({@link Ground#lay}) and goes up to
     * {@code highest} metres above the datum.
     */
    static int seen(float[] laid, int from, float highest) {
        int seen = UP;
        int last = TileTree.LATTICE - 1;
        for (int j = 0; j <= last; j += 2) {
            for (int i = 0; i <= last; i += 2) {
                // A wall that faces east or west goes up and along z.
                seen |= seen(laid, from, i, j, 0, 1, EAST, WEST);
                seen |= seen(laid, from, i, j, 1, 0, SOUTH, NORTH);
                int at = from + 4 * (j * TileTree.LATTICE + i);
                int up = at + 4 * Ground.POINTS;
                float above = -(laid[at] * laid[up] + laid[at + 1] * laid[up + 1] + laid[at + 2] * laid[up + 2]);
                seen |= above < highest ? BELOW : 0;
            }
        }
        return seen;
    }

    /** For walls at a lattice point that go along ({@code ai}, {@code aj}): from which sides they are seen. */
    private static int seen(float[] laid, int from, int i, int j, int ai, int aj, int beyond, int before) {
        int last = TileTree.LATTICE - 1;
        int at = from + 4 * (j * TileTree.LATTICE + i);
        int a = from + 4 * (Math.max(j - aj, 0) * TileTree.LATTICE + Math.max(i - ai, 0));
        int b = from + 4 * (Math.min(j + aj, last) * TileTree.LATTICE + Math.min(i + ai, last));
        double x = laid[b] - laid[a];
        double y = laid[b + 1] - laid[a + 1];
        double z = laid[b + 2] - laid[a + 2];
        int up = at + 4 * Ground.POINTS;
        // Which way they face, if they face the way the other axis goes: east is south turned left, seen from above.
        double sign = ai == 0 ? 1 : -1;
        double nx = sign * (laid[up + 1] * z - laid[up + 2] * y);
        double ny = sign * (laid[up + 2] * x - laid[up] * z);
        double nz = sign * (laid[up] * y - laid[up + 1] * x);
        // The camera is at 0.
        double towards = -(nx * laid[at] + ny * laid[at + 1] + nz * laid[at + 2]);
        double margin = MARGIN * Math.sqrt((nx * nx + ny * ny + nz * nz)
                * (laid[at] * laid[at] + laid[at + 1] * laid[at + 1] + laid[at + 2] * laid[at + 2]));
        return (towards > -margin ? beyond : 0) | (towards < margin ? before : 0);
    }
}
