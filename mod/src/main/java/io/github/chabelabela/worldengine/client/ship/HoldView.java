package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.chabelabela.worldengine.nativebridge.ShipHolds;
import io.github.chabelabela.worldengine.ship.ride.HoldWater;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import net.fabricmc.fabric.api.client.rendering.v1.SubmitRenderPhases;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * What is seen of water inside ships' hulls (M2f): the sea's surface isn't drawn there, and the water aboard is.
 *
 * <p>The sea is hidden as vanilla hides it in its boats: a patch that is drawn just before the sea, and only as deep as
 * it is, over the part of the sea's surface that is inside a hull. What is behind it has been drawn by then.
 */
public final class HoldView {
    /** The patch is up to this far on the camera's side of the sea's surface, and reaches this far into the hull's walls. */
    private static final double NEARER = 0.02;
    private static final double WIDER = 0.01;
    /** Vanilla draws the surface of water this much lower than it is. */
    private static final double LOWER = 0.001;
    /**
     * From a dry hull under water, one sees clearly as far as half the ship is long, but no farther than this, and then
     * into the sea this part of what a diver does.
     */
    private static final double CLEAR = 24;
    private static final float INTO_SEA = 0.5F;

    /** A camera that may be in a hull: every one, by {@code CameraMixin}. */
    public interface Eyes {
        /** If the camera is in the dry inside a hull, below the sea's surface, how far it sees clearly; 0 if not. */
        double worldengine$clearInSea();
    }

    private HoldView() {
    }

    // ------------------------------------------------------------------------------------------------ the camera

    /** The space inside a ship that {@code at} is in, as the frame shows it, or null. */
    public static HoldWater.Place at(Vec3 at, float partialTick) {
        for (ClientShip ship : ClientShips.all()) {
            if (ship.holds().size() == 0 || !ship.placed()) {
                continue;
            }
            PoseTrack.Pose pose = ship.track.at(partialTick);
            HoldWater.Place place = HoldWater.find(ship,
                    new ShipFrame(pose.x(), pose.y(), pose.z(), pose.qx(), pose.qy(), pose.qz(), pose.qw()), at);
            if (place != null) {
                return place;
            }
        }
        return null;
    }

    /** How far one sees clearly from inside {@code place}'s ship, when the sea is around it. */
    public static double clear(HoldWater.Place place) {
        AABB box = place.ship().box();
        return Math.min(CLEAR, Math.sqrt(box.getXsize() * box.getXsize() + box.getYsize() * box.getYsize()
                + box.getZsize() * box.getZsize()) / 2);
    }

    /** Moves the sea's fog out of the ship. */
    public static void clear(FogData fog, double clear) {
        fog.environmentalStart = (float) clear;
        fog.environmentalEnd = (float) clear + INTO_SEA * fog.environmentalEnd;
        fog.skyEnd = fog.environmentalEnd;
        fog.cloudEnd = fog.environmentalEnd;
    }

    /** True if {@code pos} of the world is inside a ship's hull, where the sea isn't. */
    public static boolean keepsOut(BlockPos pos) {
        return at(Vec3.atCenterOf(pos), 1) != null;
    }

    // ------------------------------------------------------------------------------------------------ the sea

    /**
     * How high the world's water stands in the middle of each space of a ship at {@code frame}, or NaN where its
     * surface isn't in the space.
     */
    static double[] findSea(ShipHolds holds, ShipFrame frame, ClientLevel level) {
        double[] sea = new double[holds.size()];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        Vec3 up = frame.turnToShip(new Vec3(0, 1, 0));
        for (int i = 0; i < sea.length; i++) {
            Vec3 middle = frame.toWorld(middle(holds, i));
            double half = (Math.abs(up.x) * (holds.box(i, 3) - holds.box(i, 0)) + Math.abs(up.y)
                    * (holds.box(i, 4) - holds.box(i, 1)) + Math.abs(up.z) * (holds.box(i, 5) - holds.box(i, 2))) / 2;
            sea[i] = Double.NaN;
            int low = Mth.floor(middle.y - half);
            for (int y = Mth.floor(middle.y + half); y >= low; y--) {
                pos.set(Mth.floor(middle.x), y, Mth.floor(middle.z));
                FluidState fluid = level.getFluidState(pos);
                if (HoldWater.isWater(fluid)) {
                    double top = y + fluid.getHeight(level, pos);
                    sea[i] = top < middle.y + half + NEARER && !HoldWater.isWater(level.getFluidState(pos.above()))
                            ? top : Double.NaN;
                    break;
                }
            }
        }
        return sea;
    }

    private static Vec3 middle(ShipHolds holds, int i) {
        return new Vec3((holds.box(i, 0) + holds.box(i, 3)) / 2, (holds.box(i, 1) + holds.box(i, 4)) / 2,
                (holds.box(i, 2) + holds.box(i, 5)) / 2);
    }

    // ------------------------------------------------------------------------------------------------ drawing

