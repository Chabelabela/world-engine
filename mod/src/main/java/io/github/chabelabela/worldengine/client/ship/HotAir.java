package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * How the air looks that a ship flies through too fast (M5d): it glows before the ship and trails behind it, and the ship's
 * skin glows where it is hot. Only for the eye: the server says how hot all is, and which way the ship goes.
 */
final class HotAir {
    /** Skin glows from here on, in kelvin, and is as bright as it gets here. */
    private static final float DULL = 780;
    private static final float BRIGHT = 2200;
    /** Of the way to what the server says, it goes this much each tick. */
    private static final float SMOOTH = 0.25F;
    /** The faces that meet the air are found again once it comes from so far elsewhere (a cosine), if so many ticks passed. */
    private static final double TURNED = 0.985;
    private static final int LOOK_AGAIN = 10;
    /** How far before a face something can be and still shelter it, in blocks. */
    private static final int SHELTERS = 24;
    /** Only faces that meet the air this squarely count (a cosine). */
    private static final double MEETS = 0.2;
    private static final int MOST_FACES = 3000;
    /** Glowing air before the ship: so far from its faces, in blocks, and how brightly. */
    private static final float[] BEFORE = {0.12F, 0.35F, 0.7F, 1.2F};
    private static final int[] BEFORE_ALPHA = {90, 60, 36, 18};
    /** Behind it: how long each layer is, as a share, how it widens, and its colour. */
    private static final float[] TRAILS = {0.3F, 0.65F, 1};
    private static final float[] WIDENS = {0.05F, 0.12F, 0.2F};
    private static final int[] TRAIL_COLOUR = {0xFFD9A0, 0xFF8A4A, 0xF0506A};
    private static final int[] TRAIL_ALPHA = {150, 90, 60};

    /** One face, or a part of one: its four corners against the clock, seen from outside, and how squarely it meets the air. */
    private record Face(float[] corners, float nx, float ny, float nz, float meets) {
    }

    /** An edge of the ship that air flows off: from one end to the other, and the way out from there. */
    private record Edge(float ax, float ay, float az, float bx, float by, float bz, float ox, float oy, float oz) {
    }

    /** What meets air that the ship flies through along {@code way}. */
    private record Front(Vec3 way, List<Face> faces, List<Edge> edges) {
    }

    private ShipPayloads.Slipstream told;
    private Vec3 way = Vec3.ZERO;
    private Vec3 wayBefore = Vec3.ZERO;
    private float glow;
    private float glowBefore;
    private float hot;
    private float hotBefore;
    private Front front;
    private CompletableFuture<Front> looking;
    private int looked;
    private boolean changed;

    void tell(ShipPayloads.Slipstream now) {
        told = now;
    }

    /** The ship has other blocks now. */
    void reshape() {
        changed = true;
    }

    /** Goes on as that of {@code whole}, which the ship was a part of. */
    void partFrom(HotAir whole) {
        way = whole.way;
        wayBefore = whole.wayBefore;
        glow = whole.glow;
        glowBefore = whole.glowBefore;
        hot = whole.hot;
        hotBefore = whole.hotBefore;
    }

    /** The way the ship flies through the air, along its own axes, as a unit vector; zero while that doesn't show. */
    Vec3 way(float partialTick) {
        Vec3 now = wayBefore.lerp(way, partialTick);
        return now.lengthSqr() < 1e-6 ? Vec3.ZERO : now.normalize();
    }

    /** How fast it does, in m/s, as far as that shows. */
    int speed() {
        return told == null ? 0 : told.speed();
    }

    /** How brightly the air glows, 0 to 1. */
    float glow() {
        return glow;
    }

    /** What the server last said, or null. */
    ShipPayloads.Slipstream told() {
        return told;
    }

