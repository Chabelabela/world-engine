package io.github.chabelabela.worldengine.client.far;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.Clock;
import io.github.chabelabela.worldengine.client.GpuTimes;
import io.github.chabelabela.worldengine.client.far.FarTerrain.Mesh;
import io.github.chabelabela.worldengine.client.far.FarTerrain.Planet;
import io.github.chabelabela.worldengine.client.far.TileTree.Node;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.level.Outside;
import io.github.chabelabela.worldengine.planet.LevelShape;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.LightmapRenderState;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.timeline.Timelines;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Draws the far terrain (M4, {@link FarTerrain}): after the sky, before Minecraft's chunks, into the same depth. Render
 * thread only.
 */
public final class FarRenderer {
    /** What a camera must see at least: from home's moon to home's far side, and some more. */
    public static final float DEPTH = 1_000_000;

    private static final BindGroupLayout LAYOUT = BindGroupLayout.builder()
            .withUniform("FarPlanet", UniformType.UNIFORM_BUFFER)
            .withUniform("FarTile", UniformType.UNIFORM_BUFFER)
            .withUniform("FarQuads", UniformType.TEXEL_BUFFER, GpuFormat.RGBA32_UINT)
            .build();
    private static final RenderPipeline.Snippet SNIPPET = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(LAYOUT)
            .withVertexShader(WorldEngineMod.id("core/far_terrain"))
            .withFragmentShader(WorldEngineMod.id("core/far_terrain"))
            .withDepthStencilState(DepthStencilState.DEFAULT)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .buildSnippet();
    private static final RenderPipeline GROUND = RenderPipelines.register(RenderPipeline.builder(SNIPPET)
            .withLocation(WorldEngineMod.id("pipeline/far_terrain"))
            .withColorTargetState(ColorTargetState.DEFAULT)
            .build());
    /**
     * Where some of it is under Minecraft's chunks, or beside them. They may cut trees open, so the insides are drawn
     * too.
     */
    private static final RenderPipeline COVERED = RenderPipelines.register(RenderPipeline.builder(SNIPPET)
            .withLocation(WorldEngineMod.id("pipeline/far_terrain_covered"))
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withShaderDefine("COVERED")
            .withCull(false)
            .build());

    private static final int PLANET_BYTES = 4 * 4 * (7 + ChunkCover.MAP.length / 4);
    private static final int TILE_NUMBERS = Ground.NUMBERS * Ground.POINTS;
    private static final int TILE_BYTES = 4 * TILE_NUMBERS;
    /** Blocks beyond the last chunk until the ground begins to look round. */
    private static final double FLAT_MARGIN = 32;
    /** Metres above the datum from which on the ground looks round everywhere: the chunks are gone by then. */
    private static final double ROUND_FROM = 900;
    private static final double ROUND_TO = 1_150;

    /** So many quads that can't be seen are drawn along with others. */
    private static final int ALONG = 256;

    /** For tests: draws what can't be seen too. The picture must be the same. What is under leaves is left out as ever. */
    public static boolean all;
    /** For tests, that needn't watch while tiles arrive: without a GPU a frame takes long. */
    public static boolean paused;

    private static MappableRingBuffer planets;
    private static MappableRingBuffer lattices;
    /** Where the tiles of this frame lie, {@link #TILE_NUMBERS} for each ({@link Ground#lay}). */
    private static float[] laid = new float[256 * TILE_NUMBERS];
    private static int places;
    private static long frame;
    /** What was drawn last: tiles, quads of them, and in how many draw calls. */
    private static int tiles;
    private static int quads;
    private static int draws;
    private static double millis;

    private FarRenderer() {
    }

    /** Tiles drawn in the last frame, quads of them, and draw calls that took. */
    public static int[] drawn() {
        return new int[] {tiles, quads, draws};
    }

    /** A tile to draw, which of its quads ({@link Faces}), and the how manieth it is in {@link #laid}. */
    private record Drawn(Node node, RenderPipeline pipeline, int faces, int place) {
        Mesh mesh() {
            return (Mesh) node.mesh;
        }
    }

    /** Milliseconds the last frames took here on average, without what the GPU then does. */
    public static double millis() {
        return millis;
    }

