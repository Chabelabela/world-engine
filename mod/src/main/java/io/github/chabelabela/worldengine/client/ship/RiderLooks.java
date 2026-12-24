package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** How entities aboard a ship are drawn: leaning with it, and in its light. */
public final class RiderLooks {
    private static final RenderStateDataKey<Quaternionf> LEAN = RenderStateDataKey.create(() -> "worldengine:lean");
    private static final RenderStateDataKey<Vec3> ASIDE = RenderStateDataKey.create(() -> "worldengine:aside");

    private RiderLooks() {
    }

    /** Keeps how {@code entity} leans this frame in {@code state}. */
    public static void saveLean(Entity entity, EntityRenderState state, float partialTick) {
        Riding riding = Riding.of(entity);
        Quaternionf lean = null;
        Vec3 aside = Vec3.ZERO;
        SeatEntity seat = SeatEntity.of(entity);
        if (seat != null && state instanceof LivingEntityRenderState living
                && ShipRides.shipOf(entity) instanceof ClientShip ship && ship.placed()) {
            lean = sit(entity, seat, ship, living, partialTick);
        } else if (riding != null && !riding.upright()) {
            Vec3 up = riding.lean(partialTick);
            lean = new Quaternionf().rotationTo(0, 1, 0, (float) up.x, (float) up.y, (float) up.z);
            aside = riding.aside(entity, partialTick);
        }
        ((FabricRenderState) state).setData(LEAN, lean);
        ((FabricRenderState) state).setData(ASIDE, aside);
    }

    /** Whoever sits in a ship faces the way their seat does and turns their head, all as the ship is turned. */
    private static Quaternionf sit(Entity entity, SeatEntity seat, ClientShip ship, LivingEntityRenderState state,
            float partialTick) {
        PoseTrack.Pose pose = ship.track.at(partialTick);
        ShipFrame frame = new ShipFrame(pose.x(), pose.y(), pose.z(), pose.qx(), pose.qy(), pose.qz(), pose.qw());
        Vec3 look = frame.turnToShip(Vec3.directionFromRotation(entity.getViewXRot(partialTick),
                entity.getViewYRot(partialTick)));
        float body = seat.facing().toYRot();
        state.bodyRot = body;
        state.yRot = Mth.clamp(PilotSeat.yawOf(look, body) - body, -85, 85);
        state.xRot = PilotSeat.pitchOf(look);
        return new Quaternionf((float) pose.qx(), (float) pose.qy(), (float) pose.qz(), (float) pose.qw());
    }

    /** What is drawn from {@code state} stands upright. */
    public static void forgetLean(EntityRenderState state) {
        ((FabricRenderState) state).setData(LEAN, null);
    }

    /** Turns {@code poses}, at an entity's feet, by the lean kept in {@code state}. */
    public static void lean(EntityRenderState state, PoseStack poses) {
        Quaternionf lean = ((FabricRenderState) state).getData(LEAN);
        if (lean != null) {
            Vec3 aside = ((FabricRenderState) state).getDataOrDefault(ASIDE, Vec3.ZERO);
            poses.translate(aside.x, aside.y, aside.z);
            poses.rotate(lean);
        }
    }

    /**
     * The light on {@code entity}, which is {@code light} by the world alone: aboard a ship, sky light as the ship's
     * roof lets it in, and block light from the ship's lamps or the world's, whichever is brighter.
     */
    public static int light(Entity entity, int light, float partialTick) {
        RideShip aboard = ShipRides.shipOf(entity);
        ShipLight ship = aboard instanceof ClientShip client ? client.light() : null;
        if (ship == null) {
            return light;
        }
        Vec3 at = aboard.frame().toShip(entity.getLightProbePosition(1));
        int x = Mth.floor(at.x);
        int y = Mth.floor(at.y);
        int z = Mth.floor(at.z);
        return LightCoordsUtil.pack(Math.max(LightCoordsUtil.block(light), ship.block(x, y, z)), ship.sky(x, y, z));
    }
}
