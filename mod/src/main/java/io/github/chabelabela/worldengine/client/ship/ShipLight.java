package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A ship's own light, worked out in its frame (ADR 0001's E3 renderer): the ship is drawn somewhere other than where
 * its blocks are, so the world's light engine can't light it. Light is kept for the ship's non-empty 16x16x16
 * sections, and the block light also for the sections around them that the ship's own light reaches; everywhere else is
 * "outside", where the sky light is {@code skyMax} (the world's sky light at the ship) and the block light
 * {@code outsideBlock} (the world's block light there).
 * <ul>
 *   <li>Sky light comes down each column from outside above, through blocks that let it pass, and in through every
 *       face that borders outside, losing at least 1 per block it spreads, like vanilla's.</li>
 *   <li>Block light spreads from the ship's lamps and torches, also through the air around the ship, and from
 *       outside at {@code outsideBlock}.</li>
 * </ul>
 * "Down" is the ship's own down, which is wrong on a tilted ship: it is relit when the light outside changes, not
 * when it turns. Pure: callable off the render thread.
 */
public final class ShipLight {
    /** A block's dampening (0 to 15) in bits 0-3, its light (0 to 15) in bits 4-7, and bit 8 if sky passes down. */
    public static final int SKY_DOWN = 1 << 8;

    private final Long2ObjectMap<byte[]> sky = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectMap<byte[]> block = new Long2ObjectOpenHashMap<>();
    private final int skyMax;
    private final int outsideBlock;

    private ShipLight(int skyMax, int outsideBlock) {
        this.skyMax = skyMax;
        this.outsideBlock = outsideBlock;
    }

    /** One block's light properties, as packed in the arrays {@link #compute} takes. */
    public static short cell(int dampening, int emission, boolean skyDown) {
        return (short) (Math.clamp(dampening, 0, 15) | Math.clamp(emission, 0, 15) << 4 | (skyDown ? SKY_DOWN : 0));
    }

    /**
     * Lights the ship whose sections (by {@link ShipCells} section key) hold these cells, indexed by
     * {@link ShipCells#indexIn}. Air is {@code cell(0, 0, true)}.
     */
    public static ShipLight compute(Map<Long, short[]> sections, int skyMax, int outsideBlock) {
        ShipLight light = new ShipLight(Math.clamp(skyMax, 0, 15), Math.clamp(outsideBlock, 0, 15));
        light.run(sections);
        return light;
    }

    private void run(Map<Long, short[]> sections) {
        for (long key : sections.keySet()) {
            sky.put(key, new byte[ShipCells.SECTION_BLOCKS]);
            block.put(key, new byte[ShipCells.SECTION_BLOCKS]);
        }
        LongArrayFIFOQueue skyQueue = new LongArrayFIFOQueue();
        LongArrayFIFOQueue blockQueue = new LongArrayFIFOQueue();
        columns(sections, skyQueue);
        for (Map.Entry<Long, short[]> entry : sections.entrySet()) {
            long key = entry.getKey();
            short[] cells = entry.getValue();
            int ox = ShipCells.x(key) << 4;
            int oy = ShipCells.y(key) << 4;
            int oz = ShipCells.z(key) << 4;
            for (int i = 0; i < ShipCells.SECTION_BLOCKS; i++) {
                int emission = cells[i] >> 4 & 15;
                if (emission > 0 && emission > block.get(key)[i]) {
                    block.get(key)[i] = (byte) emission;
                    blockQueue.enqueue(ShipCells.pack(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15)));
                }
            }
            // Faces that border outside take outside's light.
            for (int face = 0; face < 6; face++) {
                int axis = face >> 1;
                int step = (face & 1) == 0 ? -1 : 1;
                long neighbour = ShipCells.pack(ShipCells.x(key) + (axis == 0 ? step : 0),
                        ShipCells.y(key) + (axis == 1 ? step : 0), ShipCells.z(key) + (axis == 2 ? step : 0));
                if (sections.containsKey(neighbour)) {
                    continue;
                }
                int fixed = step < 0 ? 0 : 15;
                for (int a = 0; a < 16; a++) {
                    for (int b = 0; b < 16; b++) {
                        int lx = axis == 0 ? fixed : a;
                        int ly = axis == 1 ? fixed : (axis == 0 ? a : b);
                        int lz = axis == 2 ? fixed : b;
                        int i = ly << 8 | lz << 4 | lx;
                        int cost = cost(cells[i]);
                        long pos = ShipCells.pack(ox + lx, oy + ly, oz + lz);
                        raise(sky, key, i, skyMax - cost, pos, skyQueue);
                        raise(block, key, i, outsideBlock - cost, pos, blockQueue);
                    }
                }
            }
        }
        flood(sections, sky, skyMax, skyQueue);
        flood(sections, block, outsideBlock, blockQueue);
    }

    /** Sky light straight down each column, at full strength through blocks that let it pass. */
    private void columns(Map<Long, short[]> sections, LongArrayFIFOQueue queue) {
        List<Long> topDown = new ArrayList<>(sections.keySet());
        topDown.sort(Comparator.comparingInt((Long key) -> ShipCells.y(key)).reversed());
        for (long key : topDown) {
            short[] cells = sections.get(key);
            long above = ShipCells.pack(ShipCells.x(key), ShipCells.y(key) + 1, ShipCells.z(key));
            byte[] skyAbove = sky.get(above);
            byte[] mine = sky.get(key);
            int ox = ShipCells.x(key) << 4;
            int oy = ShipCells.y(key) << 4;
            int oz = ShipCells.z(key) << 4;
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int level = skyAbove == null ? skyMax : skyAbove[z << 4 | x];
                    for (int y = 15; y >= 0 && level > 0; y--) {
                        int i = y << 8 | z << 4 | x;
                        if ((cells[i] & SKY_DOWN) == 0) {
                            level = Math.max(0, level - cost(cells[i]));
                        }
                        if (level > mine[i]) {
                            mine[i] = (byte) level;
                            queue.enqueue(ShipCells.pack(ox + x, oy + y, oz + z));
                        }
                    }
                }
            }
        }
    }

    private static void raise(Long2ObjectMap<byte[]> light, long key, int i, int level, long pos,
            LongArrayFIFOQueue queue) {
        byte[] values = light.get(key);
        if (level > values[i]) {
            values[i] = (byte) level;
            queue.enqueue(pos);
        }
    }

    private static int cost(short cell) {
        return Math.max(1, cell & 15);
    }

    /**
     * Spreads the queued cells' light. A section without blocks is air, at {@code outside}: it gets light of its own
     * once something brighter reaches it (which sky light, never brighter than outside, doesn't).
     */
    private static void flood(Map<Long, short[]> sections, Long2ObjectMap<byte[]> light, int outside,
            LongArrayFIFOQueue queue) {
        while (!queue.isEmpty()) {
            long pos = queue.dequeueLong();
            int x = ShipCells.x(pos);
            int y = ShipCells.y(pos);
            int z = ShipCells.z(pos);
            int level = light.get(ShipCells.sectionOf(x, y, z))[ShipCells.indexIn(x, y, z)];
            if (level <= 1) {
                continue;
            }
            for (int face = 0; face < 6; face++) {
                int nx = x + (face == 0 ? -1 : face == 1 ? 1 : 0);
                int ny = y + (face == 2 ? -1 : face == 3 ? 1 : 0);
                int nz = z + (face == 4 ? -1 : face == 5 ? 1 : 0);
                long key = ShipCells.sectionOf(nx, ny, nz);
                short[] cells = sections.get(key);
                if (cells == null && !light.containsKey(key)) {
                    if (level - 1 <= outside) {
                        continue;
                    }
                    byte[] values = new byte[ShipCells.SECTION_BLOCKS];
                    Arrays.fill(values, (byte) outside);
                    light.put(key, values);
                }
                int i = ShipCells.indexIn(nx, ny, nz);
                raise(light, key, i, level - (cells == null ? 1 : cost(cells[i])), ShipCells.pack(nx, ny, nz), queue);
            }
        }
    }

    /** The sky light (0 to 15) at (x, y, z) in the ship's frame. */
    public int sky(int x, int y, int z) {
        byte[] values = sky.get(ShipCells.sectionOf(x, y, z));
        return values == null ? skyMax : values[ShipCells.indexIn(x, y, z)];
    }

    /** The block light (0 to 15) at (x, y, z) in the ship's frame. */
    public int block(int x, int y, int z) {
        byte[] values = block.get(ShipCells.sectionOf(x, y, z));
        return values == null ? outsideBlock : values[ShipCells.indexIn(x, y, z)];
    }

    /** The sections light is kept for: the ship's, and those around it that its lamps and torches light. */
    public Set<Long> sections() {
        return block.keySet();
    }

    /** True if section {@code key} is lit the same as in {@code other}. */
    public boolean sameIn(ShipLight other, long key) {
        return other != null && Arrays.equals(sky.get(key), other.sky.get(key))
                && Arrays.equals(block.get(key), other.block.get(key));
    }

    public int skyMax() {
        return skyMax;
    }

    public int outsideBlock() {
        return outsideBlock;
    }
}
