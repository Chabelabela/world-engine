package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.nativebridge.Heading;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * How a pilot chooses what their ship holds its nose to (M5f). While its key is held down there is a ring of directions,
 * the mouse points at one, and it is taken when the key is let go. The key pressed for a moment lets go of what the ship
 * holds, or has it hold the same again.
 */
public final class HoldRing {
    /** From the top on, clockwise. Opposite directions are opposite each other. */
    private static final List<Heading> PLACES = List.of(Heading.OUTWARDS, Heading.NORMAL, Heading.PROGRADE,
            Heading.FIXED, Heading.INWARDS, Heading.ANTINORMAL, Heading.RETROGRADE, Heading.UP);
    /** The ring opens after the key was down for so many ticks. */
    private static final int OPENS = 4;
    private static final double INNER = 24;
    private static final double OUTER = 62;
    private static final int ICON = 17;
    /** How far the mouse has to go to point at something, and goes at most, on the screen; and how fast it goes. */
    private static final double POINTS = 14;
    private static final double FARTHEST = 43;
    private static final double SPEED = 0.45;

    private static final int BACK = 0xB0101418;
    private static final int CHOSEN = 0xC03C5A78;
    private static final int LABEL = 0xFF9AA4AE;
    private static final int VALUE = 0xFFFFFFFF;

    private static Heading last = Heading.PROGRADE;
    private static int down;
    private static boolean open;
    private static double x;
    private static double y;

    private HoldRing() {
    }

    /** Whether the mouse moves about in the ring, and not the pilot's head. */
    public static boolean isOpen() {
        return open;
    }

    static void tick(Minecraft minecraft, KeyMapping key) {
        boolean pressed = false;
        while (key.consumeClick()) {
            pressed = true;
        }
        ClientShip ship = PilotSeat.ship();
        if (ship == null || !NavBall.matters(ship)) {
            down = 0;
            open = false;
            return;
        }
        if (key.isDown()) {
            down++;
            if (down >= OPENS && !open && minecraft.gui.screen() == null) {
                open = true;
                x = 0;
                y = 0;
            }
            return;
        }
        if (open) {
            Heading to = pointed();
            if (to != null && there(to)) {
                choose(to);
            }
        } else if (down > 0 || pressed) {
            choose(ship.heldTo() != Heading.NONE ? Heading.NONE : there(last) ? last : Heading.PROGRADE);
        }
        down = 0;
        open = false;
    }

    /** The mouse has moved. */
    static void move(double dx, double dy) {
        x += dx * SPEED;
        y += dy * SPEED;
        double far = Math.hypot(x, y);
        if (far > FARTHEST) {
            x *= FARTHEST / far;
            y *= FARTHEST / far;
        }
    }

    /** What the mouse points at, or null. */
    private static Heading pointed() {
        if (Math.hypot(x, y) < POINTS) {
            return null;
        }
        double turn = Math.atan2(x, -y) / (2 * Math.PI) * PLACES.size();
        return PLACES.get(Math.floorMod(Math.round(turn), PLACES.size()));
    }

    /** Whether there is something to hold: a burn has to be planned first. */
    private static boolean there(Heading heading) {
        return heading != Heading.FIXED || PlannedBurn.way() != null;
    }

    /** The pilot would like their ship to hold {@code heading}. */
    public static void choose(Heading heading) {
        if (!there(heading) || !ClientPlayNetworking.canSend(ShipPayloads.HoldNow.TYPE)) {
            return;
        }
        Vec3 way = new Vec3(0, 1, 0);
        if (heading == Heading.FIXED) {
            Vector3d to = PlannedBurn.way();
            way = new Vec3(to.x, to.y, to.z);
            PlannedBurn.tell();
        }
        if (heading != Heading.NONE) {
            last = heading;
        }
        ClientPlayNetworking.send(new ShipPayloads.HoldNow(heading, way));
    }

    static void draw(GuiGraphicsExtractor graphics, ClientShip ship) {
        if (!open) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        int middleX = graphics.guiWidth() / 2;
        int middleY = graphics.guiHeight() / 2;
        int reach = (int) OUTER + 2;
        GuiMesh ring = new GuiMesh(middleX - reach, middleY - reach, 2 * reach, 2 * reach);
        Heading pointed = pointed();
        double each = 2 * Math.PI / PLACES.size();
        for (int i = 0; i < PLACES.size(); i++) {
            Heading heading = PLACES.get(i);
            double at = i * each - Math.PI / 2;
            boolean chosen = heading == pointed && there(heading);
            ring.ring(middleX, middleY, INNER, OUTER, at - 0.48 * each, at + 0.48 * each, chosen ? CHOSEN : BACK);
            if (heading == ship.heldTo()) {
                ring.ring(middleX, middleY, OUTER - 2, OUTER, at - 0.48 * each, at + 0.48 * each,
                        NavBall.colour(heading));
            }
        }
        ring.line(middleX + x - 1.5, middleY + y, middleX + x + 1.5, middleY + y, 3, VALUE);
        graphics.guiRenderState.addGuiElement(ring);
        for (int i = 0; i < PLACES.size(); i++) {
            Heading heading = PLACES.get(i);
            double at = i * each - Math.PI / 2;
            double far = (INNER + OUTER) / 2;
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, NavBall.icon(heading, false),
                    (int) Math.round(middleX + far * Math.cos(at) - ICON / 2.0),
                    (int) Math.round(middleY + far * Math.sin(at) - ICON / 2.0), ICON, ICON,
                    there(heading) ? NavBall.colour(heading) : 0x50FFFFFF);
        }
        Heading named = pointed == null ? ship.heldTo() : pointed;
        Component name = NavBall.name(named);
        Component what = Component.translatable(there(named) ? "hud.worldengine.hold." + key(named) + ".what"
                : "hud.worldengine.hold.no_burn");
        int wide = Math.max(font.width(name), font.width(what)) + 10;
        int top = middleY + reach + 4;
        graphics.fill(middleX - wide / 2, top, middleX + wide / 2, top + 25, BACK);
        graphics.centeredText(font, name, middleX, top + 4, NavBall.colour(named));
        graphics.centeredText(font, what, middleX, top + 14, LABEL);
    }

    private static String key(Heading heading) {
        return heading.name().toLowerCase(Locale.ROOT);
    }
}
