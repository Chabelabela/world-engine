package io.github.chabelabela.worldengine.nativebridge;

/**
 * The columns of a tile of the far terrain, from the core ({@code we_planet::TileData}): {@link #ACROSS} by
 * {@link #ACROSS}, row by row, the tile's 64 x 64 and one more on every side. {@code heights} are the tops of the highest
 * blocks in metres above the datum (the sea floor's under water); {@code cover} is the planet biome's id, with
 * {@link #LEAVES} added where a tree stands and {@link #TRUNK} where its trunk is. {@code hollow} is how far below the top
 * of a tree the ground or its trunk's top is, and {@code crown} how far down from there it has leaves; both are 0
 * elsewhere, and for whole woods ({@link #CANOPY}).
 */
public record FarColumns(short[] heights, byte[] cover, byte[] hollow, byte[] crown) {
    /** Cells across a tile. */
    public static final int TILE = 64;
    /** Cells across a tile's data. */
    public static final int ACROSS = TILE + 2;
    public static final int LEAVES = 0x20;
    public static final int TRUNK = 0x40;
    /** From this level on, woods are one: {@link #LEAVES} on all of them. */
    public static final int CANOPY = 2;
}
