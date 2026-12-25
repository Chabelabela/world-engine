package io.github.chabelabela.worldengine.client.far;

import io.github.chabelabela.worldengine.far.FarTile;
import io.github.chabelabela.worldengine.far.TileKey;
import io.github.chabelabela.worldengine.nativebridge.NativeFar;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.joml.Vector3d;

/**
 * The tiles of one planet that this client has or would like to have (M4), and which of them to draw: coarse ones far
 * away and fine ones near ({@link Detail}). A tile is only divided once all its quarters can be drawn, so there is never
 * a hole. Knows nothing of drawing. Render thread only.
 */
final class TileTree {
    /** Lattice points along a tile's edge at which the planet's roundness is worked out: one every 16 cells. */
    static final int LATTICE = 5;
    /** Quarters are asked for before they are needed: from this many times as far away. */
    private static final double AHEAD = 1.15;
    /** Seconds until tiles nobody needs are forgotten. */
    private static final double KEEP = 30;
    /** Seconds in which quarters that came late unfold out of the tile they replace. */
    static final double UNFOLD = 1;

    /** A tile. */
    static final class Node {
        final TileKey key;
        /** Null at the top of a face. */
        final Node parent;
        /** Unit vectors from the planet's middle, along its axes, to the lattice points, row by row. */
        final double[] directions;
        final Vector3d middle;
        /** The angle between its middle and its farthest corner, seen from the planet's. */
        final double reach;
        private Node[] children;

        /** What it looks like, null until the server has sent it. */
        FarTile tile;
        int lowest;
        int highest;
        /** What it is drawn with, null until it is ready. */
        AutoCloseable mesh;
        /** True while a mesh is being made. */
        boolean meshing;
        /** True if {@link #tile} or its parent's has changed since the last mesh was started. */
        boolean stale = true;
        /** True once the server has said that {@link #tile} has changed. */
        boolean outdated;
        /** True once it has been forgotten. */
        boolean dropped;
        /** When it was last asked for, or negative if it isn't being waited for. */
        double asked = -1;

        /** Metres from the eye to its nearest point, at the last look. */
        double near;
        /** Whether anything of it can be above the horizon, at the last look. */
        boolean inSight;
        /** Whether that may soon be so. */
        private boolean soonInSight;
        private double needed;
        /** When it was last drawn as a whole, and when at all. */
        private double whole = Double.NEGATIVE_INFINITY;
        private double shown = Double.NEGATIVE_INFINITY;
        private double unfolding = Double.NEGATIVE_INFINITY;

        /** Where its lattice points are drawn, and in which frame ({@link Ground}). */
        double[] laid;
        long laidIn;
        boolean bent;

        private Node(NativeFar far, PlanetSpec planet, TileKey key, Node parent) {
            this.key = key;
            this.parent = parent;
            double[] points = new double[2 * LATTICE * LATTICE];
            double step = key.across() / (LATTICE - 1.0);
            for (int i = 0; i < LATTICE * LATTICE; i++) {
                points[2 * i] = (double) key.x() * key.across() + step * (i % LATTICE);
                points[2 * i + 1] = (double) key.z() * key.across() + step * (i / LATTICE);
            }
            directions = far.directions(planet.cells(), key.face().id(), points);
            middle = direction(directions, LATTICE * LATTICE / 2);
            double widest = 0;
            for (int corner : new int[] {0, LATTICE - 1, LATTICE * (LATTICE - 1), LATTICE * LATTICE - 1}) {
                widest = Math.max(widest, middle.angle(direction(directions, corner)));
            }
            reach = widest;
        }

        private static Vector3d direction(double[] directions, int i) {
            return new Vector3d(directions[3 * i], directions[3 * i + 1], directions[3 * i + 2]);
        }

        /** How far it still is from having unfolded, 1 to 0, at {@code now}. */
        float folded(double now) {
            return (float) Math.clamp(1 - (now - unfolding) / UNFOLD, 0, 1);
        }

