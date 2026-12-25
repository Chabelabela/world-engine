package io.github.chabelabela.worldengine.far;

import io.github.chabelabela.worldengine.nativebridge.FarColumns;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;

/**
 * One tile of the far terrain (M4): {@code x} and {@code z} count tiles of its level from the north-west corner of
 * {@code face} of planet {@code body} (its index in {@link Planets#ALL}). A tile is 64 x 64 cells, and a cell of level
 * {@code l} is 2^l blocks across, so each face is a quadtree with one tile at its top.
 */
public record TileKey(int body, PlanetFace face, int level, int x, int z) {
    private static final int FACE = 16;
    private static final int LEVEL = 19;
    private static final int BODY = 23;

    /** The level whose tiles cover a whole face. */
    public static int top(PlanetSpec planet) {
        return Integer.numberOfTrailingZeros(planet.cells() / FarColumns.TILE);
    }

    /** Whether there is such a tile. */
    public boolean exists() {
        if (body < 0 || body >= Planets.ALL.size() || level < 0) {
            return false;
        }
        int top = top(planet());
        return level <= top && x >= 0 && z >= 0 && x >> top - level == 0 && z >> top - level == 0;
    }

    public PlanetSpec planet() {
        return Planets.ALL.get(body);
    }

    /** Blocks across a cell. */
    public int cell() {
        return 1 << level;
    }

    /** Blocks across the tile. */
    public int across() {
        return FarColumns.TILE << level;
    }

    /** The coarser tile it is a quarter of. */
    public TileKey parent() {
        return new TileKey(body, face, level + 1, x >> 1, z >> 1);
    }

    /** Its quarters, {@code i} from 0 to 3, row by row. */
    public TileKey child(int i) {
        return new TileKey(body, face, level - 1, 2 * x + (i & 1), 2 * z + (i >> 1));
    }

    /** The block of the face, counted from its north-west corner, that cell {@code i} along x stands for. */
    public int blockX(int i) {
        return across() * x + cell() * i + cell() / 2;
    }

    /** The same along z. */
    public int blockZ(int i) {
        return across() * z + cell() * i + cell() / 2;
    }

    /** The key as one number. */
    public long pack() {
        return x | (long) z << 32 | (long) face.id() << FACE | (long) level << LEVEL | (long) body << BODY;
    }

    /** The inverse of {@link #pack}, or null if there is no such tile. */
    public static TileKey unpack(long key) {
        int face = (int) (key >> FACE) & 7;
        if (face >= PlanetFace.values().length) {
            return null;
        }
        TileKey tile = new TileKey((int) (key >> BODY) & 0xFF, PlanetFace.fromId(face), (int) (key >> LEVEL) & 15,
                (int) key & 0xFFFF, (int) (key >> 32) & 0xFFFF);
        return tile.exists() && tile.pack() == key ? tile : null;
    }
}
