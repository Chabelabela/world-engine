package io.github.chabelabela.worldengine.client.far;

import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.Planets;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * Where Minecraft's own chunks are drawn (M4): there the far terrain isn't, and nowhere else are they. A chunk is drawn
 * once it is built, and while it is within the render distance: that counts upwards too, so with height chunks give way
 * from the outside in. They are gone before the planet begins to look round.
 *
 * <p>They don't give way all at once (M4f). On the last part of the way out more and more pixels show the far terrain
 * over the chunk, until the chunk needn't be drawn any more, and over one that has just been built fewer and fewer do.
 * Render thread only.
 */
public final class ChunkCover {
    /** Chunks across the map of them. */
    static final int ACROSS = 128;
    /** Metres above the datum where chunks give way even if they are within the render distance. */
    private static final double FULL = 700;
    private static final double GONE = 900;
    /** Every chunk is looked at again once in so many frames. */
    private static final int TURNS = 16;
    /** Seconds after which a chunk is drawn though not all of it is built: Minecraft doesn't build what is hidden. */
    private static final double PATIENCE = 1;
    /** On what part of the way out to the render distance a chunk gives way, and seconds in which one takes over. */
    private static final double GIVES_WAY = 0.2;
    private static final double TAKES_OVER = 0.5;
    /** Of a chunk that may be seen everywhere, and of one that is. */
    static final int WHOLE = 14;
    static final int WHOLLY = 15;

    /** A chunk with some ground. */
    private static final class Chunk {
        int lowest;
        int highest;
        /** When some of it was first there to be drawn; not a number until then. */
        double since = Double.NaN;
        boolean built;
        /** Since when it is drawn; not a number while it isn't. */
        double drawn = Double.NaN;
    }

    private static final Long2ObjectOpenHashMap<Chunk> CHUNKS = new Long2ObjectOpenHashMap<>();
    /**
     * Four bits for every chunk, row by row, 128 in a row: 0 if it isn't drawn, and otherwise how much of it may be seen
     * at most, up to {@link #WHOLE}. How much is seen at a place in it goes by how far {@link #out} that is, which the
     * shader works out ({@code core/far_terrain.fsh}). {@link #WHOLLY} if that is all of it at every place.
     */
    static final int[] MAP = new int[ACROSS * ACROSS / 8];
    static int fromX;
    static int fromZ;
    /** How far {@link #out} a block is for every block that it is away, and how far for the height the camera is at. */
    static double outPerBlock;
    static double high;
    private static ClientLevel last;
    private static int turn;
    private static boolean on;

    private ChunkCover() {
    }

    /** From now on all chunks are drawn. */
    static void off() {
        on = false;
        CHUNKS.clear();
        Arrays.fill(MAP, 0);
    }

    /** Finds out which chunks are drawn around {@code camera}. */
    static void update(ClientLevel level, Vec3 camera, double now) {
        if (level != last) {
            CHUNKS.clear();
            last = level;
        }
        on = true;
        int middleX = (int) Math.floor(camera.x) >> 4;
        int middleZ = (int) Math.floor(camera.z) >> 4;
        fromX = middleX - ACROSS / 2;
        fromZ = middleZ - ACROSS / 2;
        Arrays.fill(MAP, 0);
        int renderDistance = Minecraft.getInstance().options.getEffectiveRenderDistance();
        int distance = Math.min(renderDistance + 1, ACROSS / 2 - 1);
        outPerBlock = 1.0 / (16 * renderDistance);
        high = high(renderDistance, camera.y);
        LevelRenderer renderer = Minecraft.getInstance().levelRenderer;
        turn = (turn + 1) % TURNS;
        for (int z = middleZ - distance; z <= middleZ + distance; z++) {
            for (int x = middleX - distance; x <= middleX + distance; x++) {
                long key = ChunkPos.pack(x, z);
                Chunk chunk = CHUNKS.get(key);
                if (chunk == null || !chunk.built || Math.floorMod(x + 5 * z, TURNS) == turn) {
                    chunk = look(level, renderer, x, z, chunk, now);
                    if (chunk == null) {
                        CHUNKS.remove(key);
                        continue;
                    }
                    CHUNKS.put(key, chunk);
                }
                double out = chunk.built ? out(renderDistance, camera, x, z, chunk.lowest, chunk.highest, false) : 1;
                if (out >= 1) {
                    chunk.drawn = Double.NaN;
                    continue;
                }
                if (Double.isNaN(chunk.drawn)) {
                    chunk.drawn = now;
                }
                int at = (z - fromZ) * ACROSS + x - fromX;
                double farthest = out(renderDistance, camera, x, z, chunk.lowest, chunk.highest, true);
                MAP[at >> 3] |= share(out, farthest, now - chunk.drawn) << 4 * (at & 7);
            }
        }
        if (turn == 0) {
            CHUNKS.keySet().removeIf((long key) -> Math.max(Math.abs(ChunkPos.getX(key) - middleX),
                    Math.abs(ChunkPos.getZ(key) - middleZ)) > distance);
        }
    }

    /**
     * What is in {@link #MAP} for a chunk whose nearest place is so far {@link #out}, its {@code farthest} so far, and
     * that has been drawn for so many seconds.
     */
    static int share(double out, double farthest, double seconds) {
        double share = Math.min((1 - out) / GIVES_WAY, seconds / TAKES_OVER);
        return share >= 1 && farthest <= 1 - GIVES_WAY ? WHOLLY
                : Math.clamp((int) Math.ceil(share * WHOLE), 1, WHOLE);
    }

