package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.nativebridge.Heading;
import io.github.chabelabela.worldengine.ship.fly.StagePlan;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import org.joml.Vector3d;

/**
 * The lower right corner of what a pilot sees (M5f): a ball that shows how their ship is turned, with the directions they
 * steer by on it, what the ship holds, what is left in its stages, and the burn that is planned.
 */
final class NavBall {
    private static final int RADIUS = 36;
    private static final int MARGIN = 6;
    private static final int WIDE = 118;
    private static final int LINE = 10;
    /** The ball is made of pieces so many degrees high and wide. */
    private static final int HIGH = 10;
    private static final int ALONG = 15;
    private static final int ICON = 11;
    /** Marks are shown on the side of the ball that faces the pilot, a little less than all of it. */
    private static final double SHOWN = 0.12;

    private static final int BACK = 0x90101418;
    private static final int RIM = 0xFF2C2F34;
    private static final int SKY = 0xFF7DB9E8;
    private static final int ZENITH = 0xFF1F5FA8;
    private static final int GROUND = 0xFFB9824A;
    private static final int NADIR = 0xFF5A3518;
    private static final int GRID = 0x60FFFFFF;
    private static final int HORIZON = 0xFFFFFFFF;
    private static final int NOSE = 0xFFFFB454;
    private static final int LABEL = 0xFF9AA4AE;
    private static final int VALUE = 0xFFFFFFFF;
    private static final int GOOD = 0xFF7BD88F;
    private static final int BAD = 0xFFFF8A65;
    private static final int BAR = 0xFFE88632;

    private NavBall() {
    }

    /** The sprite that stands for {@code heading}: a small one on the ball, a larger one elsewhere. */
    static Identifier icon(Heading heading, boolean small) {
        return WorldEngineMod.id((small ? "nav/ball/" : "nav/") + switch (heading) {
            case NONE -> "steady";
            case PROGRADE -> "forward";
            case RETROGRADE -> "back";
            case NORMAL -> "normal";
            case ANTINORMAL -> "antinormal";
            case OUTWARDS -> "outwards";
            case INWARDS -> "inwards";
            case UP -> "up";
            case FIXED -> "burn";
        });
    }

    static int colour(Heading heading) {
        return switch (heading) {
            case NONE -> VALUE;
            case PROGRADE, RETROGRADE -> FlightMarks.GREEN;
            case NORMAL, ANTINORMAL -> 0xFFD78BF0;
            case OUTWARDS, INWARDS, UP -> FlightMarks.BLUE;
            case FIXED -> PlannedBurn.COLOUR;
        };
    }

    static Component name(Heading heading) {
        return Component.translatable("hud.worldengine.hold." + heading.name().toLowerCase(Locale.ROOT));
    }

    /** Whether {@code ship} is one that the ball is for: one that flies, not a boat. */
    static boolean matters(ClientShip ship) {
        return ship.parts.steers() || ship.parts.wings() > 0;
    }

