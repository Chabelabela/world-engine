package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.content.ParachuteBlock.Canopy;
import io.github.chabelabela.worldengine.ship.fly.PropellantAboard;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.fly.StagePlan;
import io.github.chabelabela.worldengine.ship.nav.Course;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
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
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** What a pilot reads off their ship, at the top left of the screen, where vanilla shows nothing else. */
final class FlightPanel {
    private static final int WIDTH = 124;
    /** With the numbers of an orbit. */
    private static final int WIDE = 158;
    private static final int LINE = 10;
    private static final int BACK = 0xA0101418;
    private static final int LABEL = 0xFF9AA4AE;
    private static final int VALUE = 0xFFFFFFFF;
    private static final int GOOD = 0xFF7BD88F;
    private static final int BAD = 0xFFFF8A65;
    private static final int THROTTLE = 0xFFE88632;
    private static final int WARM = 0xFFFFC857;
    private static final int BURNS = 0xFFFF4D3D;
    /** Skin colder than this, in kelvin, is nothing to tell a pilot of. */
    private static final int HOT = 400;
    /** Of all it could displace, a ship under water displaces this share or more. */
    private static final double UNDER = 0.98;

    private record Line(Component label, Component value, int colour) {
        Line(String label, String value, int colour) {
            this(Component.translatable("hud.worldengine." + label), value.startsWith("hud.")
                    ? Component.translatable(value) : Component.literal(value), colour);
        }
    }

    /** So many seconds the pilot is told of the keys. */
    private static final double HINTS = 15;

    private FlightPanel() {
    }

