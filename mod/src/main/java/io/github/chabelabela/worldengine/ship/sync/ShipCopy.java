package io.github.chabelabela.worldengine.ship.sync;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Arrays;
import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A copy of one ship's blocks in its frame, kept by the server for the players who see the ship and by each of those
 * clients (ADR 0001, option B). Blocks are held in 16x16x16 sections by {@link ShipCells} key; a section array is never
 * changed once it has been handed out by {@link #sections()}, but replaced (by a clone, the first time it changes
 * after), so a snapshot can be read on another thread. Block entities are kept as their client update tags. The
 * {@link ShipHash} follows every change.
 */
public final class ShipCopy {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private Long2ObjectMap<BlockState[]> sections = new Long2ObjectOpenHashMap<>();
    /** The keys whose current array this copy made itself since the last {@link #sections()}: not shared. */
    private final LongOpenHashSet owned = new LongOpenHashSet();
    private final Long2ObjectMap<CompoundTag> blockEntities = new Long2ObjectOpenHashMap<>();
    private final ShipHash hash = new ShipHash();

    /** The block at (x, y, z) of the ship's frame: air outside its sections. */
    public BlockState get(int x, int y, int z) {
        BlockState[] section = sections.get(ShipCells.sectionOf(x, y, z));
        return section == null ? AIR : section[ShipCells.indexIn(x, y, z)];
    }

    /** Sets one block; true if it changed. */
    public boolean set(int x, int y, int z, BlockState state) {
        long key = ShipCells.sectionOf(x, y, z);
        int index = ShipCells.indexIn(x, y, z);
        BlockState[] section = sections.get(key);
        BlockState old = section == null ? AIR : section[index];
        if (old == state) {
            return false;
        }
        BlockState[] changed;
        if (section == null) {
            changed = new BlockState[ShipCells.SECTION_BLOCKS];
            Arrays.fill(changed, AIR);
            owned.add(key);
        } else if (owned.add(key)) {
            changed = section.clone();
        } else {
            changed = section;
        }
        changed[index] = state;
        sections.put(key, changed);
        hash.change(x, y, z, Block.getId(old), Block.getId(state));
        return true;
    }

    /** Replaces a whole section; its array is the copy's from now on and must not be changed by the caller. */
    public void putSection(long key, BlockState[] states) {
        if (states.length != ShipCells.SECTION_BLOCKS) {
            throw new IllegalArgumentException("A section has 4096 blocks, not " + states.length);
        }
        BlockState[] old = sections.put(key, states);
        owned.remove(key);
        int ox = ShipCells.x(key) << 4;
        int oy = ShipCells.y(key) << 4;
        int oz = ShipCells.z(key) << 4;
        for (int i = 0; i < ShipCells.SECTION_BLOCKS; i++) {
            int from = old == null ? 0 : Block.getId(old[i]);
            int to = Block.getId(states[i]);
            if (from != to) {
                hash.change(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15), from, to);
            }
        }
    }

    /** Takes a section from the server, with its block entities. */
    public void apply(ShipPayloads.Section section) {
        long key = section.key();
        putSection(key, section.states());
        int ox = ShipCells.x(key) << 4;
        int oy = ShipCells.y(key) << 4;
        int oz = ShipCells.z(key) << 4;
        for (ShipPayloads.BlockEntityTag be : section.blockEntities()) {
            int i = be.index();
            setBlockEntity(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15), be.tag());
        }
    }

    /** Takes edits from the server. */
    public void apply(ShipPayloads.Edits edits) {
        for (int i = 0; i < edits.positions().length; i++) {
            long pos = edits.positions()[i];
            int x = ShipCells.x(pos);
            int y = ShipCells.y(pos);
            int z = ShipCells.z(pos);
            set(x, y, z, edits.states()[i]);
            setBlockEntity(x, y, z, edits.tags()[i]);
        }
    }

    /** Sets or, with null, removes the block entity tag at (x, y, z); true if it changed. */
    public boolean setBlockEntity(int x, int y, int z, CompoundTag tag) {
        long pos = ShipCells.pack(x, y, z);
        CompoundTag old = tag == null ? blockEntities.remove(pos) : blockEntities.put(pos, tag);
        return !Objects.equals(old, tag);
    }

    /** The block entity tag at a {@link ShipCells}-packed position, or null. */
    public CompoundTag blockEntity(long pos) {
        return blockEntities.get(pos);
    }

    /** The block entity tags by {@link ShipCells}-packed position; not to be changed. */
    public Long2ObjectMap<CompoundTag> blockEntities() {
        return blockEntities;
    }

    /**
     * A snapshot of the sections by key, safe to read on another thread while this copy changes: every array in it is
     * shared from now on, so the copy clones one before it next changes it.
     */
    public Long2ObjectMap<BlockState[]> sections() {
        owned.clear();
        return new Long2ObjectOpenHashMap<>(sections);
    }

    public int sectionCount() {
        return sections.size();
    }

    public long hash() {
        return hash.value();
    }

    /** Forgets every block. */
    public void clear() {
        sections = new Long2ObjectOpenHashMap<>();
        owned.clear();
        blockEntities.clear();
        hash.reset();
    }
}
