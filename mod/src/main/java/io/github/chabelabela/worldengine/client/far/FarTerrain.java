package io.github.chabelabela.worldengine.client.far;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.ShaderPacks;
import io.github.chabelabela.worldengine.client.Clock;
import io.github.chabelabela.worldengine.client.far.TileTree.Node;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.far.FarPayloads;
import io.github.chabelabela.worldengine.far.FarTile;
import io.github.chabelabela.worldengine.far.TileKey;
import io.github.chabelabela.worldengine.nativebridge.FarColumns;
import io.github.chabelabela.worldengine.nativebridge.NativeFar;
import io.github.chabelabela.worldengine.nativebridge.NativeFar.Surface;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Util;
import org.joml.Vector3d;

/**
 * The ground of the planets beyond Minecraft's chunks, all the way round (M4): keeps the tiles this client needs for
 * where it is ({@link TileTree}), asks the server for those it hasn't got, and makes meshes of them in the background.
 * {@link FarRenderer} draws them. Render thread only.
 */
public final class FarTerrain {
    /** Tiles asked for and not yet there, at most: what a remote server sends in under a second. */
    private static final int MOST_ASKED = 128;
    /** Seconds after which a tile is asked for again. */
    private static final double PATIENCE = 15;
    /** Meshes being made at a time. */
    private static final int MOST_MESHING = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 6);
    /** Bytes of meshes given to the GPU in a frame, if there is more than one. */
    private static final int A_FRAME = 1 << 20;
    /** Seconds in which the height that counts as the ground's follows the ground. */
    private static final double FOLLOW = 0.7;

    /** What a tile is drawn with: its quads, and where it is. */
    record Mesh(GpuBuffer quads, Faces faces) implements AutoCloseable {
        @Override
        public void close() {
            quads.close();
        }
    }

    /** A planet. */
    static final class Planet {
        final TileTree tree;
        /** The height of the ground near the eye, which it is seen from as if it were all that high. */
        double height;
        private final Vector3d lastEye = new Vector3d();
        private double last = Double.NEGATIVE_INFINITY;

        private Planet(TileTree tree) {
            this.tree = tree;
        }

        /** Whether anything of it can be drawn. */
        boolean ready() {
            return !tree.drawn().isEmpty();
        }

        private void look(Vector3d eye, Detail detail, double now) {
            double ground = Math.min(tree.groundNear(eye), eye.length() - tree.planet.radius());
            boolean jumped = now - last > 1 || eye.distance(lastEye) > 500;
            height = jumped ? ground : height + (ground - height) * (1 - Math.exp((last - now) / FOLLOW));
            last = now;
            lastEye.set(eye);
            tree.look(eye, height, detail, now);
        }
    }

    private record Made(Node node, byte[] quads) {
    }

    private static final Map<Integer, Planet> PLANETS = new TreeMap<>();
    private static final BlockLooks LOOKS = new BlockLooks();
    private static final Queue<Made> MADE = new ConcurrentLinkedQueue<>();
    private static Detail detail = new Detail(FarSettings.NORMAL.reach);
    private static int meshing;
    private static boolean filled;
    /** Whether a shaderpack draws the level. */
    private static boolean packed;

    private FarTerrain() {
    }

    /** Registers the payload handlers. Call once, from the client initializer. */
    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(FarPayloads.Tile.TYPE, (payload, context) -> {
            TileKey key = TileKey.unpack(payload.key());
            Planet planet = key == null ? null : PLANETS.get(key.body());
            if (planet != null) {
                planet.tree.put(key, payload.tile());
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(FarPayloads.Changed.TYPE, (payload, context) -> {
            for (long packed : payload.keys()) {
                TileKey key = TileKey.unpack(packed);
                Planet planet = key == null ? null : PLANETS.get(key.body());
                Node node = planet == null ? null : planet.tree.find(key);
                if (node != null) {
                    node.outdated = true;
                }
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, minecraft) -> minecraft.execute(FarTerrain::clear));
    }

    private static void clear() {
        PLANETS.values().forEach(planet -> planet.tree.clear());
        PLANETS.clear();
        LOOKS.clear();
    }

    /** The planet with index {@code body}, or null if nothing is known of it. */
    static Planet planet(int body) {
        return PLANETS.get(body);
    }

    static Detail detail() {
        return detail;
    }

    /** Whether the far terrain of {@code body} can be drawn. */
    public static boolean shows(int body) {
        Planet planet = PLANETS.get(body);
        return planet != null && planet.ready();
    }

    /**
     * Whether the ground goes on beyond Minecraft's chunks where the camera is, and they give way to it. Not to one that
     * is only drawn over a shaderpack's picture.
     */
    public static boolean fills() {
        return filled && !packed;
    }

    /** Whether there is ground to be drawn all around the camera. */
    public static boolean known() {
        return filled;
    }

    /** Tiles of all planets, those that were asked for and those that have to be made into meshes, for tests and F3. */
    public static int[] counts() {
        int all = 0;
        int asked = 0;
        int unmade = 0;
        int drawn = 0;
        for (Planet planet : PLANETS.values()) {
            all += planet.tree.count();
            drawn += planet.tree.drawn().size();
            for (Node node : planet.tree.needed()) {
                asked += node.tile == null || node.outdated || node.asked >= 0 ? 1 : 0;
                unmade += node.mesh == null || node.stale ? 1 : 0;
            }
        }
        return new int[] {all, asked, unmade, drawn};
    }

    /** Works out what to draw of the planets in {@code view}, null for none, and gets what is missing. */
    public static void look(SpaceView view) {
        filled = false;
        OtherHorizons.update(view != null && FarSettings.get() != FarSettings.OFF
                && ClientPlayNetworking.canSend(FarPayloads.Ask.TYPE));
        packed = ShaderPacks.inUse();
        choose(view);
        if (fills()) {
            Minecraft minecraft = Minecraft.getInstance();
            ChunkCover.update(minecraft.level, minecraft.gameRenderer.mainCamera().position(),
                    Clock.seconds());
        } else {
            ChunkCover.off();
        }
    }

    private static void choose(SpaceView view) {
        if (view == null || !ClientPlayNetworking.canSend(FarPayloads.Ask.TYPE)) {
            return;
        }
        FarSettings setting = FarSettings.get();
        if (setting.reach != detail.reach()) {
            PLANETS.values().forEach(planet -> planet.tree.clear());
            PLANETS.clear();
            if (setting == FarSettings.OFF) {
                return;
            }
            detail = new Detail(setting.reach);
        }
        if (LOOKS.refresh()) {
            PLANETS.values().forEach(planet -> planet.tree.restyle());
        }
        upload();
        double now = Clock.seconds();
        List<Node> needed = new ArrayList<>();
        for (SpaceView.Sight sight : view.sights()) {
            Planet planet = PLANETS.computeIfAbsent(sight.body(), body -> new Planet(new TileTree(body,
                    WorldEngineMod.core().far(), FarTerrain::drop)));
            planet.look(sight.eye(), detail, now);
            needed.addAll(planet.tree.needed());
            filled |= sight.own() && planet.ready();
        }
        ask(needed, now);
        mesh(needed);
    }

    private static void drop(Node node) {
        node.dropped = true;
        if (node.mesh != null) {
            RenderSystem.assertOnRenderThread();
            close(node.mesh);
            node.mesh = null;
        }
    }

    private static void close(AutoCloseable mesh) {
        ((Mesh) mesh).close();
    }

    /** What is large in the picture first, and what is out of sight last. */
    private static double importance(Node node) {
        return node.near / node.key.cell() * (node.inSight ? 1 : 4);
    }

    private static void ask(List<Node> needed, double now) {
        List<Node> missing = new ArrayList<>();
        int asked = 0;
        for (Node node : needed) {
            if (node.asked >= 0 && now - node.asked < PATIENCE) {
                asked++;
            } else if (node.tile == null || node.outdated) {
                missing.add(node);
            }
        }
        int room = MOST_ASKED - asked;
        // Not one by one, if there are many.
        if (missing.isEmpty() || room < Math.min(missing.size(), MOST_ASKED / 4)) {
            return;
        }
        missing.sort(Comparator.comparingDouble(FarTerrain::importance));
        long[] keys = new long[Math.min(room, missing.size())];
        for (int i = 0; i < keys.length; i++) {
            Node node = missing.get(i);
            node.asked = now;
            node.outdated = false;
            keys[i] = node.key.pack();
        }
        ClientPlayNetworking.send(new FarPayloads.Ask(keys));
    }

    private static void mesh(List<Node> needed) {
        while (meshing < MOST_MESHING) {
            Node next = null;
            for (Node node : needed) {
                if (node.stale && !node.meshing && node.complete()
                        && (next == null || importance(node) < importance(next))) {
                    next = node;
                }
            }
            if (next == null) {
                return;
            }
            Node node = next;
            node.stale = false;
            node.meshing = true;
            meshing++;
            FarTile own = node.tile;
            BlockLooks.Colors[] colors = colors(own);
            FarTile parent = node.parent == null ? null : node.parent.tile;
            BlockLooks.Colors[] parentColors = parent == null ? null : colors(parent);
            NativeFar far = WorldEngineMod.core().far();
            int level = node.key.level();
            CompletableFuture.supplyAsync(() -> far.quads(level, surface(own, colors, level),
                    parent == null
                    ? pick(own, colors, level, 0, 0, 2)
                    : pick(parent, parentColors, level + 1, (node.key.x() & 1) * FarColumns.TILE / 2,
                            (node.key.z() & 1) * FarColumns.TILE / 2, 1)),
                    Util.backgroundExecutor()).whenComplete((quads, failure) -> {
                        if (failure != null) {
                            WorldEngineMod.LOGGER.error("World Engine could not build far terrain tile {}", node.key,
                                    failure);
                        }
                        MADE.add(new Made(node, quads));
                    });
        }
    }

    private static BlockLooks.Colors[] colors(FarTile tile) {
        return tile.looks().stream().map(LOOKS::of).toArray(BlockLooks.Colors[]::new);
    }

    private static Surface surface(FarTile tile, BlockLooks.Colors[] colors, int level) {
        Surface surface = new Surface(FarColumns.ACROSS);
        for (int i = 0; i < FarTile.COLUMNS; i++) {
            put(surface, i, tile, i, colors, level);
        }
        return surface;
    }

    /**
     * The columns that a finer tile turns into: of a quarter of its parent, and one more on every side; or every other one
     * of its own ({@code step} 2) if it has none, and never turns.
     */
    private static Surface pick(FarTile tile, BlockLooks.Colors[] colors, int level, int x0, int z0, int step) {
        Surface surface = new Surface(NativeFar.PARENT_ACROSS);
        for (int z = 0; z < NativeFar.PARENT_ACROSS; z++) {
            for (int x = 0; x < NativeFar.PARENT_ACROSS; x++) {
                int from = Math.min(z0 + z * step, FarColumns.ACROSS - 1) * FarColumns.ACROSS
                        + Math.min(x0 + x * step, FarColumns.ACROSS - 1);
                put(surface, z * NativeFar.PARENT_ACROSS + x, tile, from, colors, level);
            }
        }
        return surface;
    }

    private static void put(Surface surface, int to, FarTile tile, int from, BlockLooks.Colors[] colors, int level) {
        int top = tile.heights()[from];
        int hollow = tile.hollow()[from] & 0xFF;
        surface.set(to, top, top - (hollow == 0 ? 0 : tile.crown()[from] & 0xFF), top - hollow);
        colors[tile.cells()[from] & 0xFF].paint(surface, to, level, hollow > 0);
    }

    private static void upload() {
        int bytes = 0;
        while (bytes < A_FRAME) {
            Made made = MADE.poll();
            if (made == null) {
                return;
            }
            meshing--;
            Node node = made.node;
            node.meshing = false;
            if (node.dropped || made.quads == null) {
                continue;
            }
            bytes += made.quads.length;
            if (node.mesh != null) {
                close(node.mesh);
            }
            ByteBuffer quads = ByteBuffer.allocateDirect(made.quads.length).order(ByteOrder.nativeOrder());
            quads.put(made.quads).flip();
            node.mesh = new Mesh(RenderSystem.getDevice().createBuffer(() -> "World Engine far tile",
                    GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER, quads), new Faces(made.quads));
        }
    }
}