    static void register() {
        HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, WorldEngineMod.id("flight_panel"),
                FlightPanel::draw);
        FlightMarks.register();
    }

    private static void draw(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientShip ship = PilotSeat.ship();
        if (ship == null || minecraft.level == null || minecraft.gui.hud.getDebugOverlay().showDebugScreen()) {
            return;
        }
        Navigator.Fix fix = Navigator.fix(delta.getGameTimeDeltaPartialTick(true));
        Course course = Navigator.course();
        boolean space = fix != null && OrbitReadout.matters(fix, course);
        List<Line> lines = lines(ship, minecraft.level, fix != null && fix.orbiting() ? fix : null);
        if (space && course != null) {
            add(lines, OrbitReadout.orbit(fix, course));
        }
        int width = space ? WIDE : WIDTH;
        Font font = minecraft.font;
        int height = lines.size() * LINE + 6;
        int x = 4;
        int y = 4;
        graphics.fill(x, y, x + width, y + height, BACK);
        // The throttle's lever.
        graphics.fill(x + 4, y + 4, x + 8, y + height - 4, 0xFF2C2F34);
        // From its zero: at the bottom or, with propellers, which can go astern, in the middle.
        boolean astern = !ship.parts.propellers().isEmpty();
        int full = astern ? (height - 8) / 2 : height - 8;
        int zero = y + 4 + full;
        int lever = zero - Math.round(full * ship.throttle());
        graphics.fill(x + 4, Math.min(zero, lever), x + 8, Math.max(zero, lever), THROTTLE);
        if (astern) {
            graphics.fill(x + 3, zero, x + 9, zero + 1, LABEL);
        }
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            int at = y + 4 + i * LINE;
            graphics.text(font, line.label, x + 13, at, LABEL, false);
            graphics.text(font, line.value, x + width - 4 - font.width(line.value), at, line.colour, false);
        }
        hints(graphics, font, ship, x, y + height + 4);
        if (fix != null && NavBall.matters(ship)) {
            NavBall.draw(graphics, fix, ship, delta.getGameTimeDeltaPartialTick(true));
        }
        HoldRing.draw(graphics, ship);
    }

    /** For a while after they sat down, the pilot sees which keys do what in this ship. */
    private static void hints(GuiGraphicsExtractor graphics, Font font, ClientShip ship, int x, int y) {
        double since = PilotSeat.satFor();
        if (since > HINTS) {
            return;
        }
        float shown = (float) Math.min(1, HINTS - since);
        for (PilotSeat.Hint hint : PilotSeat.hints(ship)) {
            Component name = hint.key();
            int wide = Math.max(font.width(name) + 6, 18);
            graphics.fill(x, y, x + wide, y + LINE + 1, ARGB.multiplyAlpha(BACK, shown));
            graphics.text(font, name, x + (wide - font.width(name)) / 2, y + 2, ARGB.multiplyAlpha(VALUE, shown), false);
            graphics.text(font, hint.what(), x + wide + 4, y + 2, ARGB.multiplyAlpha(VALUE, shown), true);
            y += LINE + 2;
        }
    }

    private static void add(List<Line> lines, List<OrbitReadout.Line> more) {
        for (OrbitReadout.Line line : more) {
            lines.add(new Line(line.label(), line.value(), line.good() ? GOOD : line.bad() ? BAD : VALUE));
        }
    }

    /** What there is to say of {@code ship}; {@code orbit} is where it is in orbit, or null. */
    private static List<Line> lines(ClientShip ship, ClientLevel level, Navigator.Fix orbit) {
        List<Line> lines = new ArrayList<>();
        ShipParts parts = ship.parts;
        lines.add(new Line("throttle", number("%.0f %%", ship.throttle() * 100), VALUE));
        if (orbit != null) {
            add(lines, OrbitReadout.place(orbit));
            lines.add(new Line("mass", number("%.1f t", ship.mass() / 1000), VALUE));
            propellant(lines, ship);
            stages(lines, ship);
            skin(lines, ship);
            strain(lines, ship);
            lines.add(assist(ship));
            return lines;
        }
        Vec3 velocity = ship.velocity();
        lines.add(new Line("speed", number("%.1f m/s", velocity.length()), VALUE));
        double climb = Math.abs(velocity.y) < 0.05 ? 0 : velocity.y;
        lines.add(new Line("climb", number(climb == 0 ? "%.1f m/s" : "%+.1f m/s", climb), climb < -10 ? BAD : VALUE));
        ShipPayloads.Gauges water = ship.gauges();
        boolean afloat = water != null && water.displaced() > 0 && !Float.isNaN(water.surface());
        if (afloat) {
            PoseTrack.Pose pose = ship.track.at(1);
            if (water.displaced() < UNDER * water.capacity()) {
                lines.add(new Line("draught", number("%.1f m", water.surface() - ship.worldBox(pose)[1]), VALUE));
            } else {
                lines.add(new Line("depth", number("%.1f m", water.surface()
                        - ship.frame().toWorld(ship.box().getCenter()).y), VALUE));
            }
        } else {
            double height = height(ship, level);
            lines.add(new Line("height", Double.isNaN(height) ? "-" : number("%.0f m", height), VALUE));
        }
        double mass = ship.mass() + (water == null ? 0 : water.ballast() + 1000 * water.aboard());
        double weight = mass * ship.gravity();
        if (weight > 0 && (!parts.thrusters().isEmpty() || parts.propellers().isEmpty())) {
            // What all that pushes it up could do here at full throttle, against what has to be lifted. A plane has
            // nothing that does, but wings.
            double pressure = water == null ? 0 : water.pressure();
            boolean lifts = parts.lit().stream().anyMatch(t -> t.nozzle() == Direction.DOWN);
            double push = !lifts ? parts.thrust(1, pressure).length() : parts.lit().stream()
                    .filter(t -> t.nozzle() == Direction.DOWN).mapToDouble(t -> t.engine().push(pressure)).sum();
            lines.add(new Line("lift", number("%.2f", push / weight), !lifts ? VALUE : push > weight ? GOOD : BAD));
        }
        lines.add(new Line("mass", number("%.1f t", mass / 1000), VALUE));
        propellant(lines, ship);
        stages(lines, ship);
        skin(lines, ship);
        strain(lines, ship);
        if (water != null && water.aboard() >= 0.05) {
            lines.add(new Line("aboard", number("%.1f t", water.aboard()), BAD));
        }
        if (parts.ballastTanks() > 0) {
            lines.add(parts.pumps() == 0 ? new Line("tanks", "hud.worldengine.no_pumps", BAD) : new Line("tanks",
                    number("%.0f %%", water == null ? 0 : 100 * water.ballast() / (parts.ballastTanks() * ShipParts.TANK)),
                    VALUE));
            if (water != null && water.capacity() > 0) {
                // What lifts it when it is wholly under water: it goes down once this is below nothing.
                lines.add(new Line("buoyancy", number("%+.1f t", water.capacity() - mass / 1000), VALUE));
            }
        }
        // Assist works all that turns a ship, and the tanks of one that dives; a boat needs neither.
        if (parts.steers() || parts.ballastTanks() > 0 || parts.propellers().isEmpty()) {
            lines.add(assist(ship));
        }
        return lines;
    }

    /**
     * What is left to burn for the engines that don't wait for their stage, and how much that can change the ship's speed
     * in a vacuum.
     */
    private static void propellant(List<Line> lines, ClientShip ship) {
        ShipParts parts = ship.parts;
        if (parts.thrusters().isEmpty() && parts.jets().isEmpty()) {
            return;
        }
        if (parts.endless()) {
            lines.add(new Line("propellant", "hud.worldengine.endless", GOOD));
            return;
        }
        double full = PropellantAboard.usableIn(parts, parts.drawnFrom());
        if (full <= 0) {
            lines.add(new Line("propellant", "hud.worldengine.no_tanks", BAD));
            return;
        }
        ShipPayloads.Gauges gauges = ship.gauges();
        double left = gauges == null ? 0 : gauges.propellant();
        lines.add(new Line("propellant", number("%.0f %%", 100 * left / full), left < 0.1 * full ? BAD : VALUE));
        // All thrusters together, each with its share of what is burnt.
        double push = parts.lit().stream().mapToDouble(t -> t.engine().push).sum();
        double flow = parts.lit().stream().mapToDouble(t -> t.engine().flow()).sum();
        if (!ship.stages().isEmpty()) {
            lines.add(new Line("reserve", number("%.0f m/s", ship.stages().stream().mapToInt(StagePlan.Stage::speed)
                    .sum()), VALUE));
        } else if (flow > 0 && ship.mass() > left) {
            lines.add(new Line("reserve", number("%.0f m/s", push / flow * Math.log(ship.mass()
                    / (ship.mass() - left))), VALUE));
        }
    }

    /** How many times the pilot can drop something. */
    private static void stages(List<Line> lines, ClientShip ship) {
        int left = ship.parts.stages().left();
        if (left > 0 && ship.stages().isEmpty()) {
            lines.add(new Line("stages", Integer.toString(left), VALUE));
        }
        for (Canopy canopy : List.of(Canopy.OPEN, Canopy.READY, Canopy.PACKED)) {
            int those = ship.parts.parachutes(canopy);
            if (those > 0) {
                lines.add(new Line(Component.translatable("hud.worldengine.parachutes"), Component.translatable(
                        "hud.worldengine.parachutes." + canopy.getSerializedName(), those), canopy == Canopy.PACKED ? VALUE
                        : canopy == Canopy.READY ? WARM : GOOD));
                return;
            }
        }
    }

    /** How hot its skin is, once that is worth knowing. */
    private static void skin(List<Line> lines, ClientShip ship) {
        ShipPayloads.Slipstream air = ship.air.told();
        if (air != null && 10 * air.hottest() >= HOT) {
            lines.add(new Line("skin", number("%,.0f K", 10 * air.hottest()), air.strain() >= 100 ? BURNS
                    : air.strain() >= 80 ? WARM : VALUE));
        }
    }

    /** How close its weakest joint is to tearing, once that is worth knowing. */
    private static void strain(List<Line> lines, ClientShip ship) {
        int strain = ship.strain();
        if (strain > 0) {
            lines.add(new Line("strain", number("%.0f %%", strain), strain >= 100 ? BURNS : strain >= 80 ? WARM : VALUE));
        }
    }

    private static Line assist(ClientShip ship) {
        return !ship.parts.steers() && ship.parts.ballastTanks() == 0
                ? new Line("assist", "hud.worldengine.no_wheels", BAD)
                : new Line("assist", ship.assist() ? "hud.worldengine.on" : "hud.worldengine.off",
                        ship.assist() ? GOOD : BAD);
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
