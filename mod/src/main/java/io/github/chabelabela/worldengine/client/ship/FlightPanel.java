package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** What a pilot reads off their ship, at the top left of the screen, where vanilla shows nothing else. */
final class FlightPanel {
    private static final int WIDTH = 124;
    private static final int LINE = 10;
    private static final int BACK = 0xA0101418;
    private static final int LABEL = 0xFF9AA4AE;
    private static final int VALUE = 0xFFFFFFFF;
    private static final int GOOD = 0xFF7BD88F;
    private static final int BAD = 0xFFFF8A65;
    private static final int THROTTLE = 0xFFE88632;

    private record Line(String label, String value, int colour) {
    }

    private FlightPanel() {
    }

    static void register() {
        HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, WorldEngineMod.id("flight_panel"),
                FlightPanel::draw);
    }

    private static void draw(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientShip ship = PilotSeat.ship();
        if (ship == null || minecraft.level == null || minecraft.gui.hud.getDebugOverlay().showDebugScreen()) {
            return;
        }
        List<Line> lines = lines(ship, minecraft.level);
        Font font = minecraft.font;
        int height = lines.size() * LINE + 6;
        int x = 4;
        int y = 4;
        graphics.fill(x, y, x + WIDTH, y + height, BACK);
        // The throttle's lever.
        graphics.fill(x + 4, y + 4, x + 8, y + height - 4, 0xFF2C2F34);
        int full = height - 8;
        graphics.fill(x + 4, y + height - 4 - Math.round(full * ship.throttle()), x + 8, y + height - 4, THROTTLE);
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            int at = y + 4 + i * LINE;
            graphics.text(font, Component.translatable("hud.worldengine." + line.label), x + 13, at, LABEL, false);
            Component value = line.value.startsWith("hud.") ? Component.translatable(line.value)
                    : Component.literal(line.value);
            graphics.text(font, value, x + WIDTH - 4 - font.width(value), at, line.colour, false);
        }
    }

    private static List<Line> lines(ClientShip ship, ClientLevel level) {
        List<Line> lines = new ArrayList<>();
        ShipParts parts = ship.parts;
        lines.add(new Line("throttle", number("%.0f %%", ship.throttle() * 100), VALUE));
        Vec3 velocity = ship.velocity();
        lines.add(new Line("speed", number("%.1f m/s", velocity.length()), VALUE));
        double climb = Math.abs(velocity.y) < 0.05 ? 0 : velocity.y;
        lines.add(new Line("climb", number(climb == 0 ? "%.1f m/s" : "%+.1f m/s", climb), climb < -10 ? BAD : VALUE));
        double height = height(ship, level);
        lines.add(new Line("height", Double.isNaN(height) ? "-" : number("%.0f m", height), VALUE));
        double weight = ship.mass() * ship.gravity();
        if (weight > 0) {
            // What all of it that pushes down could do at full throttle, against what has to be lifted.
            double lift = parts.thrusters().stream().filter(t -> t.nozzle().getStepY() < 0).count()
                    * ShipParts.THRUST / weight;
            lines.add(new Line("lift", number("%.2f", lift), lift > 1 ? GOOD : BAD));
        }
        lines.add(new Line("mass", number("%.1f t", ship.mass() / 1000), VALUE));
        lines.add(parts.wheels() == 0 ? new Line("assist", "hud.worldengine.no_wheels", BAD)
                : new Line("assist", ship.assist() ? "hud.worldengine.on" : "hud.worldengine.off",
                        ship.assist() ? GOOD : BAD));
        return lines;
    }

    private static String number(String format, double value) {
        return String.format(Locale.ROOT, format, value);
    }

    /** How far the ship's lowest point is above the ground below its middle, or NaN if that isn't loaded. */
    private static double height(ClientShip ship, ClientLevel level) {
        double[] box = ship.worldBox(ship.track.at(1));
        int x = Mth.floor((box[0] + box[3]) / 2);
        int z = Mth.floor((box[2] + box[5]) / 2);
        if (!level.getChunkSource().hasChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))) {
            return Double.NaN;
        }
        return Math.max(0, box[1] - level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z));
    }
}