    static void draw(GuiGraphicsExtractor graphics, Navigator.Fix fix, ClientShip ship, float partialTick) {
        Minecraft minecraft = Minecraft.getInstance();
        Font font = minecraft.font;
        BallView view = Navigator.ball(fix, ship, partialTick);
        // Captions are in this corner too.
        int bottom = minecraft.options.showSubtitles().get() ? graphics.guiHeight() / 2 + RADIUS + LINE
                : graphics.guiHeight() - MARGIN;
        int right = graphics.guiWidth() - MARGIN;
        int x = right - WIDE / 2;
        int y = bottom - LINE - RADIUS - 2;

        ball(graphics, view, x, y);
        String turned = String.format(Locale.ROOT, "%03d°  %+d°", (int) Math.round(view.heading()) % 360,
                (int) Math.round(view.pitch()));
        graphics.centeredText(font, turned, x, bottom - LINE + 2, VALUE);

        int top = y - RADIUS - LINE - 6;
        Heading holds = ship.heldTo();
        Component held = !ship.assist() ? Component.translatable("hud.worldengine.hold.off") : name(holds);
        int wide = font.width(held);
        if (holds != Heading.NONE) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, icon(holds, true), x - wide / 2 - ICON - 1, top - 2, ICON, ICON,
                    colour(holds));
        }
        graphics.text(font, held, x - wide / 2 + 2, top, ship.assist() ? holds == Heading.NONE ? LABEL : colour(holds)
                : BAD, true);

        top = stages(graphics, font, ship, right - WIDE, top - 5);
        burn(graphics, font, right - WIDE, top);
    }

    private static void ball(GuiGraphicsExtractor graphics, BallView view, int x, int y) {
        GuiMesh mesh = new GuiMesh(x - RADIUS - 3, y - RADIUS - 3, 2 * RADIUS + 6, 2 * RADIUS + 6);
        int rows = 180 / HIGH;
        int columns = 360 / ALONG;
        Vector3d[][] places = new Vector3d[rows + 1][columns + 1];
        for (int row = 0; row <= rows; row++) {
            for (int column = 0; column <= columns; column++) {
                places[row][column] = view.place(view.way(Math.toRadians(column * ALONG),
                        Math.toRadians(90 - row * HIGH)));
            }
        }
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                Vector3d[] corners = {places[row][column], places[row + 1][column], places[row + 1][column + 1],
                    places[row][column + 1]};
                if (corners[0].z > 0 || corners[1].z > 0 || corners[2].z > 0 || corners[3].z > 0) {
                    boolean sky = row < rows / 2;
                    corner(mesh, x, y, corners[0], shade(sky, row, corners[0]));
                    corner(mesh, x, y, corners[1], shade(sky, row + 1, corners[1]));
                    corner(mesh, x, y, corners[2], shade(sky, row + 1, corners[2]));
                    corner(mesh, x, y, corners[3], shade(sky, row, corners[3]));
                }
            }
        }
        for (int row = 30 / HIGH; row < rows; row += 30 / HIGH) {
            for (int column = 0; column < columns; column++) {
                boolean horizon = 2 * row == rows;
                line(mesh, x, y, places[row][column], places[row][column + 1], horizon ? 1.2 : 0.7,
                        horizon ? HORIZON : GRID);
            }
        }
        for (int column = 0; column < columns; column += 45 / ALONG) {
            // Not all of them go to where they meet.
            int from = column % (90 / ALONG) == 0 ? 0 : 30 / HIGH;
            for (int row = from; row < rows - from; row++) {
                line(mesh, x, y, places[row][column], places[row + 1][column], 0.7, GRID);
            }
        }
        mesh.ring(x, y, RADIUS - 0.7, RADIUS + 2, 0, 2 * Math.PI, RIM);
        graphics.guiRenderState.addGuiElement(mesh);

        Font font = Minecraft.getInstance().font;
        for (int side = 0; side < 4; side++) {
            for (int pitch : new int[] {-45, 0, 45}) {
                Vector3d at = view.place(view.way(side * Math.PI / 2, Math.toRadians(pitch)));
                if (at.z > 0.35) {
                    graphics.centeredText(font, "NESW".substring(side, side + 1), (int) Math.round(x + RADIUS * at.x),
                            (int) Math.round(y - RADIUS * at.y) - 4, VALUE);
                }
            }
        }
        for (Heading heading : List.of(Heading.INWARDS, Heading.OUTWARDS, Heading.ANTINORMAL, Heading.NORMAL,
                Heading.RETROGRADE, Heading.PROGRADE)) {
            mark(graphics, view, view.ways().way(heading), heading, x, y);
        }
        mark(graphics, view, PlannedBurn.way(), Heading.FIXED, x, y);

        GuiMesh nose = new GuiMesh(x - 14, y - 4, 28, 12);
        for (int[] line : new int[][] {{-13, 0, -6, 0}, {-6, 0, 0, 5}, {0, 5, 6, 0}, {6, 0, 13, 0}}) {
            nose.line(x + line[0], y + line[1], x + line[2], y + line[3], 3, 0xC0000000);
        }
        for (int[] line : new int[][] {{-13, 0, -6, 0}, {-6, 0, 0, 5}, {0, 5, 6, 0}, {6, 0, 13, 0}}) {
            nose.line(x + line[0], y + line[1], x + line[2], y + line[3], 1.4, NOSE);
        }
        nose.line(x - 1, y, x + 1, y, 2, NOSE);
        graphics.nextStratum();
        graphics.guiRenderState.addGuiElement(nose);
    }

    /** The colour of the ball at the end of {@code row}: darker towards its rim. */
    private static int shade(boolean sky, int row, Vector3d at) {
        float high = Math.abs(90 - row * HIGH) / 90F;
        float light = (float) (0.55 + 0.45 * Math.max(0, at.z));
        return ARGB.scaleRGB(ARGB.srgbLerp(high, sky ? SKY : GROUND, sky ? ZENITH : NADIR), light);
    }

    /** What is just behind the rim is drawn at it. */
    private static void corner(GuiMesh mesh, int x, int y, Vector3d at, int colour) {
        double off = at.z >= 0 ? 1 : 1 / Math.max(Math.hypot(at.x, at.y), 1.0e-6);
        mesh.corner(x + RADIUS * at.x * off, y - RADIUS * at.y * off, colour);
    }

    private static void line(GuiMesh mesh, int x, int y, Vector3d from, Vector3d to, double wide, int colour) {
        if (from.z > 0 && to.z > 0) {
            mesh.line(x + RADIUS * from.x, y - RADIUS * from.y, x + RADIUS * to.x, y - RADIUS * to.y, wide, colour);
        }
    }

    private static void mark(GuiGraphicsExtractor graphics, BallView view, Vector3d way, Heading heading, int x, int y) {
        Vector3d at = way == null ? null : view.place(way);
        if (at != null && at.z > SHOWN) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, icon(heading, true), (int) Math.round(x + RADIUS * at.x
                    - ICON / 2.0), (int) Math.round(y - RADIUS * at.y - ICON / 2.0), ICON, ICON, colour(heading));
        }
    }

    /** What is left in each stage, the present one at the bottom, if there is more than one; returns where they begin. */
    private static int stages(GuiGraphicsExtractor graphics, Font font, ClientShip ship, int x, int bottom) {
        List<StagePlan.Stage> stages = ship.stages();
        if (stages.size() < 2) {
            return bottom;
        }
        int top = bottom - stages.size() * LINE - 4;
        graphics.fill(x, top, x + WIDE, bottom, BACK);
        for (int i = 0; i < stages.size(); i++) {
            StagePlan.Stage stage = stages.get(i);
            int y = bottom - 2 - (i + 1) * LINE + 1;
            int colour = i == 0 ? VALUE : LABEL;
            graphics.text(font, Integer.toString(stages.size() - i), x + 4, y, colour, false);
            graphics.fill(x + 13, y + 1, x + 37, y + 7, RIM);
            graphics.fill(x + 13, y + 1, x + 13 + Math.round(24 * stage.left() / 100F), y + 7, i == 0 ? BAR
                    : ARGB.multiplyAlpha(BAR, 0.6F));
            String speed = stage.speed() + " m/s";
            graphics.text(font, speed, x + 87 - font.width(speed), y, colour, false);
            String time = OrbitReadout.time(stage.seconds());
            graphics.text(font, time, x + WIDE - 4 - font.width(time), y, colour, false);
        }
        return top - 3;
    }

    /** What there is to say of the planned burn. */
    private static void burn(GuiGraphicsExtractor graphics, Font font, int x, int bottom) {
        PlannedBurn.State burn = PlannedBurn.state();
        if (burn == null) {
            return;
        }
        List<Component> lines = new ArrayList<>();
        // Half of it before the time it is planned for, and half after it, comes closest to one that takes no time.
        double begins = burn.begins();
        lines.add(begins > 0.5 ? Component.translatable("hud.worldengine.burn.in", OrbitReadout.time(begins))
                : Component.translatable("hud.worldengine.burn.now"));
        lines.add(Component.translatable("hud.worldengine.burn.left", String.format(Locale.ROOT, "%.1f", burn.left()),
                burn.seconds() < 1.0e6 ? String.format(Locale.ROOT, "%.1f s", burn.seconds()) : "-"));
        int top = bottom - lines.size() * LINE - 4;
        graphics.fill(x, top, x + WIDE, bottom, BACK);
        graphics.fill(x, top, x + 2, bottom, PlannedBurn.COLOUR);
        for (int i = 0; i < lines.size(); i++) {
            graphics.text(font, lines.get(i), x + 6, top + 3 + i * LINE, begins <= 0.5 ? GOOD : VALUE, false);
        }
    }
}