    void tick(ClientShip ship) {
        wayBefore = way;
        glowBefore = glow;
        hotBefore = hot;
        if (told == null) {
            return;
        }
        Vec3 to = new Vec3(told.way().getX(), told.way().getY(), told.way().getZ());
        if (to.lengthSqr() > 0) {
            way = way == Vec3.ZERO ? to.normalize() : way.lerp(to.normalize(), SMOOTH);
        }
        glow += SMOOTH * (told.glow() / 255F - glow);
        hot += SMOOTH * (10 * told.hottest() - hot);
        looked++;
        if (looking != null && looking.isDone()) {
            front = looking.isCompletedExceptionally() ? front : looking.join();
            looking = null;
        }
        if (glow < 0.004F && hot < DULL) {
            glow = told.glow() == 0 ? 0 : glow;
            front = null;
            return;
        }
        Vec3 now = way(1);
        if (now == Vec3.ZERO || looking != null || front != null && (looked < LOOK_AGAIN
                || !changed && front.way.dot(now) > TURNED)) {
            return;
        }
        looked = 0;
        changed = false;
        Long2ObjectMap<BlockState[]> sections = ship.sections();
        looking = CompletableFuture.supplyAsync(() -> look(sections, now), Util.backgroundExecutor());
    }

    // ------------------------------------------------------------------------------------------------ what meets the air

    /** Finds what meets the air of the ship made of {@code sections} as it flies along {@code way}. */
    private static Front look(Long2ObjectMap<BlockState[]> sections, Vec3 way) {
        List<Face> faces = new ArrayList<>();
        List<Edge> edges = new ArrayList<>();
        // The cells with a face to each side that meets the air.
        List<Long2ObjectMap<Boolean>> fronts = new ArrayList<>();
        for (Direction side : Direction.values()) {
            Long2ObjectMap<Boolean> those = new Long2ObjectOpenHashMap<>();
            fronts.add(those);
            double meets = side.getStepX() * way.x + side.getStepY() * way.y + side.getStepZ() * way.z;
            if (meets < MEETS) {
                continue;
            }
            for (Long2ObjectMap.Entry<BlockState[]> section : sections.long2ObjectEntrySet()) {
                int ox = ShipCells.x(section.getLongKey()) << 4;
                int oy = ShipCells.y(section.getLongKey()) << 4;
                int oz = ShipCells.z(section.getLongKey()) << 4;
                BlockState[] states = section.getValue();
                for (int i = 0; i < states.length; i++) {
                    if (!solid(states[i])) {
                        continue;
                    }
                    int x = ox + (i & 15);
                    int y = oy + (i >> 8);
                    int z = oz + (i >> 4 & 15);
                    if (!open(sections, x, y, z, side, way)) {
                        continue;
                    }
                    those.put(ShipCells.pack(x, y, z), Boolean.TRUE);
                    if (faces.size() < MOST_FACES) {
                        for (AABB box : MovingParts.fixed(states[i]) == null ? List.<AABB>of()
                                : states[i].getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs()) {
                            faces.add(face(box.move(x, y, z), side, (float) meets));
                        }
                    }
                }
            }
        }
        for (Direction side : Direction.values()) {
            for (long cell : fronts.get(side.ordinal()).keySet()) {
                int x = ShipCells.x(cell);
                int y = ShipCells.y(cell);
                int z = ShipCells.z(cell);
                for (Direction out : Direction.values()) {
                    if (out.getAxis() == side.getAxis()) {
                        continue;
                    }
                    int nx = x + out.getStepX();
                    int ny = y + out.getStepY();
                    int nz = z + out.getStepZ();
                    if (!solid(at(sections, nx, ny, nz)) && !solid(at(sections, nx + side.getStepX(), ny + side.getStepY(),
                            nz + side.getStepZ())) && !fronts.get(out.ordinal()).containsKey(cell)) {
                        edges.add(edge(x, y, z, side, out));
                    }
                }
            }
        }
        return new Front(way, faces, edges);
    }

    private static boolean solid(BlockState state) {
        return !state.isAir() && !state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
    }

    private static BlockState at(Long2ObjectMap<BlockState[]> sections, int x, int y, int z) {
        BlockState[] section = sections.get(ShipCells.sectionOf(x, y, z));
        return section == null ? net.minecraft.world.level.block.Blocks.AIR.defaultBlockState()
                : section[ShipCells.indexIn(x, y, z)];
    }

