package io.github.chabelabela.worldengine.level;

import io.github.chabelabela.worldengine.far.FarTile;
import io.github.chabelabela.worldengine.far.FarTile.Look;
import io.github.chabelabela.worldengine.nativebridge.FarColumns;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.SeamBand;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * What a chunk looks like from above (M4e), column by column, x first: how high it is above the datum, in metres, what
 * its ground looks like (or the snow on a tree), and the leaves over it or null. Of trees also: how far below their top
 * the ground is, what is under the leaves, and how much of the way down is leaves, and how much trunk from the ground up.
 */
record ChunkLooks(short[] heights, Look[] grounds, BlockState[] leaves, byte[] hollow, BlockState[] beds, byte[] crowns,
        byte[] trunks, Woods woods) {
    static final int ACROSS = 16;
    private static final int COLUMNS = ACROSS * ACROSS;
    /** The level whose cells are as wide as a chunk. Cells of coarser ones stand for the chunk at their middle. */
    static final int WHOLE = 4;
    /** Woods are told apart by how much of the ground they hide in so many steps. */
    private static final int STEPS = 10;

    /** What a cell of the far terrain is like. */
    record Cell(Look look, int height, int hollow, int crown) {
    }

    private ChunkLooks() {
        this(new short[COLUMNS], new Look[COLUMNS], new BlockState[COLUMNS], new byte[COLUMNS],
                new BlockState[COLUMNS], new byte[COLUMNS], new byte[COLUMNS], new Woods());
    }

    /**
     * What trees a chunk has: in which of its squares of 4 by 4 columns, how high they are there on average, with the gaps
     * between them, and what part of the ground is under them. From far away a wood is the same all over the chunk, as a
     * generated one is. If each square had its own, chunks that have been there would look rough beside those.
     */
    private static final class Woods {
        static final int SQUARE = 4;
        private static final int ACROSS = ChunkLooks.ACROSS / SQUARE;
        /** From so many squares on, all of the chunk is a wood. */
        private static final int DENSE = 12;

        private final boolean[] squares = new boolean[ACROSS * ACROSS];
        private float height;
        private float share;

        private static int square(int column) {
            return column / ChunkLooks.ACROSS / SQUARE * ACROSS + column % ChunkLooks.ACROSS / SQUARE;
        }

        void of(ChunkLooks looks) {
            int found = 0;
            for (int i = 0; i < COLUMNS; i++) {
                if (looks.beds[i] != null && !squares[square(i)]) {
                    squares[square(i)] = true;
                    found++;
                }
            }
            if (found >= DENSE) {
                Arrays.fill(squares, true);
            }
            int columns = 0;
            int trees = 0;
            int heights = 0;
            for (int i = 0; i < COLUMNS; i++) {
                if (squares[square(i)] && looks.isLand(i)) {
                    columns++;
                    trees += looks.beds[i] == null ? 0 : 1;
                    heights += looks.treeHeight(i);
                }
            }
            height = columns == 0 ? 0 : (float) heights / columns;
            share = columns == 0 ? 0 : (float) trees / columns;
        }

        /** What part of a cell of {@code across} by {@code across} columns is wood. */
        float in(int x, int z, int across) {
            int found = 0;
            int all = across / SQUARE;
            for (int j = 0; j < all * all; j++) {
                found += squares[(z * all + j / all) * ACROSS + x * all + j % all] ? 1 : 0;
            }
            return (float) found / (all * all);
        }
    }

    /** Whether a column isn't open water. */
    private boolean isLand(int i) {
        return beds[i] != null || !isWater(grounds[i]);
    }

    /** How far the top of a tree is above the ground. */
    private int treeHeight(int i) {
        return beds[i] == null ? 0 : hollow[i] & 0xFF;
    }

    /** Looks at every column: some tens of microseconds. */
    static ChunkLooks of(ChunkAccess chunk) {
        ChunkLooks looks = new ChunkLooks();
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        Look last = null;
        for (int i = 0; i < COLUMNS; i++) {
            int x = minX + i % ACROSS;
            int z = minZ + i / ACROSS;
            int top = Math.max(chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z), chunk.getMinY());
            boolean snow = chunk.getBlockState(pos.set(x, top + 1, z)).is(Blocks.SNOW);
            BlockState state = chunk.getBlockState(pos.setY(top));
            int ground = top;
            if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) {
                BlockState leaves = null;
                BlockState trunk = null;
                BlockState at = state;
                int y = top;
                int crown = 0;
                int foot = 0; // the trunk's top, if it goes on down to the ground
                while (y > chunk.getMinY() && isAirOrTree(at)) {
                    leaves = leaves == null && at.is(BlockTags.LEAVES) ? at.getBlock().defaultBlockState() : leaves;
                    boolean log = at.is(BlockTags.LOGS);
                    foot = !log ? chunk.getMinY() : trunk == null ? y : foot;
                    trunk = log ? at : null;
                    crown += crown == top - y && (log || at.is(BlockTags.LEAVES)) ? 1 : 0;
                    at = chunk.getBlockState(pos.setY(--y));
                }
                // Logs without leaves are somebody's house.
                if (leaves != null) {
                    ground = y;
                    state = at;
                    looks.leaves[i] = snow ? null : leaves;
                    looks.hollow[i] = (byte) Math.min(top - ground, 255);
                    looks.beds[i] = trunk != null ? trunk.getBlock().defaultBlockState() : at;
                    looks.trunks[i] = (byte) (trunk == null ? 0 : Math.min(foot - ground, looks.hollow[i] & 0xFF));
                    looks.crowns[i] = (byte) Math.min(crown, (looks.hollow[i] & 0xFF) - (looks.trunks[i] & 0xFF));
                }
            }
            Holder<Biome> biome = chunk.getNoiseBiome(x >> 2, top >> 2, z >> 2);
            Look look;
            if (snow) {
                look = new Look(Blocks.SNOW_BLOCK.defaultBlockState(), biome);
            } else if (state.getFluidState().is(FluidTags.WATER) && !state.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP)) {
                int bed = Math.max(chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z), chunk.getMinY());
                look = Look.water(Blocks.WATER.defaultBlockState(), biome, chunk.getBlockState(pos.setY(bed)),
                        Math.max(ground - bed, 1));
            } else {
                look = new Look(state, biome);
            }
            last = look.equals(last) ? last : look;
            looks.grounds[i] = last;
            looks.heights[i] = (short) (top - LevelShape.surfaceY(0));
        }
        looks.woods.of(looks);
        return looks;
    }

    private static boolean isAirOrTree(BlockState state) {
        return state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)
                || !state.is(BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP) && state.getFluidState().isEmpty();
    }

    /** The same as seen on the face that {@code band} is a copy of, for a chunk at block ({@code minX}, {@code minZ}). */
    ChunkLooks onTwin(SeamBand band, int minX, int minZ) {
        ChunkLooks twin = new ChunkLooks();
        for (int i = 0; i < COLUMNS; i++) {
            int[] at = band.twinBlock(minX + i % ACROSS, minZ + i / ACROSS);
            int to = (at[1] & ACROSS - 1) * ACROSS + (at[0] & ACROSS - 1);
            twin.heights[to] = heights[i];
            twin.grounds[to] = grounds[i];
            twin.leaves[to] = leaves[i];
            twin.hollow[to] = hollow[i];
            twin.beds[to] = beds[i];
            twin.crowns[to] = crowns[i];
            twin.trunks[to] = trunks[i];
        }
        twin.woods.of(twin);
        return twin;
    }

    /**
     * The cell ({@code x}, {@code z}) of {@code level} in this chunk; there is one from {@link #WHOLE} on. Small cells
     * stand for a single column each, as generated ones do. Larger ones are what all of their columns are together.
     */
    Cell cell(int level, int x, int z) {
        int across = 1 << level;
        if (level < FarColumns.CANOPY) {
            int i = (z * across + across / 2) * ACROSS + x * across + across / 2;
            int height = FarTile.rounded(heights[i], level);
            if (beds[i] == null) {
                return new Cell(grounds[i], height, 0, 0);
            }
            Look look = Look.tree(leaves[i] == null ? grounds[i].top() : leaves[i], grounds[i].biome(), beds[i]);
            return new Cell(look, height, (hollow[i] & 0xFF) - (trunks[i] & 0xFF), crowns[i] & 0xFF);
        }
        across = Math.min(across, ACROSS);
        Object2IntOpenHashMap<Look> votes = new Object2IntOpenHashMap<>();
        for (int j = 0; j < across * across; j++) {
            votes.addTo(grounds[index(x, z, across, j)], 1);
        }
        Look ground = most(votes, Look::top);
        boolean water = isWater(ground);
        int all = 0;
        int sum = 0;
        Object2IntOpenHashMap<BlockState> trees = new Object2IntOpenHashMap<>();
        for (int j = 0; j < across * across; j++) {
            int i = index(x, z, across, j);
            if (water && grounds[i].equals(ground)) {
                return new Cell(ground, FarTile.rounded(heights[i] - treeHeight(i), level), 0, 0);
            }
            if (isLand(i)) {
                all++;
                sum += heights[i] - treeHeight(i);
            }
            if (leaves[i] != null) {
                trees.addTo(leaves[i], 1);
            }
        }
        float wood = woods.in(x, z, across);
        int height = FarTile.rounded(Math.round((float) sum / all + wood * woods.height), level);
        int hidden = Math.round(wood * woods.share * STEPS) * 100 / STEPS;
        if (trees.isEmpty() && hidden > 0 && !ground.top().is(Blocks.SNOW_BLOCK)) {
            // A gap in a dense wood: its trees are those around it.
            Arrays.stream(leaves).filter(Objects::nonNull).forEach(tree -> trees.addTo(tree, 1));
        }
        Look look = hidden == 0 || trees.isEmpty() ? ground
                : Look.woods(most(trees, tree -> tree), ground.biome(), ground.top(), hidden);
        return new Cell(look, height, 0, 0);
    }

    /** What has the most votes, and of several the same one in whichever order they came. */
    private static <T> T most(Object2IntOpenHashMap<T> votes, Function<T, BlockState> block) {
        return votes.object2IntEntrySet().stream().max(Comparator.<Object2IntMap.Entry<T>>comparingInt(
                Object2IntMap.Entry::getIntValue).thenComparingInt(entry -> Block.getId(block.apply(entry.getKey()))))
                .orElseThrow().getKey();
    }

    private static int index(int x, int z, int across, int j) {
        return (z * across + j / across) * ACROSS + x * across + j % across;
    }

    private static boolean isWater(Look look) {
        return look.top().is(Blocks.WATER);
    }
}
