package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.content.ParachuteBlock.Canopy;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** The canopies of one ship's parachutes that are out (M5d), which fill with the air that it falls through. */
final class Canopies {
    private static final RenderType FABRIC = RenderTypes.entityCutout(WorldEngineMod.id("textures/misc/canopy.png"));
    /** How wide a canopy is when it is full, from its middle, and how long its lines are, in blocks. */
    private static final float RADIUS = 13;
    private static final float LINES = 27;
    private static final float HEIGHT = 0.6F * RADIUS;
    private static final int GORES = 16;
    private static final int RINGS = 5;
    /** It fills within so many ticks, and falls in so many. */
    private static final float FILLING = 45;
    private static final float FALLING = 60;
    /** It falls once the ship is slower than this, in m/s, and fills again if that gets this fast: more than waves do. */
    private static final int SLOW = 2;
    private static final int FAST = 7;
    /** At most so many canopies stand around one that they all keep clear of. */
    private static final int RING = 6;
    private static final double GOLDEN = Math.PI * (3 - Math.sqrt(5));
    private static final int ORANGE = 0xFFE8742A;
    private static final int WHITE = 0xFFF2EFE8;
    private static final int LINE = 0xFFCFCBC0;

    /** How far one is out, now and a tick ago: 0 is not at all, 1 is full. */
    private static final class Fill {
        float now;
        float before;
        boolean falls;
    }

    private final Long2ObjectMap<Fill> fills = new Long2ObjectOpenHashMap<>();

    void tick(ClientShip ship) {
        fills.keySet().removeIf(cell -> ship.parts.parachutes().get(cell) != Canopy.OPEN);
        ship.parts.parachutes().forEach((cell, canopy) -> {
            if (canopy == Canopy.OPEN) {
                Fill fill = fills.computeIfAbsent((long) cell, any -> new Fill());
                fill.before = fill.now;
                fill.falls = ship.air.speed() < (fill.falls ? FAST : SLOW);
                fill.now = Mth.clamp(fill.now + (fill.falls ? -1 / FALLING : 1 / FILLING), 0, 1);
            }
        });
    }

    /** {@code box}, in the frame of {@code ship}, with the canopies that are out over it. */
    AABB with(ClientShip ship, AABB box) {
        Vec3 up = ship.air.way(1).scale(-1);
        AABB all = box;
        for (Long2ObjectMap.Entry<Fill> entry : fills.long2ObjectEntrySet()) {
            float full = entry.getValue().now;
            if (full > 0) {
                Vec3 middle = place(entry.getLongKey()).add(up.scale(full * LINES));
                all = all.minmax(new AABB(middle, middle).inflate(full * RADIUS));
            }
        }
        return all;
    }

    /** Submits the canopies of {@code ship}, whose frame {@code matrix} takes to where the camera sees it. */
    static void submit(ClientShip ship, Matrix4f matrix, float partialTick, SubmitNodeCollector collector) {
        Canopies canopies = ship.canopies;
        List<Long> out = new ArrayList<>();
        canopies.fills.long2ObjectEntrySet().forEach(entry -> {
            if (entry.getValue().now > 0 || entry.getValue().before > 0) {
                out.add(entry.getLongKey());
            }
        });
        Vec3 way = ship.air.way(partialTick);
        if (out.isEmpty() || way == Vec3.ZERO) {
            return;
        }
        ClientLevel level = Minecraft.getInstance().level;
        float time = level == null ? 0 : (level.getGameTime() % 24000) + partialTick;
        Vec3 up = way.scale(-1);
        Vec3 across = up.cross(Math.abs(up.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0)).normalize();
        Vec3 other = up.cross(across);
        // Each stands over its own side of them all, so that no lines cross.
        Vec3 middle = Vec3.ZERO;
        for (long cell : out) {
            middle = middle.add(place(cell).scale(1.0 / out.size()));
        }
        Vec3 centre = middle;
        out.sort(Comparator.comparingDouble(cell -> {
            Vec3 off = place(cell).subtract(centre);
            return Math.atan2(off.dot(other), off.dot(across));
        }));
        PoseStack poses = new PoseStack();
        poses.mulPose(matrix);
        int light = LightCoordsUtil.pack(0, 15);
        collector.submitCustomGeometry(poses, FABRIC, (pose, buffer) -> {
            for (int i = 0; i < out.size(); i++) {
                Fill fill = canopies.fills.get((long) out.get(i));
                float full = fill == null ? 0 : Mth.lerp(partialTick, fill.before, fill.now);
                if (full <= 0) {
                    continue;
                }
                Vec3 off = place(out.get(i)).subtract(centre);
                double turn = Math.atan2(off.dot(other), off.dot(across));
                double lean = 0;
                if (out.size() > 1 && out.size() <= RING) {
                    turn = 2 * Math.PI * i / out.size() + start(out, centre, across, other);
                    lean = Math.asin(Math.min(0.9, 1.1 * RADIUS / Math.sin(Math.PI / out.size()) / (LINES + HEIGHT)));
                } else if (out.size() > RING) {
                    turn = i * GOLDEN;
                    lean = Math.min(1.2, Math.atan(1.15 * RADIUS * Math.sqrt(i) / (LINES + HEIGHT)));
                }
                lean += 0.03 * Math.sin(time * 0.07 + 2.1 * i) + (fill.falls ? 1.3 * (1 - full) : 0);
                turn += 0.05 * Math.sin(time * 0.05 + 1.3 * i);
                Vec3 side = across.scale(Math.cos(turn)).add(other.scale(Math.sin(turn)));
                draw(pose, buffer, place(out.get(i)), up.scale(Math.cos(lean)).add(side.scale(Math.sin(lean))), full,
                        fill.falls, time + 5 * i, light);
            }
        });
    }

