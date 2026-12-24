package io.github.chabelabela.worldengine.client.space;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.ship.Navigator;
import io.github.chabelabela.worldengine.client.ship.OrbitReadout;
import io.github.chabelabela.worldengine.client.ship.PilotSeat;
import io.github.chabelabela.worldengine.nativebridge.Body;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.ship.nav.Course;
import io.github.chabelabela.worldengine.ship.nav.Warps;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.joml.Vector3d;

/**
 * The map (M3d): the planets as they stand, the way of the moon, and where the player's ship is and goes if nobody
 * touches its engines, up to the next body and there. The game goes on behind it, and the pilot's keys still fly.
 */
public final class MapScreen extends Screen {
    private static final int SPACE = 0xFF04060A;
    private static final int COURSE = 0xFF5CC8FF;
    private static final int THEN = 0xFFFFB454;
    private static final int WAY = 0xFF5B6470;
    private static final int SPHERE = 0xFF3A414B;
    private static final int LABEL = 0xFF9AA4AE;
    private static final int VALUE = 0xFFFFFFFF;
    private static final int GOOD = 0xFF7BD88F;
    private static final int BAD = 0xFFFF8A65;
    private static final int PANEL = 0xA0101418;
    private static final int PIECES = 180;
    private static final int ICON = 13;
    private static final int PANEL_WIDTH = 158;
    private static final int LINE = 10;
    /** The farthest and the nearest one can look from, in metres. */
    private static final double FARTHEST = 400_000;
    private static final double NEAREST = 400;
    private static final List<Vector3d> STARS = stars();

    /** A body to be drawn: where it is, and how far it has turned by then. */
    private record Ball(Body body, Vector3d centre, double turned) {
        static Ball of(NativeOrbits orbits, Body body, double planets) {
            return new Ball(body, SpacePlace.centre(orbits, body.index(), planets),
                    2 * Math.PI * ((planets / body.day()) % 1));
        }

        double radius() {
            return body.radius();
        }
    }

    /** What the map is turned about: the ship, or a body by its index. How it is looked at is kept for the next time. */
    private static final int SHIP = -1;
    private static int focus = 0;
    /** The body the ship was at when the map was last looked at. */
    private static int at = 0;
    private static double yaw = 0.9;
    private static double pitch = 0.75;
    private static double distance;

    private final Map<Button, Integer> warps = new LinkedHashMap<>();
    private Button focused;

    public MapScreen() {
        super(Component.translatable("gui.worldengine.map"));
        distance = 0;
    }

    private static List<Vector3d> stars() {
        Random random = new Random(8);
        List<Vector3d> stars = new ArrayList<>();
        for (int i = 0; i < 260; i++) {
            stars.add(new Vector3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize(1e9));
        }
        return stars;
    }

    @Override
    protected void init() {
        warps.clear();
        int x = 4;
        for (int times : Warps.STEPS) {
            int wide = times < 100 ? 26 : 32;
            Button button = Button.builder(Component.literal("×" + times), b -> Navigator.wish(times))
                    .bounds(x, height - 24, wide, 20).build();
            warps.put(addRenderableWidget(button), times);
            x += wide + 2;
        }
        focused = addRenderableWidget(Button.builder(Component.empty(), b -> nextFocus()).bounds(width - 124,
                height - 24, 120, 20).build());
    }

    /** For tests, and the button: turns to the next thing. */
    public void nextFocus() {
        Navigator.Fix fix = Navigator.fix(1);
        int bodies = WorldEngineMod.core().orbits().bodies().size();
        focus = focus + 1 < bodies ? focus + 1 : fix != null && fix.aboard() ? SHIP : 0;
        distance = 0;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ------------------------------------------------------------------------------------------------ hands

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (super.mouseDragged(event, dx, dy)) {
            return true;
        }
        yaw = (yaw - dx * 0.008) % (2 * Math.PI);
        pitch = Mth.clamp(pitch + dy * 0.008, -1.55, 1.55);
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        distance = Mth.clamp(distance * Math.pow(0.85, scrollY), NEAREST, FARTHEST);
        return true;
    }