    /** Draws all planets in {@code view} as seen from {@code camera}. {@code clear} is how little the weather hides. */
    public static void draw(RenderTarget target, SpaceView view, Vec3 camera, Matrix4fc projection, float clear) {
        long start = System.nanoTime();
        drawAll(target, view, camera, projection, clear);
        millis += ((System.nanoTime() - start) / 1.0E6 - millis) * 0.1;
    }

    private static void drawAll(RenderTarget target, SpaceView view, Vec3 camera, Matrix4fc projection, float clear) {
        tiles = 0;
        quads = 0;
        draws = 0;
        if (view == null || paused) {
            return;
        }
        List<SpaceView.Sight> sights = new ArrayList<>(view.sights());
        sights.removeIf(sight -> !FarTerrain.shows(sight.body()));
        if (sights.isEmpty()) {
            return;
        }
        sights.sort(Comparator.comparingDouble((SpaceView.Sight sight) -> sight.eye().length()).reversed());
        Matrix4f modelView = RenderSystem.getModelViewMatrixCopy();
        FrustumIntersection frustum = new FrustumIntersection(projection.mul(modelView, new Matrix4f()));
        frame++;
        places = 0;
        List<List<Drawn>> drawn = new ArrayList<>();
        int most = 1;
        for (SpaceView.Sight sight : sights) {
            List<Drawn> here = toDraw(view, sight, camera, frustum);
            drawn.add(here);
            for (Drawn one : here) {
                most = Math.max(most, one.mesh().faces().count());
            }
            tiles += here.size();
        }
        int planetStep = aligned(PLANET_BYTES);
        planets = next(planets, "World Engine planets", planetStep * sights.size());
        try (GpuBufferSlice.MappedView bytes = planets.currentBuffer().map(false, true)) {
            for (int i = 0; i < sights.size(); i++) {
                write(bytes.data().slice(i * planetStep, PLANET_BYTES).order(ByteOrder.nativeOrder()), view,
                        sights.get(i), camera, clear);
            }
        }
        int tileStep = aligned(TILE_BYTES);
        lattices = next(lattices, "World Engine far tiles' places", tileStep * Math.max(places, 1));
        try (GpuBufferSlice.MappedView bytes = lattices.currentBuffer().map(false, true)) {
            FloatBuffer numbers = bytes.data().order(ByteOrder.nativeOrder()).asFloatBuffer();
            for (int i = 0; i < places; i++) {
                numbers.put(i * tileStep / 4, laid, i * TILE_NUMBERS, TILE_NUMBERS);
            }
        }

        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indexBuffer = indices.getBuffer(6 * most);
        GpuBufferSlice transforms = RenderSystem.getDynamicUniforms().writeTransform(modelView);
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "World Engine far terrain", target.getColorTextureView(), Optional.empty(),
                target.getDepthTextureView(), OptionalDouble.empty())) {
            GpuTimes.begin(pass, GpuTimes.Part.GROUND);
            for (int i = 0; i < sights.size(); i++) {
                RenderPipeline last = null;
                for (Drawn one : drawn.get(i)) {
                    if (one.pipeline != last) {
                        last = one.pipeline;
                        pass.setPipeline(RenderSystem.getCompiledPipeline(last));
                        RenderSystem.bindDefaultUniforms(pass);
                        pass.setUniform("DynamicTransforms", transforms);
                        pass.setUniform("FarPlanet", planets.currentBuffer().slice(i * planetStep, PLANET_BYTES));
                        pass.setVertexBuffer(0, null);
                        pass.setIndexBuffer(indexBuffer, indices.type());
                    }
                    pass.setUniform("FarTile", lattices.currentBuffer().slice(one.place * tileStep, TILE_BYTES));
                    pass.setUniform("FarQuads", one.mesh().quads());
                    draw(pass, one.mesh().faces(), one.faces);
                }
            }
            GpuTimes.end(pass, GpuTimes.Part.GROUND);
        }
    }

    private static int aligned(int bytes) {
        int step = RenderSystem.getDevice().getDeviceInfo().limits().minUniformOffsetAlignment();
        return Math.ceilDiv(bytes, step) * step;
    }

    /** A buffer for this frame: the next of {@code before}'s, or of a larger one if they are too small. */
    private static MappableRingBuffer next(MappableRingBuffer before, String name, int bytes) {
        if (before != null && before.size() >= bytes) {
            before.rotate();
            return before;
        }
        if (before != null) {
            before.close();
        }
        return new MappableRingBuffer(() -> name, GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, bytes + bytes / 2);
    }

    /**
     * Draws the quads that face some ways, those that follow each other at once, and with them a few that needn't be: they
     * are seen from behind, and take less time than another call.
     */
    private static void draw(RenderPass pass, Faces faces, int seen) {
        int from = -1;
        int to = -1;
        for (int i = 0; i < Faces.WAYS; i++) {
            if ((seen >> i & 1) == 0 || faces.start(i) == faces.end(i)) {
                continue;
            }
            if (from >= 0 && faces.start(i) - to > ALONG) {
                draw(pass, from, to);
                from = -1;
            }
            from = from < 0 ? faces.start(i) : from;
            to = faces.end(i);
        }
        if (from >= 0) {
            draw(pass, from, to);
        }
    }

    private static void draw(RenderPass pass, int from, int to) {
        pass.drawIndexed(6 * (to - from), 1, 6 * from, 0, 0);
        draws++;
        quads += to - from;
    }

    /** What of a planet is in the picture, the nearest first. */
    private static List<Drawn> toDraw(SpaceView view, SpaceView.Sight sight, Vec3 camera, FrustumIntersection frustum) {
        Planet planet = FarTerrain.planet(sight.body());
        double radius = planet.tree.planet.radius();
        Charts charts = sight.own() && view.share() < 1 ? Charts.at(planet.tree.planet, camera) : Charts.NONE;
        double roundness = charts == Charts.NONE ? 1 : roundness(camera);
        Ground ground = new Ground(sight.eye(), sight.toLevel(), radius, planet.height, FarTerrain.detail(), charts,
                camera.y - LevelShape.SEA_LEVEL, roundness, flatTo(), frame);
        double now = Clock.seconds();
        List<Drawn> drawn = new ArrayList<>();
        Vector3d at = new Vector3d();
        for (Node node : planet.tree.drawn()) {
            if (!node.inSight && !all || ((Mesh) node.mesh).faces().count() == 0) {
                continue;
            }
            // Roughly first: laid out flat near the camera, it isn't quite where it is on the sphere.
            double reach = 2 * Math.sin(node.reach / 2) * (radius + node.highest) + node.highest - node.lowest + 2;
            reach += roundness < 1 ? 0.35 * Math.min(node.near + reach, 1_500) : 0;
            sight.toLevel().transform(at.set(node.middle).mul(radius + (node.lowest + node.highest) / 2.0)
                    .sub(sight.eye()));
            if (!all && !frustum.testSphere((float) at.x, (float) at.y, (float) at.z, (float) reach)) {
                continue;
            }
            int covered = charts.covered(node.key, camera);
            if (covered == 2) {
                continue;
            }
            if (laid.length < (places + 1) * TILE_NUMBERS) {
                laid = Arrays.copyOf(laid, 2 * laid.length);
            }
            boolean bent = ground.lay(node, node.folded(now), laid, places * TILE_NUMBERS);
            if (!all && !seen(node, places * TILE_NUMBERS, frustum)) {
                continue;
            }
            int seen = Faces.seen(laid, places * TILE_NUMBERS, node.highest + more(node));
            drawn.add(new Drawn(node, covered == 1 ? COVERED : GROUND, covered == 1
                    ? Faces.ALL & ~Faces.BELOW | seen
                    : all ? Faces.OUTSIDE & ~Faces.BELOW | seen : bent ? Faces.OUTSIDE : seen, places));
            places++;
        }
        drawn.sort(Comparator.comparing((Drawn one) -> one.pipeline == COVERED ? 0 : 1)
                .thenComparingDouble(one -> one.node.near));
        return drawn;
    }

    /** Metres that a tile can be higher or lower on its way to the coarser tile's shape. */
    private static float more(Node node) {
        return 2 * node.key.cell() + 8;
    }

    /** Whether any of a tile that lies as {@link #laid} has it from {@code from} on is in the picture. */
    private static boolean seen(Node node, int from, FrustumIntersection frustum) {
        float more = more(node);
        float low = node.lowest - more;
        float high = node.highest + more;
        float[] box = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE,
            -Float.MAX_VALUE};
        for (int k = 0; k < Ground.POINTS; k++) {
            for (int axis = 0; axis < 3; axis++) {
                float datum = laid[from + 4 * k + axis];
                float up = laid[from + 4 * (Ground.POINTS + k) + axis];
                box[axis] = Math.min(box[axis], datum + Math.min(up * low, up * high));
                box[3 + axis] = Math.max(box[3 + axis], datum + Math.max(up * low, up * high));
            }
        }
        return frustum.testAab(box[0], box[1], box[2], box[3], box[4], box[5]);
    }

    /** How round the ground looks at least, however near. */
    private static double roundness(Vec3 camera) {
        return Ground.smooth((camera.y - LevelShape.SEA_LEVEL - ROUND_FROM) / (ROUND_TO - ROUND_FROM));
    }

    /** Metres from the camera to where the ground begins to look round, near the ground: beyond the last chunk. */
    private static double flatTo() {
        return Minecraft.getInstance().options.getEffectiveRenderDistance() * 16 + FLAT_MARGIN;
    }

    private static void write(ByteBuffer bytes, SpaceView view, SpaceView.Sight sight, Vec3 camera, float clear) {
        Std140Builder builder = Std140Builder.intoBuffer(bytes);
        Vector3d sun = sight.toLevel().transform(new Vector3d(sight.sun()));
        builder.putVec4((float) sun.x, (float) sun.y, (float) sun.z, sight.own() ? (float) view.share() : 1);
        Vector3d pole = sight.toLevel().transform(new Vector3d(0, 1, 0));
        builder.putVec4((float) pole.x, (float) pole.y, (float) pole.z, 0);
        light(builder, sight);
        LightmapRenderState light = lightmap();
        builder.putVec4(light.darknessEffectScale, light.bossOverlayWorldDarkening, sight.own() ? 1 : clear, 0);
        builder.putVec4((float) (camera.x - 16.0 * ChunkCover.fromX), (float) (camera.z - 16.0 * ChunkCover.fromZ),
                (float) ChunkCover.outPerBlock, (float) ChunkCover.high);
        for (int i = 0; i < ChunkCover.MAP.length; i += 4) {
            builder.putIVec4(ChunkCover.MAP[i], ChunkCover.MAP[i + 1], ChunkCover.MAP[i + 2], ChunkCover.MAP[i + 3]);
        }
    }

    private static LightmapRenderState lightmap() {
        return Minecraft.getInstance().gameRenderer.gameRenderState().lightmapRenderState;
    }

    /**
     * The light that Minecraft has for blocks in the open, by day and by night. It knows what it is here and now, for
     * all blocks alike; it is day or night elsewhere.
     */
    private static void light(Std140Builder builder, SpaceView.Sight sight) {
        Vector3d eye = sight.eye();
        LightmapRenderState light = lightmap();
        Vector3f ambient = new Vector3f(light.nightVisionColor).mul(light.nightVisionEffectIntensity)
                .max(light.ambientColor);
        builder.putVec4(ambient.x, ambient.y, ambient.z, light.brightness);
        double hour = Math.acos(Math.clamp(eye.dot(sight.sun().x, sight.sun().y, sight.sun().z)
                / Math.max(Math.hypot(eye.x, eye.z), 1), -1, 1)) / (2 * Math.PI);
        float night = (float) Outside.nightAt(hour);
        float usual = 1 + (Timelines.NIGHT_SKY_LIGHT_FACTOR - 1) * night;
        float weather = Math.clamp(light.skyFactor / usual, 0, 1.5F);
        Vector3fc nightColor = ARGB.vector3fFromRGB24(Timelines.NIGHT_SKY_LIGHT_COLOR);
        builder.putVec4(weather, Timelines.NIGHT_SKY_LIGHT_FACTOR, 0, 0);
        builder.putVec4(nightColor.x(), nightColor.y(), nightColor.z(), 0);
    }
}