    /**
     * Submits what {@code ship}, which is at {@code pose} and seen by a camera at {@code camera} of its frame, has to do
     * with water. {@code matrix} takes its frame to where the camera sees it.
     */
    static void submit(ClientShip ship, PoseTrack.Pose pose, Matrix4f matrix, Vec3 camera, float partialTick,
            ClientLevel level, SubmitNodeCollector collector) {
        ShipHolds holds = ship.holds(partialTick);
        if (holds.size() == 0) {
            return;
        }
        Vec3 up = new ShipFrame(0, 0, 0, pose.qx(), pose.qy(), pose.qz(), pose.qw()).turnToShip(new Vec3(0, 1, 0));
        PoseStack poses = new PoseStack();
        poses.mulPose(matrix);
        double[] sea = ship.sea();
        if (sea != null && sea.length == holds.size() && any(sea)) {
            collector.submitCustom(SubmitRenderPhases.WATER_MASK, new CustomFeatureRenderer.Submit(
                    poses.last().copy(), RenderTypes.waterMask(),
                    (at, buffer) -> hide(holds, sea, up, pose.y(), camera, at, buffer)));
        }
        ShipLight light = ship.light();
        if (!holds.isDry() && light != null) {
            var water = Minecraft.getInstance().getModelManager().getFluidStateModelSet()
                    .get(Fluids.WATER.defaultFluidState());
            TextureAtlasSprite sprite = water.stillMaterial().sprite();
            int colour = ARGB.opaque(level.getBlockTint(BlockPos.containing(pose.x(), pose.y(), pose.z()),
                    BiomeColors.WATER_COLOR_RESOLVER));
            collector.submitCustomGeometry(poses, RenderTypes.translucentMovingBlock(),
                    (at, buffer) -> draw(holds, up, camera, light, sprite, colour, at, buffer));
        }
    }

    private static boolean any(double[] sea) {
        for (double level : sea) {
            if (!Double.isNaN(level)) {
                return true;
            }
        }
        return false;
    }

    private static void hide(ShipHolds holds, double[] sea, Vec3 up, double shipY, Vec3 camera, PoseStack.Pose at,
            VertexConsumer buffer) {
        for (int i = 0; i < holds.size(); i++) {
            if (Double.isNaN(sea[i])) {
                continue;
            }
            double drawn = sea[i] - LOWER - shipY;
            double height = camera.dot(up) - drawn;
            boolean above = height > 0;
            // The camera's near plane cuts the patch off before the sea: right above the sea, that would be seen.
            double nearer = Mth.clamp(height * Math.min(0.01, 0.05 * Math.abs(height)), -NEARER, NEARER);
            WaterSurface surface = new WaterSurface(up.x, up.y, up.z, drawn + nearer);
            int count = surface.cut(holds.box(i, surface.u) - WIDER, holds.box(i, surface.u + 3) + WIDER,
                    holds.box(i, surface.v) - WIDER, holds.box(i, surface.v + 3) + WIDER,
                    holds.box(i, surface.axis) - WIDER, holds.box(i, surface.axis + 3) + WIDER, above);
            for (int k = 1; k + 1 < count; k += 2) {
                for (int corner : new int[] {0, k, k + 1, Math.min(k + 2, count - 1)}) {
                    buffer.addVertex(at, (float) surface.corner(corner, 0), (float) surface.corner(corner, 1),
                            (float) surface.corner(corner, 2));
                }
            }
        }
    }

    /** The surface of the water aboard, a block at a time, since that is how big water's texture is. */
    private static void draw(ShipHolds holds, Vec3 up, Vec3 camera, ShipLight light, TextureAtlasSprite sprite,
            int colour, PoseStack.Pose at, VertexConsumer buffer) {
        for (int i = 0; i < holds.size(); i++) {
            double level = holds.level(i);
            if (Double.isInfinite(level)) {
                continue;
            }
            WaterSurface surface = new WaterSurface(up.x, up.y, up.z, middle(holds, i).dot(up) + level);
            boolean above = surface.isBelow(camera.x, camera.y, camera.z);
            double lowU = holds.box(i, surface.u);
            double highU = holds.box(i, surface.u + 3);
            double lowV = holds.box(i, surface.v);
            double highV = holds.box(i, surface.v + 3);
            for (int u = Mth.floor(lowU); u < highU; u++) {
                for (int v = Mth.floor(lowV); v < highV; v++) {
                    int count = surface.cut(Math.max(u, lowU), Math.min(u + 1, highU), Math.max(v, lowV),
                            Math.min(v + 1, highV), holds.box(i, surface.axis), holds.box(i, surface.axis + 3), above);
                    if (count == 0) {
                        continue;
                    }
                    int[] block = new int[3];
                    block[surface.u] = u;
                    block[surface.v] = v;
                    block[surface.axis] = Mth.floor(surface.corner(0, surface.axis));
                    int lit = LightCoordsUtil.pack(light.block(block[0], block[1], block[2]),
                            light.sky(block[0], block[1], block[2]));
                    for (int k = 1; k + 1 < count; k += 2) {
                        for (int corner : new int[] {0, k, k + 1, Math.min(k + 2, count - 1)}) {
                            buffer.addVertex(at, (float) surface.corner(corner, 0), (float) surface.corner(corner, 1),
                                    (float) surface.corner(corner, 2)).setColor(colour)
                                    .setUv(sprite.getU((float) (surface.corner(corner, surface.u) - u)),
                                            sprite.getV((float) (surface.corner(corner, surface.v) - v)))
                                    .setLight(lit);
                        }
                    }
                }
            }
        }
    }
}