    /** The keys that fly the ship go on doing so. */
    private boolean flies(KeyEvent event) {
        Navigator.Fix fix = Navigator.fix(1);
        if (fix == null || !fix.flying()) {
            return false;
        }
        Options options = minecraft.options;
        List<KeyMapping> keys = new ArrayList<>(PilotSeat.keys());
        keys.addAll(List.of(options.keyUp, options.keyDown, options.keyLeft, options.keyRight, options.keyJump,
                options.keySprint));
        return keys.stream().anyMatch(key -> key.matches(event));
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (Navigator.mapKey().matches(event)) {
            onClose();
            return true;
        }
        if (flies(event) || Navigator.fasterKey().matches(event) || Navigator.slowerKey().matches(event)) {
            InputConstants.Key key = InputConstants.getKey(event);
            KeyMapping.set(key, true);
            KeyMapping.click(key);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void removed() {
        KeyMapping.releaseAll();
    }

    // ------------------------------------------------------------------------------------------------ the picture

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, SPACE);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        Navigator.Fix fix = Navigator.fix(partialTick);
        if (fix == null) {
            return;
        }
        NativeOrbits orbits = WorldEngineMod.core().orbits();
        Course course = Navigator.course();
        Course then = course == null ? null : course.next(orbits);
        if (at != fix.body()) {
            at = fix.body();
            focus = at;
            distance = 0;
        } else if (focus == SHIP && !fix.aboard()) {
            focus = at;
            distance = 0;
        }
        List<Ball> balls = new ArrayList<>();
        for (Body body : orbits.bodies()) {
            balls.add(Ball.of(orbits, body, fix.clock().planets()));
        }
        Ball here = balls.get(at);
        Vector3d ship = fix.place().add(here.centre());
        // A body the ship gets to is also shown where it will be by then, and that is where it matters.
        Ball meets = then == null || orbits.body(then.body()).parent() < 0 ? null
                : Ball.of(orbits, orbits.body(then.body()), then.clock().planets());
        Ball about = focus == SHIP ? here : meets != null && meets.body().index() == focus ? meets : balls.get(focus);
        boolean fresh = distance == 0;
        if (fresh) {
            distance = fitting(about, fix, course, then);
        }
        MapView view = look(about, ship);
        if (fresh && about == here && view.hides(here.centre(), here.radius(), ship)) {
            yaw = Math.atan2(-fix.state().z(), fix.state().x()) - 0.6;
            view = look(about, ship);
        }
        for (Vector3d star : STARS) {
            MapView.Spot spot = view.spot(star.add(view.eye(), new Vector3d()));
            if (spot != null) {
                graphics.fill((int) spot.x(), (int) spot.y(), (int) spot.x() + 1, (int) spot.y() + 1, 0xFF6F7780);
            }
        }
        if (meets != null) {
            balls.add(meets);
        }
        MapView from = view;
        List<SpaceView.Globe> globes = new ArrayList<>();
        balls.stream().sorted(Comparator.comparingDouble(ball -> -ball.centre().distance(from.eye()))).forEach(ball ->
                globes.add(globe(from, ball)));
        graphics.guiRenderState.addPicturesInPictureState(new MapGlobes.Picture(0, 0, width, height, globes));
        graphics.nextStratum();

        Sketch sketch = new Sketch(graphics, view, balls);
        for (Ball ball : balls) {
            Body body = ball.body();
            if (ball == meets) {
                sketch.sphere(ball.centre(), body.influence(), THEN);
                continue;
            }
            if (body.parent() >= 0) {
                sketch.path(Course.way(orbits, body, fix.clock().planets(), 2 * PIECES),
                        balls.get(body.parent()).centre(), WAY);
                sketch.sphere(ball.centre(), body.influence(), SPHERE);
            }
            sketch.name(ball, LABEL);
        }
        if (course != null) {
            sketch.path(course.line(orbits, PIECES), here.centre(), COURSE);
            sketch.points(course, here, COURSE);
            Vector3d last = course.last(orbits).add(here.centre());
            if (then != null) {
                Ball next = meets == null ? balls.get(then.body()) : meets;
                sketch.path(then.line(orbits, PIECES), next.centre(), THEN);
                sketch.points(then, next, THEN);
                sketch.mark(last, "meets", THEN, OrbitReadout.name(next.body()).copy().append("  "
                        + OrbitReadout.time(course.after())));
            } else if (course.end() == Course.End.GROUND) {
                sketch.mark(last, "meets", BAD, Component.translatable("hud.worldengine.ground").append("  "
                        + OrbitReadout.time(course.after())));
            }
        }
        sketch.mark(ship, "ship", VALUE, null);
        sketch.draw();
        graphics.nextStratum();
        panel(graphics, fix, course);
        for (Map.Entry<Button, Integer> warp : warps.entrySet()) {
            warp.getKey().visible = fix.orbiting();
            warp.getKey().active = fix.flying() && Math.abs(fix.warp() - warp.getValue()) > 0.01;
        }
        focused.setMessage(Component.translatable("gui.worldengine.map.focus", focus == SHIP
                ? Component.translatable("gui.worldengine.map.ship") : OrbitReadout.name(about.body())));
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private MapView look(Ball about, Vector3d ship) {
        return MapView.of(focus == SHIP ? ship : about.centre(), yaw, pitch, distance, about.centre(), about.radius(),
                width, height);
    }

    private static SpaceView.Globe globe(MapView view, Ball ball) {
        return new SpaceView.Globe(ball.body().index(), view.ball(ball.centre(), ball.radius(), ball.turned()),
                SpaceView.sun(ball.turned()), false);
    }

    /** How far away the map is looked at from, so that all that matters is on it. */
    private static double fitting(Ball about, Navigator.Fix fix, Course course, Course then) {
        double wide = 1.3 * about.radius();
        if (focus == SHIP && course != null && course.end() == Course.End.GROUND) {
            wide = 2.5 * Math.max(course.path().apoapsis() - about.radius(), 500);
        } else if (about.body().index() == at) {
            wide = Math.max(wide, 1.15 * fix.state().distance());
            if (course != null && course.apoapsis() != null) {
                wide = Math.max(wide, 1.15 * Math.min(course.path().apoapsis(), 90_000));
            }
        } else if (then != null && then.body() == about.body().index()) {
            wide = Math.max(wide, 1.05 * Math.min(2.5 * then.path().periapsis(), about.body().influence()));
        }
        return Mth.clamp(wide / Math.sin(Math.toRadians(MapView.FOV / 2)), NEAREST, FARTHEST);
    }

    private void panel(GuiGraphicsExtractor graphics, Navigator.Fix fix, Course course) {
        List<OrbitReadout.Line> lines = new ArrayList<>(fix.aboard() ? OrbitReadout.place(fix)
                : OrbitReadout.place(fix).subList(0, 2));
        if (course != null) {
            lines.addAll(OrbitReadout.orbit(fix, course));
        }
        graphics.fill(4, 4, 4 + PANEL_WIDTH, 4 + lines.size() * LINE + 6, PANEL);
        for (int i = 0; i < lines.size(); i++) {
            OrbitReadout.Line line = lines.get(i);
            int y = 8 + i * LINE;
            graphics.text(font, line.label(), 9, y, LABEL, false);
            graphics.text(font, line.value(), PANEL_WIDTH - font.width(line.value()), y,
                    line.good() ? GOOD : line.bad() ? BAD : VALUE, false);
        }
        Component hint = Component.translatable("gui.worldengine.map.hint",
                Navigator.mapKey().getTranslatedKeyMessage());
        graphics.text(font, hint, width - 6 - font.width(hint), 8, LABEL, false);
    }

    /** Draws lines and marks on the map, without what is behind a planet. */
    private final class Sketch {
        private final GuiGraphicsExtractor graphics;
        private final MapView view;
        private final List<Ball> balls;
        private final MapLines lines = new MapLines(width, height);
        /** Marks and texts, which come over the lines. */
        private final List<Runnable> over = new ArrayList<>();
        private final List<ScreenRectangle> texts = new ArrayList<>();

        Sketch(GuiGraphicsExtractor graphics, MapView view, List<Ball> balls) {
            this.graphics = graphics;
            this.view = view;
            this.balls = balls;
        }

        void draw() {
            graphics.guiRenderState.addGuiElement(lines);
            graphics.nextStratum();
            over.forEach(Runnable::run);
        }

        private boolean hidden(Vector3d place, Ball but) {
            for (Ball ball : balls) {
                if (ball != but && view.hides(ball.centre(), ball.radius(), place)) {
                    return true;
                }
            }
            return false;
        }

        /** A line through {@code points}, which are about {@code centre}. */
        void path(List<Vector3d> points, Vector3d centre, int colour) {
            MapView.Spot last = null;
            for (Vector3d point : points) {
                Vector3d place = point.add(centre, new Vector3d());
                MapView.Spot spot = hidden(place, null) ? null : view.spot(place);
                if (last != null && spot != null) {
                    lines.add(last.x(), last.y(), spot.x(), spot.y(), colour);
                }
                last = spot;
            }
        }

        /** The outline of a ball. */
        void sphere(Vector3d centre, double radius, int colour) {
            MapView.Spot middle = view.spot(centre);
            if (middle == null || middle.away() <= radius) {
                return;
            }
            double wide = view.pixels(radius, Math.sqrt(middle.away() * middle.away() - radius * radius));
            if (wide < 4) {
                return;
            }
            for (int i = 0; i < 96; i++) {
                double a = 2 * Math.PI * i / 96;
                double b = 2 * Math.PI * (i + 1) / 96;
                lines.add(middle.x() + wide * Math.cos(a), middle.y() + wide * Math.sin(a),
                        middle.x() + wide * Math.cos(b), middle.y() + wide * Math.sin(b), colour);
            }
        }

        /** The name of a body, below it. */
        void name(Ball ball, int colour) {
            MapView.Spot spot = view.spot(ball.centre());
            if (spot != null && !hidden(ball.centre(), ball)) {
                Component name = OrbitReadout.name(ball.body());
                text(name, (int) spot.x() - font.width(name) / 2,
                        (int) (spot.y() + view.pixels(ball.radius(), spot.away()) + 4), colour);
            }
        }

        /** The highest and lowest point of {@code course} about {@code ball}, as far as it goes there. */
        void points(Course course, Ball ball, int colour) {
            if (course.apoapsis() != null && course.reaches(course.path().untilApoapsis())) {
                mark(course.apoapsis().add(ball.centre()), "apoapsis", colour,
                        Component.literal(OrbitReadout.metres(course.path().apoapsis() - ball.radius())));
            }
            if (course.reaches(course.path().untilPeriapsis())) {
                mark(course.periapsis().add(ball.centre()), "periapsis", colour,
                        Component.literal(OrbitReadout.metres(course.path().periapsis() - ball.radius())));
            }
        }

        void mark(Vector3d place, String icon, int colour, Component text) {
            MapView.Spot spot = hidden(place, null) ? null : view.spot(place);
            if (spot == null || spot.x() < -20 || spot.y() < -20 || spot.x() > width + 20 || spot.y() > height + 20) {
                return;
            }
            Identifier sprite = WorldEngineMod.id("nav/" + icon);
            over.add(() -> graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite,
                    (int) Math.round(spot.x() - ICON / 2.0), (int) Math.round(spot.y() - ICON / 2.0), ICON, ICON,
                    colour));
            if (text != null) {
                text(text, (int) spot.x() + 9, (int) spot.y() - 4, colour);
            }
        }

        /** Below the texts there are already, if it would be on one. */
        private void text(Component text, int x, int y, int colour) {
            ScreenRectangle box = new ScreenRectangle(x, y, font.width(text), LINE);
            while (texts.stream().anyMatch(box::overlaps)) {
                box = new ScreenRectangle(x, box.top() + 1, box.width(), LINE);
            }
            texts.add(box);
            int top = box.top();
            over.add(() -> graphics.text(font, text, x, top, colour, true));
        }
    }
}
