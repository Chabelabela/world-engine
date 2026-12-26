package io.github.chabelabela.worldengine.nativebridge;

import java.util.Arrays;

/**
 * The blocks of a ship, for {@link NativeCore.PhysicsWorld#addShip}: where each sits on the ship's grid (block
 * (x, y, z) fills [x, x + 1) × [y, y + 1) × [z, z + 1) of the ship's frame), its {@link Matter}, and how it collides.
 * Positions must be distinct and masses positive.
 */
public final class ShipBlocks {
    /** Most blocks a ship may have; keep equal to {@code we_physics::MAX_SHIP_BLOCKS}. */
    public static final int MAX_BLOCKS = 32_768;
    /** Most boxes one block may have; keep equal to {@code we_physics::MAX_BLOCK_BOXES}. */
    public static final int MAX_BOXES_PER_BLOCK = 16;
    /** {@code WE_PHYSICS_SHAPE_FULL}. */
    private static final int FULL = -1;
    /** {@code WE_PHYSICS_MATTER_LEN}. */
    private static final int MATTER = 3;

    private int[] blocks = new int[4 * 16];
    private double[] matter = new double[MATTER * 16];
    private double[] boxes = new double[6 * 16];
    private int count;
    private int boxCount;

    /** A full cube of {@code mass} at ({@code x}, {@code y}, {@code z}) that no air burns and nothing breaks. */
    public ShipBlocks full(int x, int y, int z, double mass) {
        return full(x, y, z, Matter.of(mass));
    }

    /** A full cube at ({@code x}, {@code y}, {@code z}). */
    public ShipBlocks full(int x, int y, int z, Matter matter) {
        return add(x, y, z, matter, FULL);
    }

    /**
     * A block at ({@code x}, {@code y}, {@code z}) that collides as the given boxes, six numbers each (min x, y, z,
     * then max x, y, z) in the block's frame: 0 to 1, or up to 1 beyond for fences and walls. Its mass is spread
     * over the boxes.
     */
    public ShipBlocks boxes(int x, int y, int z, Matter matter, double... minMax) {
        int n = minMax.length / 6;
        if (minMax.length % 6 != 0 || n < 1 || n > MAX_BOXES_PER_BLOCK) {
            throw new IllegalArgumentException("A block has 1 to " + MAX_BOXES_PER_BLOCK + " boxes of 6 numbers");
        }
        requireRoom();
        if (6 * (boxCount + n) > boxes.length) {
            boxes = Arrays.copyOf(boxes, Math.max(2 * boxes.length, 6 * (boxCount + n)));
        }
        System.arraycopy(minMax, 0, boxes, 6 * boxCount, minMax.length);
        boxCount += n;
        return add(x, y, z, matter, n);
    }

    /** A block at ({@code x}, {@code y}, {@code z}) that doesn't collide (a torch, a flower); its mass still counts. */
    public ShipBlocks empty(int x, int y, int z, Matter matter) {
        return add(x, y, z, matter, 0);
    }

    private void requireRoom() {
        if (count == MAX_BLOCKS) {
            throw new IllegalStateException("A ship has at most " + MAX_BLOCKS + " blocks");
        }
    }

    private ShipBlocks add(int x, int y, int z, Matter of, int shape) {
        requireRoom();
        if (4 * (count + 1) > blocks.length) {
            blocks = Arrays.copyOf(blocks, 2 * blocks.length);
            matter = Arrays.copyOf(matter, 2 * matter.length);
        }
        blocks[4 * count] = x;
        blocks[4 * count + 1] = y;
        blocks[4 * count + 2] = z;
        blocks[4 * count + 3] = shape;
        matter[MATTER * count] = of.mass();
        matter[MATTER * count + 1] = of.limit();
        matter[MATTER * count + 2] = of.strength();
        count++;
        return this;
    }

    public int size() {
        return count;
    }

    int boxCount() {
        return boxCount;
    }

    /** Four ints per block: x, y, z, and -1 (full), 0 (no collision) or its number of boxes. */
    int[] blockArray() {
        return Arrays.copyOf(blocks, 4 * count);
    }

    /** Three doubles per block: its mass, how hot its skin may get, and its strength. */
    double[] matterArray() {
        return Arrays.copyOf(matter, MATTER * count);
    }

    double[] boxArray() {
        return Arrays.copyOf(boxes, 6 * boxCount);
    }
}