        /** Whether it can be made into a mesh: its colours turn into those of the coarser tile. */
        boolean complete() {
            return tile != null && (parent == null || parent.tile != null);
        }
    }

    /**
     * What a coarser tile has at the {@code k}th lattice point of its quarter {@code key}: it is flat between its own.
     * {@code numbers} has {@code stride} numbers for each of these; this is about the {@code i}th.
     */
    static double onParent(double[] numbers, int stride, int i, TileKey key, int k) {
        // In halves of its steps. Between two or four of its points, or on one.
        int x = (key.x() & 1) * (LATTICE - 1) + k % LATTICE;
        int z = (key.z() & 1) * (LATTICE - 1) + k / LATTICE;
        int north = z / 2 * LATTICE;
        int south = (z + 1) / 2 * LATTICE;
        int west = x / 2;
        int east = (x + 1) / 2;
        return (numbers[stride * (north + west) + i] + numbers[stride * (north + east) + i]
                + numbers[stride * (south + west) + i] + numbers[stride * (south + east) + i]) / 4;
    }

    final int body;
    final PlanetSpec planet;
    private final NativeFar far;
    private final Consumer<Node> dropped;
    private final Node[] tops = new Node[PlanetFace.values().length];
    private final List<Node> drawn = new ArrayList<>();
    private final List<Node> needed = new ArrayList<>();
    private int count;

    // What the last look was for.
    private final Vector3d eye = new Vector3d();
    private double height;
    private Detail detail;
    private double now;
    private double lowest;

    /** {@code dropped} is told of every tile forgotten. */
    TileTree(int body, NativeFar far, Consumer<Node> dropped) {
        this.body = body;
        this.planet = Planets.ALL.get(body);
        this.far = far;
        this.dropped = dropped;
        for (PlanetFace face : PlanetFace.values()) {
            tops[face.id()] = node(new TileKey(body, face, TileKey.top(planet), 0, 0), null);
        }
    }

    private Node node(TileKey key, Node parent) {
        count++;
        return new Node(far, planet, key, parent);
    }

    /** Tiles it has, or waits for. */
    int count() {
        return count;
    }

    /** What to draw, after {@link #look}. */
    List<Node> drawn() {
        return drawn;
    }

    /** All tiles worth having, after {@link #look}: those to draw, what they are part of, and those needed soon. */
    List<Node> needed() {
        return needed;
    }

    /**
     * Works out what to draw for an eye {@code eye} metres from the planet's middle, along its axes. {@code height} is
     * how many metres above the datum the ground near the eye is, and {@code now} the time in seconds.
     */
    void look(Vector3d eye, double height, Detail detail, double now) {
        this.eye.set(eye);
        this.height = height;
        this.detail = detail;
        this.now = now;
        lowest = 0;
        for (Node top : tops) {
            // A face's own tile knows only some of its columns: there may be lower ones, but not below a sea.
            lowest = Math.min(lowest, top.tile == null || top.lowest >= 0 ? 0 : top.lowest - 100);
        }
        drawn.clear();
        needed.clear();
        for (Node top : tops) {
            see(top);
            visit(top, true);
        }
    }

    private void see(Node node) {
        double away = eye.length();
        double apart = Math.max(0, eye.angle(node.middle) - node.reach);
        double ground = planet.radius() + height;
        node.near = Math.sqrt(Math.max(0, away * away + ground * ground - 2 * away * ground * Math.cos(apart)));
        double low = planet.radius() + lowest;
        double top = planet.radius() + (node.tile == null ? 0 : node.highest);
        double horizon = Math.acos(Math.min(1, low / away)) + Math.acos(Math.min(1, low / top));
        node.inSight = apart <= horizon;
        node.soonInSight = apart <= AHEAD * horizon + 0.02;
        node.needed = now;
        needed.add(node);
    }

