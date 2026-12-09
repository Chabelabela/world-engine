package io.github.chabelabela.worldengine.ship;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds the blocks a structure is made of: every block reachable from a start block through shared faces that the
 * filter accepts, nearest first, up to a limit.
 */
public final class FloodFill {
    /** A block position. */
    public record Pos(int x, int y, int z) {
    }

    /** The blocks found, the start first; {@code tooMany} if there were more than the limit (then only some). */
    public record Result(List<Pos> blocks, boolean tooMany) {
    }

    /** Which blocks belong to the structure. */
    @FunctionalInterface
    public interface Filter {
        boolean include(int x, int y, int z);
    }

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private FloodFill() {
    }

    /** The structure around ({@code x}, {@code y}, {@code z}); empty if the filter rejects the start itself. */
    public static Result fill(int x, int y, int z, Filter filter, int limit) {
        List<Pos> found = new ArrayList<>();
        if (!filter.include(x, y, z)) {
            return new Result(found, false);
        }
        Set<Pos> seen = new HashSet<>();
        ArrayDeque<Pos> queue = new ArrayDeque<>();
        Pos start = new Pos(x, y, z);
        seen.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            Pos p = queue.poll();
            found.add(p);
            if (found.size() > limit) {
                return new Result(found, true);
            }
            for (int[] f : FACES) {
                Pos n = new Pos(p.x() + f[0], p.y() + f[1], p.z() + f[2]);
                if (seen.add(n) && filter.include(n.x(), n.y(), n.z())) {
                    queue.add(n);
                }
            }
        }
        return new Result(found, false);
    }
}