    /**
     * How far the nearest or the {@code farthest} place of a chunk whose surface is between {@code lowest} and
     * {@code highest} is on the way out. From 1 on the far terrain is drawn over it: Minecraft is sure to have the
     * chunks of all that is nearer than the render distance, but not of more.
     */
    static double out(int renderDistance, Vec3 camera, int chunkX, int chunkZ, int lowest, int highest,
            boolean farthest) {
        double x = Math.abs(chunkX * 16 + 8 - camera.x);
        double z = Math.abs(chunkZ * 16 + 8 - camera.z);
        double away = farthest ? Math.hypot(x + 8, z + 8) : Math.hypot(Math.max(x - 8, 0), Math.max(z - 8, 0));
        double high = high(renderDistance, camera.y,
                Math.max(Math.abs(camera.y - lowest), Math.abs(camera.y - highest)));
        return Math.hypot(away / (16 * renderDistance),
                farthest ? Math.max(high, high(renderDistance, camera.y)) : high);
    }

    /** How far out the ground right under the camera is, if it is {@code up} metres above or below. */
    private static double high(int renderDistance, double y, double up) {
        // Minecraft itself leaves out what is more than the render distance above or below.
        return Math.max(up / (16 * Math.max(renderDistance - 1, 1)),
                (y - LevelShape.SEA_LEVEL - FULL) / (GONE - FULL));
    }

    private static double high(int renderDistance, double y) {
        return high(renderDistance, y, Math.abs(y - LevelShape.SEA_LEVEL));
    }

    /** Whether Minecraft is to draw what it has built of a chunk. */
    public static boolean draws(int chunkX, int chunkZ) {
        if (!on || !CHUNKS.containsKey(ChunkPos.pack(chunkX, chunkZ))) {
            return true; // nothing else is drawn there
        }
        int x = chunkX - fromX;
        int z = chunkZ - fromZ;
        return x >= 0 && z >= 0 && x < ACROSS && z < ACROSS && share(x, z) != 0;
    }

    private static int share(int x, int z) {
        return MAP[(z * ACROSS + x) >> 3] >>> 4 * (x & 7) & 15;
    }

    /** {@link #draws} for eight by eight chunks from the given one on, a bit for each, row by row. */
    public static long drawn(int chunkX, int chunkZ) {
        if (!on) {
            return -1;
        }
        long drawn = 0;
        for (int i = 0; i < 64; i++) {
            drawn |= draws(chunkX + (i & 7), chunkZ + (i >> 3)) ? 1L << i : 0;
        }
        return drawn;
    }

    /** What there is of a chunk now, given what there was; null if there is no ground that could be drawn. */
    private static Chunk look(ClientLevel level, LevelRenderer renderer, int chunkX, int chunkZ, Chunk before,
            double now) {
        ChunkAccess access = level.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
        int x0 = chunkX << 4;
        int z0 = chunkZ << 4;
        if (access == null || Planets.at(x0, z0) == null && PlanetTerrain.bands().at(x0, z0) == null) {
            return null; // or it is empty: there the planet goes on unseen by Minecraft
        }
        Chunk chunk = before == null ? new Chunk() : before;
        chunk.lowest = Integer.MAX_VALUE;
        chunk.highest = Integer.MIN_VALUE;
        for (int i = 0; i < 16; i++) {
            // Between leaves one sees the ground.
            chunk.lowest = Math.min(chunk.lowest, access.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    i % 4 * 5, i / 4 * 5));
            chunk.highest = Math.max(chunk.highest, access.getHeight(Heightmap.Types.WORLD_SURFACE, i % 4 * 5,
                    i / 4 * 5));
        }
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        int built = 0;
        int sections = 0;
        for (int y = chunk.lowest >> 4; y <= chunk.highest >> 4; y++) {
            sections++;
            built += renderer.isSectionCompiledAndVisible(at.set(x0 + 8, (y << 4) + 8, z0 + 8), 0) ? 1 : 0;
        }
        if (built == 0) {
            chunk.since = Double.NaN;
        } else if (Double.isNaN(chunk.since)) {
            chunk.since = now;
        }
        chunk.built = built == sections || now - chunk.since > PATIENCE;
        return chunk;
    }

    /**
     * How much of the rectangle of blocks from ({@code x0}, {@code z0}) to ({@code x1}, {@code z1}), exclusive, is
     * covered: 0 for nothing, 2 for all, wholly, 1 for some.
     */
    static int covers(double x0, double z0, double x1, double z1) {
        int left = (int) Math.floor(x0 / 16) - fromX;
        int right = (int) Math.ceil(x1 / 16) - fromX;
        int top = (int) Math.floor(z0 / 16) - fromZ;
        int bottom = (int) Math.ceil(z1 / 16) - fromZ;
        boolean all = left >= 0 && top >= 0 && right <= ACROSS && bottom <= ACROSS;
        boolean some = false;
        for (int z = Math.max(top, 0); z < Math.min(bottom, ACROSS); z++) {
            for (int x = Math.max(left, 0); x < Math.min(right, ACROSS); x++) {
                int share = share(x, z);
                all &= share == WHOLLY;
                some |= share != 0;
                if (some && !all) {
                    return 1;
                }
            }
        }
        return some && all ? 2 : some ? 1 : 0;
    }
}
