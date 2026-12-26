package io.github.chabelabela.worldengine.ship.fly;

import io.github.chabelabela.worldengine.content.ControlSeatBlock;
import io.github.chabelabela.worldengine.content.DecouplerBlock;
import io.github.chabelabela.worldengine.content.ThrusterBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.ship.ShipJoints;
import it.unimi.dsi.fastutil.ints.IntAVLTreeSet;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The parts that a ship's decouplers hold together, and what follows from that: in which order they are dropped, which
 * thrusters wait until then, and which tanks each engine draws from. Worked out from the ship's blocks alone, by the
 * server and by clients alike.
 *
 * <p>The part with the Control Seat stays to the end; if none or several have one, the part with the Ship Core.
 * Decouplers side by side are a layer, and let go together, always on the side of what stays, so that they fall away with
 * what they drop. The layers farthest out go first, counted in layers in between; of those, the ones that drop engines.
 *
 * <p>A thruster waits while a decoupler holds something on to its part on the side its nozzle points to: that is the
 * stage below. Boosters at the sides don't keep it waiting. An engine burns what is in the tanks of its own part, and
 * tanks without an engine of their own feed the part they hang on.
 */
public final class ShipStages {
    /** A ship in one piece. */
    public static final ShipStages WHOLE = new ShipStages(new Long2IntOpenHashMap(), new LongOpenHashSet(), List.of(),
            new Long2IntOpenHashMap(), List.of(new Step(new int[1], new int[1])));
    /** So many drops ahead it is known what is left of the ship. */
    private static final int AHEAD = 8;
    private static final int NOWHERE = Integer.MAX_VALUE;

    /** A decoupler at {@code cell} of the ship that lets go of what is at its end {@code side} when it is fired. */
    public record Shot(long cell, Direction side) {
    }

    /**
     * The ship once some stages are dropped. Of each part: the number of the tanks that its own are among or that its
     * engines draw from, or -1 if it is gone; and the sides where a decoupler holds something, a bit for each.
     */
    record Step(int[] tanks, int[] held) {
        boolean has(int part) {
            return tanks[part] >= 0;
        }

        /** Whether a thruster of {@code part} whose nozzle points along {@code nozzle} waits for a stage to be dropped. */
        boolean waits(int part, Direction nozzle) {
            return (held[part] & 1 << nozzle.ordinal()) != 0;
        }
    }

    /** A layer of decouplers that lie along {@code axis}: the parts at their two ends, and which part they are in. */
    private static final class Layer {
        final List<Long> cells = new ArrayList<>();
        final Direction.Axis axis;
        final int in;
        IntAVLTreeSet before = new IntAVLTreeSet();
        IntAVLTreeSet behind = new IntAVLTreeSet();
        /** Which end lets go when it is fired, and which key press does that; null if it holds nothing. */
        Direction side;
        int turn;
        boolean fired;

        Layer(Direction.Axis axis, int in) {
            this.axis = axis;
            this.in = in;
        }

        IntAVLTreeSet all() {
            IntAVLTreeSet all = new IntAVLTreeSet(before);
            all.addAll(behind);
            all.add(in);
            return all;
        }
    }

    /** Which tanks belong together: the number of each tank, and of those that each engine and gas jet draws from. */
    private final Long2IntMap numbers;
    private final LongSet waiting;
    private final List<List<Shot>> order;
    /** The part of the ship that each block is in, and what there is of the ship after each drop, from none on. */
    private final Long2IntMap parts;
    private final List<Step> steps;

    private ShipStages(Long2IntMap numbers, LongSet waiting, List<List<Shot>> order, Long2IntMap parts,
            List<Step> steps) {
        this.numbers = numbers;
        this.waiting = waiting;
        this.order = order;
        this.parts = parts;
        this.steps = steps;
    }

    /** Which part of the ship the block at {@code cell} is in: decouplers are what is between parts. */
    int part(long cell) {
        return parts.get(cell);
    }

    /** What there is of the ship now, after the next drop, and so on. */
    List<Step> steps() {
        return steps;
    }

    /** The number of the tanks that what is at {@code cell} is one of, or draws from. */
    public int number(long cell) {
        return numbers.get(cell);
    }