    /** Draws {@code node}, or what it is divided into; only {@code draw}s if its parent isn't. */
    private void visit(Node node, boolean draw) {
        int level = node.key.level();
        // What is well below the horizon needn't fit its neighbours: they are below it too where they meet.
        double range = level == 0 || !node.soonInSight ? 0 : detail.range(level - 1);
        if (node.near >= AHEAD * range) {
            if (node.children != null && now - node.children[0].needed > KEEP) {
                forgetChildren(node);
            }
            if (draw && node.mesh != null) {
                node.whole = now;
                drawn.add(node);
            }
            return;
        }
        if (node.children == null) {
            node.children = new Node[4];
            for (int i = 0; i < 4; i++) {
                node.children[i] = node(node.key.child(i), node);
            }
        }
        boolean ready = true;
        for (Node child : node.children) {
            see(child);
            ready &= child.mesh != null;
        }
        boolean divide = draw && ready && node.near < range;
        if (draw && !divide && node.mesh != null) {
            node.whole = now;
            drawn.add(node);
        }
        // Late if the tile was there in its stead while it should have been divided.
        boolean late = divide && now - node.whole < UNFOLD && node.near < 0.9 * range
                && node.children[0].shown < node.whole;
        for (Node child : node.children) {
            if (late) {
                child.unfolding = now;
            }
            if (divide) {
                child.shown = now;
            }
            visit(child, divide);
        }
    }

    private void forgetChildren(Node node) {
        for (Node child : node.children) {
            if (child.children != null) {
                forgetChildren(child);
            }
            count--;
            dropped.accept(child);
        }
        node.children = null;
    }

    /** Forgets everything. */
    void clear() {
        for (Node top : tops) {
            if (top.children != null) {
                forgetChildren(top);
            }
            dropped.accept(top);
        }
    }

    /** The tile called {@code key}, or null if nobody needs it. */
    Node find(TileKey key) {
        Node node = tops[key.face().id()];
        while (node != null && node.key.level() > key.level()) {
            if (node.children == null) {
                return null;
            }
            int below = node.key.level() - 1 - key.level();
            node = node.children[(key.x() >> below & 1) + 2 * (key.z() >> below & 1)];
        }
        return node;
    }

    /** Takes what a tile looks like, now or since it has changed. */
    void put(TileKey key, FarTile tile) {
        Node node = find(key);
        if (node == null) {
            return;
        }
        node.tile = tile;
        node.asked = -1;
        node.stale = true;
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        for (short at : tile.heights()) {
            low = Math.min(low, at);
            high = Math.max(high, at);
        }
        node.lowest = low;
        node.highest = high;
        if (node.children != null) {
            for (Node child : node.children) {
                child.stale = true; // it turns into this one
            }
        }
    }

    /** Makes all meshes anew, as what tiles look like is different now. */
    void restyle() {
        for (Node top : tops) {
            restyle(top);
        }
    }

    private static void restyle(Node node) {
        node.stale = true;
        if (node.children != null) {
            for (Node child : node.children) {
                restyle(child);
            }
        }
    }

    /**
     * The height above the datum, in metres, of the highest ground within about 500 m of {@code eye}, as far as is
     * known.
     */
    double groundNear(Vector3d eye) {
        Node best = null;
        for (Node top : tops) {
            Node under = under(top, eye);
            if (under != null && (best == null || under.key.level() < best.key.level())) {
                best = under;
            }
        }
        return best == null ? 0 : best.highest;
    }

    private static final int A_KILOMETRE = 4;

    private Node under(Node node, Vector3d eye) {
        if (node.tile == null || eye.angle(node.middle) > node.reach) {
            return null;
        }
        Node best = node;
        if (node.children != null && node.key.level() > A_KILOMETRE) {
            double nearest = Double.MAX_VALUE;
            for (Node child : node.children) {
                double apart = eye.angle(child.middle);
                if (child.tile != null && apart < nearest) {
                    Node under = under(child, eye);
                    if (under != null) {
                        nearest = apart;
                        best = under;
                    }
                }
            }
        }
        return best;
    }
}
