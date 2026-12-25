package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.ship.ride.ShipJump;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * When a tilted ship goes into orbit or comes back, what is up for those who stand in it changes at once: from the
 * planet's up to the ship's, or back. Their camera takes {@link #TICKS} to follow, so that nothing jumps (M3c).
 */
public final class CameraRoll {
    private static final double TICKS = 14;
    /** By how much the camera leant over right after the last jump, in radians to the right, and when that was. */
    private static double roll;
    private static double since;

    private CameraRoll() {
    }

    /** Forgets it. In another world time is another, too, and it might never be over. */
    static void clear() {
        roll = 0;
    }

    /** The way left of someone who looks {@code yaw} degrees round. */
    private static Vec3 left(float yaw) {
        double angle = Math.toRadians(yaw);
        return new Vec3(Math.cos(angle), 0, Math.sin(angle));
    }

    /** {@code player}, who looked {@code yawBefore} round, has gone with their ship by {@code jump}. */
    static void jump(LocalPlayer player, float yawBefore, ShipJump jump) {
        Vec3 was = jump.turn(left(yawBefore));
        Vec3 now = left(player.getYRot());
        roll = at(1) + Math.atan2(now.cross(was).dot(player.getViewVector(1)), now.dot(was));
        since = time(1);
    }

    private static double time(float partialTick) {
        var level = Minecraft.getInstance().level;
        return level == null ? 0 : level.getGameTime() + partialTick;
    }

    /** How far the camera leans over about the way it looks, in radians, {@code partialTick} of the way through the tick. */
    public static double at(float partialTick) {
        if (roll == 0) {
            return 0;
        }
        double t = (time(partialTick) - since) / TICKS;
        if (!(t < 1)) {
            roll = 0;
            return 0;
        }
        t = Math.max(t, 0);
        return roll * (1 - t * t * (3 - 2 * t));
    }
}
