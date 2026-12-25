package io.github.chabelabela.worldengine.far;

import io.github.chabelabela.worldengine.nativebridge.FarColumns;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What a tile of the far terrain looks like (M4): for each of its columns, row by row and one more on every side, how
 * high it is above the datum, in metres, and what is seen of it from above. {@code cells} are indexes into
 * {@code looks}. {@code hollow} is how many blocks (unsigned) the ground is below the top of a tree, or the top of its
 * trunk; {@code crown} is how many of them from the top down are leaves, and the rest are air.
 */
public record FarTile(List<Look> looks, byte[] cells, short[] heights, byte[] hollow, byte[] crown) {
    public static final int COLUMNS = FarColumns.ACROSS * FarColumns.ACROSS;
    /** The most different looks a tile has room for. */
    public static final int MOST_LOOKS = 256;
    public static final StreamCodec<RegistryFriendlyByteBuf, FarTile> CODEC = StreamCodec.of(
            (buf, tile) -> tile.write(buf), FarTile::read);
    private static final StreamCodec<RegistryFriendlyByteBuf, BlockState> STATE = ByteBufCodecs.idMapper(
            Block.BLOCK_STATE_REGISTRY).cast();
    private static final StreamCodec<RegistryFriendlyByteBuf, Holder<Biome>> BIOME = ByteBufCodecs.holderRegistry(
            Registries.BIOME);

    /**
     * What a column looks like: its highest block, the biome that tints it, and what is seen of the {@code bed} under it:
     * through water that is {@code depth} blocks deep, or between leaves that hide {@code depth} percent of it. Otherwise
     * the depth is 0.
     */
    public record Look(BlockState top, Holder<Biome> biome, BlockState bed, int depth) {
        /** Dry ground. */
        public Look(BlockState top, Holder<Biome> biome) {
            this(top, biome, top, 0);
        }

        /** Leaves over the ground, or a trunk. */
        public static Look tree(BlockState leaves, Holder<Biome> biome, BlockState ground) {
            return new Look(leaves, biome, ground, 100);
        }

        /** Trees from far away. */
        public static Look woods(BlockState leaves, Holder<Biome> biome, BlockState ground, int percent) {
            return new Look(leaves, biome, ground, percent);
        }

        /** Water. Deeper than a few blocks, only roughly how deep: the bed can hardly be seen. */
        public static Look water(BlockState water, Holder<Biome> biome, BlockState bed, int depth) {
            return new Look(water, biome, bed, depth <= 4 ? depth : depth <= 6 ? 5 : depth <= 9 ? 8 : depth <= 15 ? 12 : 20);
        }
    }

    public FarTile {
        if (cells.length != COLUMNS || heights.length != COLUMNS || hollow.length != COLUMNS || crown.length != COLUMNS
                || looks.isEmpty() || looks.size() > MOST_LOOKS) {
            throw new IllegalArgumentException("Not a tile: " + cells.length + " cells, " + heights.length
                    + " heights, " + hollow.length + " hollow, " + crown.length + " crown, " + looks.size() + " looks");
        }
        looks = List.copyOf(looks);
    }

    /**
     * {@code height} as tiles of {@code level} have it: in steps of half a cell. Smaller ones can't be seen from where
     * such tiles are drawn, and would only cost time.
     */
    public static short rounded(int height, int level) {
        int step = 1 << Math.max(level - 1, 0);
        return (short) (Math.floorDiv(height + step / 2, step) * step);
    }

    /** Where column ({@code i}, {@code j}) is in the arrays; the tile's own are 0 to 63, those around it -1 and 64. */
    public static int index(int i, int j) {
        return (j + 1) * FarColumns.ACROSS + i + 1;
    }

    public Look look(int index) {
        return looks.get(cells[index] & 0xFF);
    }

    /**
     * Heights are written as how far they are off the plane through their neighbours before them, the low bytes first:
     * mostly small numbers and zeros, which the connection's compression packs well.
     */
    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeVarInt(looks.size());
        for (Look look : looks) {
            STATE.encode(buf, look.top);
            BIOME.encode(buf, look.biome);
            buf.writeByte(look.depth);
            if (look.depth > 0) {
                STATE.encode(buf, look.bed);
            }
        }
        byte[] low = new byte[COLUMNS];
        byte[] high = new byte[COLUMNS];
        for (int i = 0; i < COLUMNS; i++) {
            int off = heights[i] - expected(heights, i);
            int folded = off << 1 ^ off >> 31; // small either way
            low[i] = (byte) folded;
            high[i] = (byte) (folded >> 8);
        }
        buf.writeBytes(low);
        buf.writeBytes(high);
        buf.writeBytes(cells);
        buf.writeBytes(hollow);
        buf.writeBytes(crown);
    }

    private static FarTile read(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 1 || count > MOST_LOOKS) {
            throw new IllegalArgumentException("A tile with " + count + " looks");
        }
        List<Look> looks = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            BlockState top = STATE.decode(buf);
            Holder<Biome> biome = BIOME.decode(buf);
            int depth = buf.readUnsignedByte();
            looks.add(new Look(top, biome, depth > 0 ? STATE.decode(buf) : top, depth));
        }
        byte[] low = new byte[COLUMNS];
        byte[] high = new byte[COLUMNS];
        byte[] cells = new byte[COLUMNS];
        byte[] hollow = new byte[COLUMNS];
        byte[] crown = new byte[COLUMNS];
        buf.readBytes(low);
        buf.readBytes(high);
        buf.readBytes(cells);
        buf.readBytes(hollow);
        buf.readBytes(crown);
        short[] heights = new short[COLUMNS];
        for (int i = 0; i < COLUMNS; i++) {
            int folded = low[i] & 0xFF | (high[i] & 0xFF) << 8;
            heights[i] = (short) (expected(heights, i) + (folded >>> 1 ^ -(folded & 1)));
            if ((cells[i] & 0xFF) >= count) {
                throw new IllegalArgumentException("A tile with a look it doesn't have");
            }
        }
        return new FarTile(looks, cells, heights, hollow, crown);
    }

    private static int expected(short[] heights, int i) {
        int x = i % FarColumns.ACROSS;
        if (i < FarColumns.ACROSS) {
            return x == 0 ? 0 : heights[i - 1];
        }
        int before = heights[i - FarColumns.ACROSS];
        return x == 0 ? before : before + heights[i - 1] - heights[i - FarColumns.ACROSS - 1];
    }
}