    /** Whether the thruster at {@code cell} waits for a stage to be dropped: until then only redstone lights it. */
    public boolean waits(long cell) {
        return waiting.contains(cell);
    }

    /** How many times something can be dropped still. */
    public int left() {
        return order.size();
    }

    /** What the pilot fires next, or nothing. */
    public List<Shot> next() {
        return order.isEmpty() ? List.of() : order.getFirst();
    }

    /** What is fired along with the decoupler at {@code cell}: its whole layer; nothing if it holds nothing. */
    public List<Shot> with(long cell) {
        for (List<Shot> stage : order) {
            for (Shot shot : stage) {
                if (shot.cell == cell) {
                    return beside(stage, shot);
                }
            }
        }
        return List.of();
    }

    /** Those of {@code stage} in the same layer as {@code first}. */
    private static List<Shot> beside(List<Shot> stage, Shot first) {
        List<Shot> found = new ArrayList<>(List.of(first));
        for (int i = 0; i < found.size(); i++) {
            Shot at = found.get(i);
            for (Direction way : Direction.values()) {
                if (way.getAxis() != at.side.getAxis()) {
                    Shot next = new Shot(ShipJoints.next(at.cell, way), at.side);
                    if (stage.contains(next) && !found.contains(next)) {
                        found.add(next);
                    }
                }
            }
        }
        return found;
    }

    boolean sameTanks(ShipStages other) {
        return numbers.equals(other.numbers);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ShipStages s && numbers.equals(s.numbers) && waiting.equals(s.waiting)
                && order.equals(s.order);
    }

    @Override
    public int hashCode() {
        return 31 * numbers.hashCode() + order.hashCode();
    }

    /** The stages of a ship made of {@code blocks}, by their packed places. */
    public static ShipStages of(Long2ObjectMap<BlockState> blocks) {
        Long2IntOpenHashMap parts = ShipJoints.parts(blocks, ShipJoints::firm);
        int count = 1 + parts.values().intStream().max().orElse(-1);
        if (count < 2) {
            return WHOLE;
        }
        return new Search(blocks, parts, count).stages();
    }

    /** What is found out on the way. */
    private static final class Search {
        final Long2ObjectMap<BlockState> blocks;
        final Long2IntOpenHashMap parts;
        final List<Layer> layers = new ArrayList<>();
        /** Of each part: how many layers it is away from the one that stays, and the part before it on the way there. */
        final int[] depth;
        final int[] parent;
        final boolean[] engines;
        final boolean[] tanks;
        final int root;

        Search(Long2ObjectMap<BlockState> blocks, Long2IntOpenHashMap parts, int count) {
            this.blocks = blocks;
            this.parts = parts;
            depth = new int[count];
            parent = new int[count];
            engines = new boolean[count];
            tanks = new boolean[count];
            int[] size = new int[count];
            int[] rank = new int[count];
            for (Long2IntMap.Entry entry : parts.long2IntEntrySet()) {
                int part = entry.getIntValue();
                BlockState state = blocks.get(entry.getLongKey());
                size[part]++;
                rank[part] |= rank(state);
                engines[part] |= state.getBlock() instanceof ThrusterBlock;
                tanks[part] |= isTank(state);
            }
            root = first(rank, size);
            findLayers();
            measure();
        }

        /** The part that stays to the end: the one that has most to say, else the largest, else the first. */
        private static int first(int[] rank, int[] size) {
            int best = 0;
            for (int i = 1; i < rank.length; i++) {
                if (rank[i] > rank[best] || rank[i] == rank[best] && size[i] > size[best]) {
                    best = i;
                }
            }
            return best;
        }