    /** Whether nothing is before the face of cell (x, y, z) to {@code side} that keeps off air coming from {@code way}. */
    private static boolean open(Long2ObjectMap<BlockState[]> sections, int x, int y, int z, Direction side, Vec3 way) {
        double px = x + 0.5 + 0.55 * side.getStepX();
        double py = y + 0.5 + 0.55 * side.getStepY();
        double pz = z + 0.5 + 0.55 * side.getStepZ();
        for (int i = 0; i < SHELTERS; i++) {
            if (solid(at(sections, Mth.floor(px + i * way.x), Mth.floor(py + i * way.y), Mth.floor(pz + i * way.z)))) {
                return false;
            }
        }
        return true;
    }

    private static Face face(AABB box, Direction side, float meets) {
        double[] low = {box.minX, box.minY, box.minZ};
        double[] high = {box.maxX, box.maxY, box.maxZ};
        int axis = side.getAxis().ordinal();
        int u = (axis + 1) % 3;
        int v = (axis + 2) % 3;
        boolean up = side.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        float[] corners = new float[12];
        for (int i = 0; i < 4; i++) {
            int corner = up ? i : 3 - i;
            corners[3 * i + axis] = (float) (up ? high[axis] : low[axis]);
            corners[3 * i + u] = (float) (corner == 1 || corner == 2 ? high[u] : low[u]);
            corners[3 * i + v] = (float) (corner >= 2 ? high[v] : low[v]);
        }
        return new Face(corners, side.getStepX(), side.getStepY(), side.getStepZ(), meets);
    }

    /** The edge of block (x, y, z) between its faces to {@code side} and {@code out}. */
    private static Edge edge(int x, int y, int z, Direction side, Direction out) {
        Vec3 middle = new Vec3(x + 0.5, y + 0.5, z + 0.5).add(Vec3.atLowerCornerOf(side.getUnitVec3i()).scale(0.5))
                .add(Vec3.atLowerCornerOf(out.getUnitVec3i()).scale(0.5));
        Vec3 along = Vec3.atLowerCornerOf(side.getUnitVec3i()).cross(Vec3.atLowerCornerOf(out.getUnitVec3i())).scale(0.5);
        return new Edge((float) (middle.x - along.x), (float) (middle.y - along.y), (float) (middle.z - along.z),
                (float) (middle.x + along.x), (float) (middle.y + along.y), (float) (middle.z + along.z),
                out.getStepX(), out.getStepY(), out.getStepZ());
    }

    // ------------------------------------------------------------------------------------------------ drawing

    /** How skin of {@code kelvin} glows: its colour, and in the highest byte how brightly. */
    static int glowOf(float kelvin) {
        float t = Mth.clamp((kelvin - DULL) / (BRIGHT - DULL), 0, 1);
        int red = (int) (255 * Math.min(1, 0.55F + 1.6F * t));
        int green = (int) (255 * Mth.clamp(1.15F * t - 0.02F, 0.06F, 0.93F));
        int blue = (int) (255 * Mth.clamp(1.3F * t - 0.5F, 0.02F, 0.8F));
        return (int) (235 * Math.min(1, 1.8F * t)) << 24 | red << 16 | green << 8 | blue;
    }