    /** Where the first of a ring stands, so that all are as close as can be to over their own place. */
    private static double start(List<Long> out, Vec3 centre, Vec3 across, Vec3 other) {
        double x = 0;
        double y = 0;
        for (int i = 0; i < out.size(); i++) {
            Vec3 off = place(out.get(i)).subtract(centre);
            double by = Math.atan2(off.dot(other), off.dot(across)) - 2 * Math.PI * i / out.size();
            x += Math.cos(by);
            y += Math.sin(by);
        }
        return Math.atan2(y, x);
    }

    private static Vec3 place(long cell) {
        return new Vec3(ShipCells.x(cell) + 0.5, ShipCells.y(cell) + 0.9, ShipCells.z(cell) + 0.5);
    }

    /**
     * Draws a canopy that hangs from {@code from} in the direction {@code up}, {@code full} by 0 to 1. Before it is full, it
     * is narrow and long; one that {@code falls} flattens.
     */
    private static void draw(PoseStack.Pose pose, VertexConsumer buffer, Vec3 from, Vec3 up, float full, boolean falls,
            float time, int light) {
        Vec3 a = up.cross(Math.abs(up.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0)).normalize();
        Vec3 b = a.cross(up); // so that (a, b) go round against the clock as seen from above
        float wide = falls ? full : (float) Math.pow(full, 1.6);
        float radius = RADIUS * Mth.lerp(wide, 0.06F, 1);
        float height = falls ? HEIGHT * full : HEIGHT * Mth.lerp(wide, 1.9F, 1);
        float lines = LINES * (falls ? 0.5F + 0.5F * full : Math.min(1, 4 * full));
        Vec3[][] points = new Vec3[RINGS + 1][2 * GORES + 1];
        for (int ring = 0; ring <= RINGS; ring++) {
            double down = Mth.lerp((double) ring / RINGS, 0.07, 1.62);
            for (int i = 0; i <= 2 * GORES; i++) {
                double angle = Math.PI * i / GORES;
                // Between two lines the fabric bulges, and it flutters at its rim.
                double bulge = i % 2 == 1 ? 1.035 : 0.985;
                double flutter = 1 + 0.02 * ring / RINGS * Math.sin(time * 0.9 + i * 2.4);
                double r = radius * Math.sin(down) * bulge * flutter;
                points[ring][i] = from.add(up.scale(lines + height * Math.cos(down)))
                        .add(a.scale(r * Math.cos(angle))).add(b.scale(r * Math.sin(angle)));
            }
        }
        Vec3 inside = from.add(up.scale(lines - 0.3 * height));
        for (int ring = 0; ring < RINGS; ring++) {
            for (int i = 0; i < 2 * GORES; i++) {
                int colour = i / 2 % 2 == 0 ? ORANGE : WHITE;
                Vec3 p = points[ring][i];
                Vec3 q = points[ring + 1][i];
                Vec3 r = points[ring + 1][i + 1];
                Vec3 s = points[ring][i + 1];
                Vec3 normal = p.add(r).scale(0.5).subtract(inside).normalize();
                quad(pose, buffer, p, q, r, s, normal, colour, light, i, ring);
            }
        }
        for (int i = 0; i < 2 * GORES; i += 2) {
            Vec3 rim = points[RINGS][i];
            Vec3 along = rim.subtract(from).normalize();
            Vec3 one = along.cross(up).lengthSqr() < 1e-6 ? a : along.cross(up).normalize();
            Vec3 two = along.cross(one);
            for (Vec3 side : new Vec3[] {one.scale(0.035), two.scale(0.035)}) {
                quad(pose, buffer, from.subtract(side), from.add(side), rim.add(side), rim.subtract(side), up, LINE, light, 0,
                        0);
            }
        }
    }

    private static void quad(PoseStack.Pose pose, VertexConsumer buffer, Vec3 p, Vec3 q, Vec3 r, Vec3 s, Vec3 normal,
            int colour, int light, int u, int v) {
        Vec3[] corners = {p, q, r, s};
        for (int i = 0; i < 4; i++) {
            buffer.addVertex(pose, (float) corners[i].x, (float) corners[i].y, (float) corners[i].z).setColor(colour)
                    .setUv((u + (i >= 2 ? 1 : 0)) * 0.5F, (v + (i == 1 || i == 2 ? 1 : 0)) * 0.5F)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                    .setNormal(pose, (float) normal.x, (float) normal.y, (float) normal.z);
        }
    }
}