        private void findLayers() {
            LongSet seen = new LongOpenHashSet();
            long[] cells = parts.keySet().toLongArray();
            Arrays.sort(cells);
            for (long start : cells) {
                BlockState state = blocks.get(start);
                if (!ShipJoints.isSet(state) || !seen.add(start)) {
                    continue;
                }
                Direction.Axis axis = state.getValue(DecouplerBlock.FACING).getAxis();
                Layer layer = new Layer(axis, parts.get(start));
                layers.add(layer);
                LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
                queue.enqueue(start);
                while (!queue.isEmpty()) {
                    long cell = queue.dequeueLong();
                    layer.cells.add(cell);
                    for (Direction way : Direction.values()) {
                        long next = ShipJoints.next(cell, way);
                        BlockState neighbour = blocks.get(next);
                        if (neighbour == null) {
                            continue;
                        }
                        if (way.getAxis() == axis) {
                            if (ShipJoints.joined(blocks.get(cell), way, neighbour) && parts.get(next) != layer.in) {
                                (way.getAxisDirection() == Direction.AxisDirection.POSITIVE ? layer.before
                                        : layer.behind).add(parts.get(next));
                            }
                        } else if (ShipJoints.isSet(neighbour) && neighbour.getValue(DecouplerBlock.FACING).getAxis()
                                == axis && seen.add(next)) {
                            queue.enqueue(next);
                        }
                    }
                }
            }
        }

        /** How far each part is from the one that stays. */
        private void measure() {
            List<List<Layer>> touching = new ArrayList<>();
            for (int i = 0; i < depth.length; i++) {
                touching.add(new ArrayList<>());
            }
            for (Layer layer : layers) {
                layer.all().forEach((int part) -> touching.get(part).add(layer));
            }
            Arrays.fill(depth, NOWHERE);
            Arrays.fill(parent, -1);
            depth[root] = 0;
            IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
            queue.enqueue(root);
            while (!queue.isEmpty()) {
                int from = queue.dequeueInt();
                for (Layer layer : touching.get(from)) {
                    layer.all().forEach((int part) -> {
                        if (depth[part] == NOWHERE) {
                            depth[part] = depth[from] + 1;
                            parent[part] = from;
                            queue.enqueue(part);
                        }
                    });
                }
            }
        }

        /** The sides of each part that is there still where a decoupler holds something, a bit for each. */
        private int[] held() {
            int[] held = new int[depth.length];
            for (Layer layer : layers) {
                if (layer.fired || depth[layer.in] == NOWHERE) {
                    continue;
                }
                int forward = 1 << Direction.get(Direction.AxisDirection.POSITIVE, layer.axis).ordinal();
                int back = 1 << Direction.get(Direction.AxisDirection.NEGATIVE, layer.axis).ordinal();
                held[layer.in] |= (layer.before.isEmpty() ? 0 : forward) | (layer.behind.isEmpty() ? 0 : back);
                layer.before.forEach((int part) -> held[part] |= back);
                layer.behind.forEach((int part) -> held[part] |= forward);
            }
            return held;
        }

        /** What there is of the ship as {@link #measure} has just found it. */
        private Step step() {
            int[] tanksOf = shareTanks();
            for (int part = 0; part < depth.length; part++) {
                if (depth[part] == NOWHERE) {
                    tanksOf[part] = -1;
                }
            }
            return new Step(tanksOf, held());
        }

        /** Fires the layers whose turn is {@code turn}: what they held at that end isn't reached any more. */
        private void fire(int turn) {
            for (Layer layer : layers) {
                if (layer.side != null && layer.turn == turn) {
                    layer.fired = true;
                    if (layer.side.getAxisDirection() == Direction.AxisDirection.POSITIVE) {
                        layer.before = new IntAVLTreeSet();
                    } else {
                        layer.behind = new IntAVLTreeSet();
                    }
                }
            }
            measure();
        }

        private int nearest(IntAVLTreeSet of) {
            int nearest = NOWHERE;
            for (IntIterator i = of.iterator(); i.hasNext();) {
                nearest = Math.min(nearest, depth[i.nextInt()]);
            }
            return nearest;
        }

