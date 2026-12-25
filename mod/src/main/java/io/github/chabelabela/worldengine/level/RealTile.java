package io.github.chabelabela.worldengine.level;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.chabelabela.worldengine.far.FarTile.Look;
import io.github.chabelabela.worldengine.far.LookList;
import io.github.chabelabela.worldengine.level.ChunkLooks.Cell;
import io.github.chabelabela.worldengine.nativebridge.FarColumns;
import java.util.BitSet;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What is known of the real ground of one tile of the far terrain (M4e): those of its cells whose chunks have been there
 * at some time. Thread-safe.
 */
final class RealTile {
    static final int ACROSS = FarColumns.TILE;
    private static final int CELLS = ACROSS * ACROSS;
    private static final Codec<Look> LOOK = RecordCodecBuilder.create(all -> all.group(
            BlockState.CODEC.fieldOf("top").forGetter(Look::top),
            Biome.CODEC.fieldOf("biome").forGetter(Look::biome),
            BlockState.CODEC.optionalFieldOf("bed").forGetter(
                    look -> look.depth() > 0 ? Optional.of(look.bed()) : Optional.empty()),
            Codec.INT.optionalFieldOf("depth", 0).forGetter(Look::depth))
            .apply(all, (top, biome, bed, depth) -> new Look(top, biome, bed.orElse(top), depth)));

    private final BitSet known = new BitSet();
    /** Null as long as nothing is known: most tiles are like that. */
    private short[] heights;
    private byte[] cells;
    private byte[] hollow;
    private byte[] crown;
    private LookList looks = new LookList();

    /** Notes what a cell is like. Returns whether that is news. */
    synchronized boolean set(int x, int z, Cell cell) {
        if (heights == null) {
            heights = new short[CELLS];
            cells = new byte[CELLS];
            hollow = new byte[CELLS];
            crown = new byte[CELLS];
        }
        int i = z * ACROSS + x;
        if (!looks.hasRoomFor(cell.look())) {
            forgetUnused();
        }
        byte look = (byte) looks.index(cell.look());
        if (known.get(i) && cells[i] == look && heights[i] == cell.height() && (hollow[i] & 0xFF) == cell.hollow()
                && (crown[i] & 0xFF) == cell.crown()) {
            return false;
        }
        known.set(i);
        heights[i] = (short) cell.height();
        hollow[i] = (byte) cell.hollow();
        crown[i] = (byte) cell.crown();
        cells[i] = look;
        return true;
    }

    /** What is known of a cell, or null. */
    synchronized Cell get(int x, int z) {
        int i = z * ACROSS + x;
        return known.get(i) ? new Cell(looks.get(cells[i] & 0xFF), heights[i], hollow[i] & 0xFF, crown[i] & 0xFF)
                : null;
    }

    synchronized boolean isEmpty() {
        return known.isEmpty();
    }

    private void forgetUnused() {
        LookList used = new LookList();
        for (int i = known.nextSetBit(0); i >= 0; i = known.nextSetBit(i + 1)) {
            cells[i] = (byte) used.index(looks.get(cells[i] & 0xFF));
        }
        looks = used;
    }

    synchronized CompoundTag save(DynamicOps<Tag> ops) {
        CompoundTag tag = new CompoundTag();
        if (heights == null) {
            return tag;
        }
        forgetUnused();
        tag.putLongArray("known", known.toLongArray());
        tag.put("looks", LOOK.listOf().encodeStart(ops, looks.all()).getOrThrow());
        byte[] low = new byte[CELLS];
        byte[] high = new byte[CELLS];
        for (int i = 0; i < CELLS; i++) {
            low[i] = (byte) heights[i];
            high[i] = (byte) (heights[i] >> 8);
        }
        tag.putByteArray("low", low);
        tag.putByteArray("high", high);
        tag.putByteArray("cells", cells.clone());
        tag.putByteArray("hollow", hollow.clone());
        tag.putByteArray("crown", crown.clone());
        return tag;
    }

    /** What {@link #save} wrote. Cells made of blocks or biomes that don't exist any more aren't known. */
    static RealTile load(CompoundTag tag, DynamicOps<Tag> ops) {
        RealTile tile = new RealTile();
        ListTag list = tag.getListOrEmpty("looks");
        List<Optional<Look>> looks = list.stream().map(look -> LOOK.parse(ops, look).result()).toList();
        BitSet known = BitSet.valueOf(tag.getLongArray("known").orElse(new long[0]));
        byte[] low = tag.getByteArray("low").orElse(new byte[0]);
        byte[] high = tag.getByteArray("high").orElse(new byte[0]);
        byte[] cells = tag.getByteArray("cells").orElse(new byte[0]);
        byte[] hollow = tag.getByteArray("hollow").orElse(new byte[0]);
        byte[] crown = tag.getByteArray("crown").orElse(new byte[0]);
        if (Stream.of(low, high, cells, hollow, crown).anyMatch(bytes -> bytes.length != CELLS)) {
            return tile;
        }
        for (int i = known.nextSetBit(0); i >= 0 && i < CELLS; i = known.nextSetBit(i + 1)) {
            int look = cells[i] & 0xFF;
            if (look < looks.size() && looks.get(look).isPresent()) {
                tile.set(i % ACROSS, i / ACROSS, new Cell(looks.get(look).get(), low[i] & 0xFF | high[i] << 8,
                        hollow[i] & 0xFF, crown[i] & 0xFF));
            }
        }
        return tile;
    }
}
