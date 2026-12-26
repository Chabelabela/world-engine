package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.content.DecouplerBlock;
import io.github.chabelabela.worldengine.ship.fly.ShipStages;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * What a ship falls into when its blocks don't all hold together any more ({@link ShipJoints}). The piece with the
 * Control Seat goes on as the ship it was, or else that with the Ship Core, or else the largest; each other one becomes a
 * ship of its own. A few loose blocks are no ship: they are {@link #crumbs}.
 */
final class ShipPieces {
    /** So many blocks that come loose are a ship; fewer are only if a decoupler let go of them. */
    static final int LEAST = 4;
    /** At most so many ships come of one at once; the smallest pieces beyond that are crumbs. */
    static final int MOST = 16;
    /** How far from someone aboard the block is looked for that they stay with. */
    private static final int NEAR = 4;

    /** The blocks of a piece by their packed places in the ship, and the box around them, corners included. */
    record Piece(Long2ObjectMap<BlockState> blocks, int[] min, int[] max) {
        private double distanceToSqr(Vec3 place) {
            return new AABB(min[0], min[1], min[2], max[0] + 1, max[1] + 1, max[2] + 1).distanceToSqr(place);
        }
    }

    /**
     * Where {@code count} decouplers held pieces {@code one} and {@code other} together that were just fired: {@code
     * middle} is the middle of that, and {@code way} is the way from the first to the second.
     */
    record Joint(int one, int other, Vec3 middle, Vec3 way, int count) {
    }

    /** Whether a block collides with anything. */
    @FunctionalInterface
    interface Solid {
        boolean test(long cell, BlockState state);
    }

    /** The first goes on as the ship it was. */
    private final List<Piece> pieces = new ArrayList<>();
    private final LongSet crumbs = new LongOpenHashSet();
    private final List<Joint> joints = new ArrayList<>();
    /** Which piece each block is in; -1 for crumbs and where there is none. */
    private final Long2IntOpenHashMap in = new Long2IntOpenHashMap();

    /**
     * What a ship of {@code blocks} falls into, the decouplers at {@code fired} having just let go, and some joints being
     * {@code torn}. There are no pieces if nothing of it is {@code solid}.
     */
    ShipPieces(Long2ObjectMap<BlockState> blocks, LongSet fired, ShipJoints.Torn torn, Solid solid) {
        in.defaultReturnValue(-1);
        Long2IntOpenHashMap parts = ShipJoints.parts(blocks, ShipJoints::joined, torn);
        int count = 1 + parts.values().intStream().max().orElse(-1);
        if (count == 0) {
            return;
        }
        List<Long2ObjectMap<BlockState>> found = new ArrayList<>();
        int[] rank = new int[count];
        boolean[] ship = new boolean[count];
        boolean[] dropped = new boolean[count];
        for (int i = 0; i < count; i++) {
            found.add(new Long2ObjectOpenHashMap<>());
        }
        for (var block : blocks.long2ObjectEntrySet()) {
            long cell = block.getLongKey();
            int part = parts.get(cell);
            found.get(part).put(cell, block.getValue());
            rank[part] |= ShipStages.rank(block.getValue());
            ship[part] |= solid.test(cell, block.getValue());
        }
        for (long cell : fired) {
            if (blocks.containsKey(cell)) {
                dropped[parts.get(cell)] = true;
                int beyond = parts.get(ShipJoints.next(cell, blocks.get(cell).getValue(DecouplerBlock.FACING)));
                if (beyond >= 0) {
                    dropped[beyond] = true;
                }
            }
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            if (ship[i]) {
                order.add(i);
            }
        }
        order.sort(Comparator.<Integer>comparingInt(i -> -rank[i]).thenComparingInt(i -> -found.get(i).size()));
        for (int part : order) {
            boolean enough = found.get(part).size() >= LEAST || dropped[part];
            if (pieces.isEmpty() || enough && pieces.size() <= MOST) {
                for (long cell : found.get(part).keySet()) {
                    in.put(cell, pieces.size());
                }
                pieces.add(boxed(found.get(part)));
            }
        }
        for (long cell : blocks.keySet()) {
            if (in.get(cell) < 0) {
                crumbs.add(cell);
            }
        }
        findJoints(blocks, fired);
    }

    private static Piece boxed(Long2ObjectMap<BlockState> blocks) {
        int[] min = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] max = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (long cell : blocks.keySet()) {
            int[] at = {ShipCells.x(cell), ShipCells.y(cell), ShipCells.z(cell)};
            for (int i = 0; i < 3; i++) {
                min[i] = Math.min(min[i], at[i]);
                max[i] = Math.max(max[i], at[i]);
            }
        }
        return new Piece(blocks, min, max);
    }

    private void findJoints(Long2ObjectMap<BlockState> blocks, LongSet fired) {
        record Between(int one, int other, Direction way) {
        }
        Map<Between, double[]> between = new TreeMap<>(Comparator.comparingInt(Between::one)
                .thenComparingInt(Between::other).thenComparing(Between::way));
        for (long cell : fired) {
            if (!blocks.containsKey(cell)) {
                continue;
            }
            Direction way = blocks.get(cell).getValue(DecouplerBlock.FACING);
            int one = in.get(cell);
            int other = in.get(ShipJoints.next(cell, way));
            if (one >= 0 && other >= 0 && one != other) {
                double[] sum = between.computeIfAbsent(new Between(one, other, way), key -> new double[4]);
                sum[0] += ShipCells.x(cell) + 0.5 + 0.5 * way.getStepX();
                sum[1] += ShipCells.y(cell) + 0.5 + 0.5 * way.getStepY();
                sum[2] += ShipCells.z(cell) + 0.5 + 0.5 * way.getStepZ();
                sum[3]++;
            }
        }
        between.forEach((key, sum) -> joints.add(new Joint(key.one, key.other,
                new Vec3(sum[0], sum[1], sum[2]).scale(1 / sum[3]), Vec3.atLowerCornerOf(key.way.getUnitVec3i()),
                (int) sum[3])));
    }

    /** The first of them goes on as the ship it was. */
    List<Piece> pieces() {
        return pieces;
    }

    /** What belongs to none of the {@link #pieces}. */
    LongSet crumbs() {
        return crumbs;
    }

    /** Where fired decouplers held two pieces together. */
    List<Joint> joints() {
        return joints;
    }

    /** Whether the ship stays as it is. */
    boolean whole() {
        return pieces.size() == 1 && crumbs.isEmpty();
    }

    /**
     * The piece that who or what is at {@code place} of the ship stays with: the one with the block {@code on}, that they
     * stand or sit on, if it isn't null; else the one that is nearest.
     */
    int at(Vec3 place, BlockPos on) {
        if (on != null) {
            int piece = in.get(ShipCells.pack(on.getX(), on.getY(), on.getZ()));
            if (piece >= 0) {
                return piece;
            }
        }
        int nearest = -1;
        double distance = Double.MAX_VALUE;
        BlockPos middle = BlockPos.containing(place);
        for (BlockPos pos : BlockPos.betweenClosed(middle.offset(-NEAR, -NEAR, -NEAR),
                middle.offset(NEAR, NEAR, NEAR))) {
            int piece = in.get(ShipCells.pack(pos.getX(), pos.getY(), pos.getZ()));
            if (piece >= 0) {
                double off = Mth.square(place.x - Mth.clamp(place.x, pos.getX(), pos.getX() + 1.0))
                        + Mth.square(place.y - Mth.clamp(place.y, pos.getY(), pos.getY() + 1.0))
                        + Mth.square(place.z - Mth.clamp(place.z, pos.getZ(), pos.getZ() + 1.0));
                if (off < distance) {
                    distance = off;
                    nearest = piece;
                }
            }
        }
        if (nearest >= 0) {
            return nearest;
        }
        for (int i = 0; i < pieces.size(); i++) {
            double off = pieces.get(i).distanceToSqr(place);
            if (off < distance) {
                distance = off;
                nearest = i;
            }
        }
        return Math.max(nearest, 0);
    }
}