        ShipStages stages() {
            Map<int[], List<Shot>> order = new TreeMap<>(Comparator.<int[]>comparingInt(key -> -key[0])
                    .thenComparingInt(key -> -key[1]));
            for (Layer layer : layers) {
                int before = nearest(layer.before);
                int behind = nearest(layer.behind);
                int inner = Math.min(depth[layer.in], Math.min(before, behind));
                if (inner == NOWHERE || before == NOWHERE && behind == NOWHERE) {
                    continue; // it holds nothing
                }
                // Where it is itself part of what stays, it lets go of what is farther out.
                boolean cutBefore = depth[layer.in] > inner ? before <= behind
                        : behind == NOWHERE || before != NOWHERE && before > behind;
                Direction side = Direction.get(cutBefore ? Direction.AxisDirection.POSITIVE
                        : Direction.AxisDirection.NEGATIVE, layer.axis);
                boolean drops = false;
                for (int part : layer.all()) {
                    drops |= depth[part] > inner && engines[part];
                }
                List<Shot> stage = order.computeIfAbsent(new int[] {inner, drops ? 1 : 0}, key -> new ArrayList<>());
                layer.cells.forEach(cell -> stage.add(new Shot(cell, side)));
                layer.side = side;
            }
            List<List<Shot>> turns = List.copyOf(order.values());
            for (int turn = 0; turn < turns.size(); turn++) {
                Set<Long> cells = turns.get(turn).stream().map(Shot::cell).collect(Collectors.toSet());
                for (Layer layer : layers) {
                    if (cells.contains(layer.cells.getFirst())) {
                        layer.turn = turn;
                    }
                }
            }
            Step now = step();
            int[] tanksOf = now.tanks;
            Long2IntOpenHashMap numbers = new Long2IntOpenHashMap();
            LongSet waiting = new LongOpenHashSet();
            for (Long2IntMap.Entry entry : parts.long2IntEntrySet()) {
                BlockState state = blocks.get(entry.getLongKey());
                int part = entry.getIntValue();
                boolean thruster = state.getBlock() instanceof ThrusterBlock;
                if (thruster || isTank(state) || state.is(WorldEngineBlocks.gasJets())) {
                    if (tanksOf[part] > 0) {
                        numbers.put(entry.getLongKey(), tanksOf[part]);
                    }
                }
                if (thruster && now.waits(part, state.getValue(ThrusterBlock.FACING))) {
                    waiting.add(entry.getLongKey());
                }
            }
            List<Step> steps = new ArrayList<>(List.of(now));
            for (int turn = 0; turn < Math.min(turns.size(), AHEAD); turn++) {
                fire(turn);
                steps.add(step());
            }
            return new ShipStages(numbers, waiting, turns, parts, steps);
        }

        /** The number of the tanks that each part's own are among, or else, without any, that it draws from. */
        private int[] shareTanks() {
            int[] feeds = new int[depth.length];
            IntAVLTreeSet used = new IntAVLTreeSet();
            for (int part = 0; part < feeds.length; part++) {
                int to = part;
                while (!engines[to] && parent[to] >= 0) {
                    to = parent[to];
                }
                feeds[part] = to;
                if (tanks[part]) {
                    used.add(to);
                }
            }
            IntList numbered = new IntArrayList(used);
            int[] numbers = new int[feeds.length];
            for (int part = 0; part < feeds.length; part++) {
                int number = numbered.indexOf(feeds[part]);
                numbers[part] = number >= 0 ? number : Math.max(numbered.indexOf(nearestFed(part, feeds, used)), 0);
            }
            return numbers;
        }

        /** The part whose tanks {@code part} draws from that has none: the nearest's, by decouplers in between. */
        private int nearestFed(int part, int[] feeds, IntAVLTreeSet used) {
            IntList reached = new IntArrayList(new int[] {part});
            for (int i = 0; i < reached.size(); i++) {
                int from = reached.getInt(i);
                if (used.contains(feeds[from])) {
                    return feeds[from];
                }
                for (Layer layer : layers) {
                    IntAVLTreeSet all = layer.all();
                    if (all.contains(from)) {
                        for (int next : all) {
                            if (!reached.contains(next)) {
                                reached.add(next);
                            }
                        }
                    }
                }
            }
            return -1;
        }
    }

    /**
     * How much {@code state} says that the part of a ship it is in is the ship: a seat most, then a core. The bits of all
     * blocks of a part together say it for the part.
     */
    public static int rank(BlockState state) {
        return state.getBlock() instanceof ControlSeatBlock ? 2 : state.is(WorldEngineBlocks.shipCore()) ? 1 : 0;
    }

    private static boolean isTank(BlockState state) {
        return state.is(WorldEngineBlocks.fuelTank()) || state.is(WorldEngineBlocks.oxidizerTank());
    }
}
