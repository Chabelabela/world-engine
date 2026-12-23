package io.github.chabelabela.worldengine.nativebridge;

import java.util.Arrays;

/**
 * One 16x16x16 terrain section, for {@link NativeCore.PhysicsWorld#setSection}: which of its blocks are full cubes,
 * the boxes of the others that collide (slabs, stairs, fences), and its water.
 */
public final class TerrainSection {
    private final long[] full = new long[64];
    private double[] boxes = new double[0];
    private int boxCount;
    private byte[] water;

    /** Where a block is in Minecraft's section order. */
    private static int index(int x, int y, int z) {
        if ((x | y | z) >>> 4 != 0) {
            throw new IllegalArgumentException("(" + x + ", " + y + ", " + z + ") is outside a section");
        }
        return (y << 8) | (z << 4) | x;
    }

    /** Marks block ({@code x}, {@code y}, {@code z}) of the section, each 0-15, as a full cube. */
    public TerrainSection full(int x, int y, int z) {
        int i = index(x, y, z);
        full[i >>> 6] |= 1L << (i & 63);
        return this;
    }

    /** Adds one box in the section's frame: 0 to 16 on every axis, or up to 1 beyond for fences and walls. */
    public TerrainSection box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        if (6 * (boxCount + 1) > boxes.length) {
            boxes = Arrays.copyOf(boxes, Math.max(48, 2 * boxes.length));
        }
        double[] b = {minX, minY, minZ, maxX, maxY, maxZ};
        System.arraycopy(b, 0, boxes, 6 * boxCount, 6);
        boxCount++;
        return this;
    }

    /** Block ({@code x}, {@code y}, {@code z}) is {@code ninths} ninths full of water, 0 to 8: still water is 8. */
    public TerrainSection water(int x, int y, int z, int ninths) {
        int i = index(x, y, z);
        if (ninths < 0 || ninths > 8) {
            throw new IllegalArgumentException(ninths + " ninths of water");
        }
        if (water == null && ninths > 0) {
            water = new byte[4096];
        }
        if (water != null) {
            water[i] = (byte) ninths;
        }
        return this;
    }

    /** True if nothing in the section collides. */
    public boolean isEmpty() {
        return boxCount == 0 && Arrays.stream(full).allMatch(w -> w == 0);
    }

    /** The water of each block in ninths, or null if there is none. */
    byte[] waterArray() {
        return water;
    }

    long[] fullMask() {
        return full.clone();
    }

    int boxCount() {
        return boxCount;
    }

    double[] boxArray() {
        return Arrays.copyOf(boxes, 6 * boxCount);
    }
}
