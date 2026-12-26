package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.nativebridge.Heading;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.nav.Ways;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Vector2d;
import org.joml.Vector3d;
import org.joml.Vector4f;

/**
 * Marks over what a pilot sees (M3d): the way their ship goes and the way back, the way up, and the way its engines push
 * it. Those that aren't in sight are at the edge of a ring, on the side to turn to.
 */
final class FlightMarks {
    private static final Identifier FORWARD = WorldEngineMod.id("nav/forward");
    private static final Identifier BACK = WorldEngineMod.id("nav/back");
    private static final Identifier UP = WorldEngineMod.id("nav/up");
    private static final Identifier PUSH = WorldEngineMod.id("nav/push");
    static final int GREEN = 0xFF9BE564;
    static final int BLUE = 0xFF6EC6FF;
    static final int ORANGE = 0xFFE88632;
    private static final int SIZE = 17;
    /** The ring's share of the screen's half height. */
    private static final double RING = 0.75;

    private FlightMarks() {
    }

    static void register() {
        HudElementRegistry.attachElementBefore(VanillaHudElements.HOTBAR, WorldEngineMod.id("flight_marks"),
                FlightMarks::draw);
    }

    private static void draw(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientShip ship = PilotSeat.ship();
        float partialTick = delta.getGameTimeDeltaPartialTick(true);
        Navigator.Fix fix = ship == null || ship.parts.thrusters().isEmpty() ? null : Navigator.fix(partialTick);
        if (fix == null || !minecraft.options.getCameraType().isFirstPerson()) {
            return;
        }
        Quaterniond toWorld = Navigator.turnOf(ship, partialTick).mul(fix.turn().conjugate(new Quaterniond()));
        Ways ways = Navigator.ways(fix, ship, partialTick);
        Matrix4f look = minecraft.gameRenderer.mainCamera().getViewRotationProjectionMatrix(new Matrix4f());
        mark(graphics, look, toWorld.transform(ways.way(Heading.UP)), UP, BLUE);
        Vector3d push = push(ship.parts);
        if (push != null) {
            mark(graphics, look, Navigator.turnOf(ship, partialTick).transform(push), PUSH, ORANGE);
        }
        if (ways.along() != null) {
            mark(graphics, look, toWorld.transform(ways.way(Heading.RETROGRADE)), BACK, GREEN);
            mark(graphics, look, toWorld.transform(ways.way(Heading.PROGRADE)), FORWARD, GREEN);
        }
        // And what else the ship holds its nose to.
        Vector3d held = switch (ship.heldTo()) {
            case NORMAL, ANTINORMAL, OUTWARDS, INWARDS -> ways.way(ship.heldTo());
            default -> null;
        };
        if (held != null) {
            mark(graphics, look, toWorld.transform(held), NavBall.icon(ship.heldTo(), false), NavBall.colour(ship.heldTo()));
        }
        if (PlannedBurn.way() != null) {
            mark(graphics, look, toWorld.transform(PlannedBurn.way(), new Vector3d()), NavBall.icon(Heading.FIXED, false),
                    PlannedBurn.COLOUR);
        }
    }

    /**
     * The way that those of a ship's thrusters push it which don't wait for their stage, in its frame, or null if they
     * push against each other.
     */
    private static Vector3d push(ShipParts parts) {
        Vector3d push = new Vector3d();
        for (ShipParts.Thruster thruster : parts.lit()) {
            Direction nozzle = thruster.nozzle();
            push.sub(nozzle.getStepX(), nozzle.getStepY(), nozzle.getStepZ());
        }
        return push.lengthSquared() < 0.5 ? null : push;
    }

    private static void mark(GuiGraphicsExtractor graphics, Matrix4f look, Vector3d way, Identifier icon, int colour) {
        Vector2d at = place(look, way, graphics.guiWidth(), graphics.guiHeight());
        boolean inside = at.x >= 0;
        double x = Math.abs(at.x);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, icon, (int) Math.round(x - SIZE / 2.0),
                (int) Math.round(at.y - SIZE / 2.0), SIZE, SIZE, inside ? colour : ARGB.multiplyAlpha(colour, 0.6F));
    }

    /**
     * Where on a screen of {@code width} by {@code height} the way {@code way} is, seen with {@code look}. If it is out of
     * the ring, it is put on it, and x is negative.
     */
    static Vector2d place(Matrix4f look, Vector3d way, int width, int height) {
        Vector3d unit = way.normalize(new Vector3d());
        Vector4f clip = look.transform(new Vector4f((float) unit.x, (float) unit.y, (float) unit.z, 0));
        double half = height / 2.0;
        double x = clip.x * width / 2.0;
        double y = -clip.y * half;
        double ring = half * RING;
        double w = clip.w;
        if (w > 1.0e-4 && Math.hypot(x / w, y / w) <= ring) {
            return new Vector2d(width / 2.0 + x / w, half + y / w);
        }
        double off = Math.hypot(x, y);
        double sideways = off < 1.0e-6 ? 0 : x / off;
        double down = off < 1.0e-6 ? 1 : y / off;
        return new Vector2d(-(width / 2.0 + ring * sideways), half + ring * down);
    }
}