    /** Submits the glow of {@code ship}, whose frame {@code matrix} takes to where the camera sees it. */
    static void submit(ClientShip ship, Matrix4f matrix, float partialTick, SubmitNodeCollector collector) {
        HotAir air = ship.air;
        Front front = air.front;
        if (front == null || front.faces.isEmpty()) {
            return;
        }
        float glow = Mth.lerp(partialTick, air.glowBefore, air.glow);
        float hot = Mth.lerp(partialTick, air.hotBefore, air.hot);
        Vec3 way = air.way(partialTick);
        ClientLevel level = net.minecraft.client.Minecraft.getInstance().level;
        float time = level == null ? 0 : (level.getGameTime() % 24000) + partialTick;
        PoseStack poses = new PoseStack();
        poses.mulPose(matrix);
        collector.submitCustomGeometry(poses, Plumes.FLAME, (pose, buffer) -> {
            for (Face face : front.faces) {
                // Skin gets as hot as the fourth root of the heat that it is given.
                int skin = glowOf(hot * (float) Math.sqrt(Math.sqrt(0.1F + 0.9F * face.meets)));
                if (skin >>> 24 > 2) {
                    draw(pose, buffer, face, 0.015F, Vec3.ZERO, skin);
                }
                for (int i = 0; i < BEFORE.length; i++) {
                    int alpha = (int) (BEFORE_ALPHA[i] * glow * face.meets * flicker(time, face.corners, i));
                    if (alpha > 1) {
                        draw(pose, buffer, face, 0.03F, way.scale(BEFORE[i] * (0.6 + 0.4 * glow)),
                                alpha << 24 | (i < 2 ? 0xFFC890 : 0xFF7A48));
                    }
                }
            }
            trails(pose, buffer, front, way, glow, time);
        });
    }

    private static float flicker(float time, float[] at, int layer) {
        float phase = at[0] * 1.7F + at[1] * 2.3F + at[2] * 3.1F + layer;
        return 0.85F + 0.15F * Mth.sin(time * 1.9F + phase);
    }

    private static void draw(PoseStack.Pose pose, VertexConsumer buffer, Face face, float off, Vec3 moved, int colour) {
        float x = (float) moved.x + off * face.nx;
        float y = (float) moved.y + off * face.ny;
        float z = (float) moved.z + off * face.nz;
        float[] c = face.corners;
        for (int i = 0; i < 12; i += 3) {
            buffer.addVertex(pose, c[i] + x, c[i + 1] + y, c[i + 2] + z).setColor(colour);
        }
    }

    /** The air that flows off the ship's edges and trails behind it. */
    private static void trails(PoseStack.Pose pose, VertexConsumer buffer, Front front, Vec3 way, float glow, float time) {
        float full = glow * (3 + 1.1F * Mth.sqrt(front.faces.size()));
        for (Edge e : front.edges) {
            float phase = e.ax * 2.1F + e.ay * 1.3F + e.az * 2.9F;
            float flicker = 1 + 0.18F * Mth.sin(time * 2.3F + phase) + 0.12F * Mth.sin(time * 5.1F + 1.7F * phase);
            for (int i = 0; i < TRAILS.length; i++) {
                float length = full * TRAILS[i] * flicker;
                int alpha = (int) (TRAIL_ALPHA[i] * Math.min(1, 1.4F * glow));
                if (alpha <= 1) {
                    continue;
                }
                float off = 0.05F + 0.08F * i;
                float wide = off + WIDENS[i] * length;
                float ex = -(float) way.x * length + e.ox * wide;
                float ey = -(float) way.y * length + e.oy * wide;
                float ez = -(float) way.z * length + e.oz * wide;
                float sx = e.ox * off;
                float sy = e.oy * off;
                float sz = e.oz * off;
                int here = alpha << 24 | TRAIL_COLOUR[i];
                int gone = TRAIL_COLOUR[i];
                // Both ways round, as it is seen from the ship, too.
                for (int back = 0; back < 2; back++) {
                    boolean b = back == 1;
                    buffer.addVertex(pose, (b ? e.bx : e.ax) + sx, (b ? e.by : e.ay) + sy, (b ? e.bz : e.az) + sz)
                            .setColor(here);
                    buffer.addVertex(pose, (b ? e.ax : e.bx) + sx, (b ? e.ay : e.by) + sy, (b ? e.az : e.bz) + sz)
                            .setColor(here);
                    buffer.addVertex(pose, (b ? e.ax : e.bx) + ex, (b ? e.ay : e.by) + ey, (b ? e.az : e.bz) + ez)
                            .setColor(gone);
                    buffer.addVertex(pose, (b ? e.bx : e.ax) + ex, (b ? e.by : e.ay) + ey, (b ? e.bz : e.az) + ez)
                            .setColor(gone);
                }
            }
        }
    }
}
