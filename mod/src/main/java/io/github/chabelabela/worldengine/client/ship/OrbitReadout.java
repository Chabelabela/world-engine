package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.nativebridge.Body;
import io.github.chabelabela.worldengine.nativebridge.Conic;
import io.github.chabelabela.worldengine.ship.nav.Course;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.network.chat.Component;

/** The numbers of an orbit, as the flight panel and the map show them (M3d). */
public final class OrbitReadout {
    /** A ship that will get this many metres up has its highest and lowest point shown, on the ground or not. */
    private static final double HIGH = 700;

    /** One line of a panel. */
    public record Line(Component label, Component value, boolean good, boolean bad) {
        Line(String label, String value) {
            this(Component.translatable("hud.worldengine." + label), Component.literal(value), false, false);
        }
    }

    private OrbitReadout() {
    }

    /** Whether the ship gets, or is, so high that its orbit matters. */
    static boolean matters(Navigator.Fix fix, Course course) {
        return fix.orbiting() || fix.altitude() > HIGH
                || course != null && course.path().apoapsis() - fix.about().radius() > HIGH;
    }

    /** Where the ship is, and how fast. */
    public static List<Line> place(Navigator.Fix fix) {
        return List.of(new Line(Component.translatable("hud.worldengine.around"), name(fix.about()), false, false),
                new Line("altitude", metres(fix.altitude())),
                new Line("orbit_speed", String.format(Locale.ROOT, "%.1f m/s", fix.state().speed())),
                new Line("climb", String.format(Locale.ROOT, "%+.1f m/s", fix.climb())));
    }

    /** Where its orbit is highest and lowest, and what will become of it. */
    public static List<Line> orbit(Navigator.Fix fix, Course course) {
        List<Line> lines = new ArrayList<>();
        Conic path = course.path();
        double radius = fix.about().radius();
        lines.add(new Line("apoapsis", path.apoapsis() == Double.POSITIVE_INFINITY ? "∞"
                : height(path.apoapsis() - radius, path.untilApoapsis(), course)));
        double low = path.periapsis() - radius;
        lines.add(new Line(Component.translatable("hud.worldengine.periapsis"),
                Component.literal(height(low, path.untilPeriapsis(), course)), low > 0, low <= 0));
        if (course.end() == Course.End.GROUND) {
            lines.add(new Line(Component.translatable("hud.worldengine.ground"), Component.literal(time(course.after())),
                    false, true));
        } else if (course.end() == Course.End.SPHERE) {
            Body into = WorldEngineMod.core().orbits().body(course.into());
            lines.add(new Line(name(into), Component.literal(time(course.after())), false, false));
        } else if (course.closed()) {
            lines.add(new Line("period", time(path.period())));
        }
        if (fix.warp() != 1) {
            lines.add(new Line("warp", String.format(Locale.ROOT, fix.warp() < 10 && fix.warp() % 1 != 0 ? "×%.1f"
                    : "×%.0f", fix.warp())));
        }
        return lines;
    }

    private static String height(double metres, double until, Course course) {
        return course.reaches(until) ? metres(metres) + "  " + time(until) : metres(metres);
    }

    public static Component name(Body body) {
        return Component.translatable("planet.worldengine." + body.name());
    }

    /** "1,234 m" or "12.34 km": never more than 0.05% off. */
    public static String metres(double metres) {
        return Math.abs(metres) < 9_999.5 ? String.format(Locale.ROOT, "%,.0f m", metres)
                : String.format(Locale.ROOT, "%.2f km", metres / 1_000);
    }

    /** "1:23" or "1:02:03". */
    public static String time(double seconds) {
        if (!(seconds < 1.0e6)) {
            return "-";
        }
        long s = Math.round(seconds);
        return s < 3_600 ? String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d:%02d", s / 3_600, s / 60 % 60, s % 60);
    }
}
