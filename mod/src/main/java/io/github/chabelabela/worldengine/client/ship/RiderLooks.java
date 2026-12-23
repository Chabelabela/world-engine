package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** How entities aboard a ship are drawn: leaning with it, and in its light. */
public final class RiderLooks {
    private static final RenderStateDataKey<Quaternionf> LEAN = RenderStateDataKey.create(() -> "worldengine:lean");

    private RiderLooks() {
    }

    /** Keeps how {@code entity} leans this frame in {@code state}. */
    public static void saveLean(Entity entity, EntityRenderState state, float partialTick) {
        Riding riding = Riding.of(entity);
        Quaternionf lean = null;
        if (riding != null && !riding.upright()) {
            Vec3 up = riding.lean(partialTick);
            lean = new Quaternionf().rotationTo(0, 1, 0, (float) up.x, (float) up.y, (float) up.z);
        }
        ((FabricRenderState) state).setData(LEAN, lean);
    }

    /** Turns {@code poses}, at an entity's feet, by the lean kept in {@code state}. */
    public static void lean(EntityRenderState state, PoseStack poses) {
        Quaternionf lean = ((FabricRenderState) state).getData(LEAN);
        if (lean != null) {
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
