package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.ship.HoldRing;
import io.github.chabelabela.worldengine.client.ship.Navigator;
import io.github.chabelabela.worldengine.client.ship.PlannedBurn;
import io.github.chabelabela.worldengine.client.space.MapScreen;
import io.github.chabelabela.worldengine.nativebridge.Conic;
import io.github.chabelabela.worldengine.nativebridge.Heading;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.ship.CircularOrbit;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.StagePlan;
import io.github.chabelabela.worldengine.ship.nav.Burn;
import io.github.chabelabela.worldengine.ship.nav.Course;
import io.github.chabelabela.worldengine.ship.nav.Ways;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * What a pilot flies by (M5f), with the keys and the mouse: the ball, what the stages are good for, the ring to choose
 * a direction to hold, and a burn that is planned on the map and flown as planned.
 */
public class CockpitClientGameTest extends StageClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = universe()) {
            server = singleplayer.getServer();
            command("gamerule advance_time true");
            context.runOnClient(minecraft -> minecraft.options.renderDistance().set(8));
            build();
            sit();
            onThePad();
            orbit();
            chooses();
            taps();
            plans();
            burns();
        }
    }

    private void onThePad() {
        context.waitTicks(20);
        context.takeScreenshot("worldengine-cockpit-1-pad");
        List<StagePlan.Stage> stages = server.computeOnServer(s -> ship(s).stages());
        WorldEngineMod.LOGGER.info("Cockpit: stages {}", stages);
        check(stages.size() == 3 && stages.stream().allMatch(stage -> stage.speed() > 100 && stage.left() == 100),
                "three stages, all full: " + stages);
        // A rocket that stands on its engines points up.
        check(off(new Vector3d(0, 1, 0)) < 0.01, "its nose is up");
    }

    /** Going round 3.5 km up, a little more on one side, pointing anywhere. */
    private void orbit() {
        server.runOnServer(s -> {
            Quaterniond turn = new Quaterniond().rotateXYZ(0.7, 0.4, 1.1);
            ShipMotion c = CircularOrbit.of(WorldEngineMod.core().orbits().body(0), new Vec3(0.8, 0.36, 0.48), 3_500,
                    new double[] {turn.x, turn.y, turn.z, turn.w});
            ShipHost.of(s.overworld()).putInOrbit(id, 0, new ShipMotion(c.x(), c.y(), c.z(), c.qx(), c.qy(), c.qz(),
                    c.qw(), 1.02 * c.vx(), 1.02 * c.vy(), 1.02 * c.vz(), 0, 0, 0));
        });
        context.waitFor(minecraft -> Navigator.fix(1).orbiting(), TIMEOUT);
        context.waitTicks(20);
    }

    private ShipMotion motion(ShipRecord ship) {
        return ship.orbit() == null ? ship.motion() : ship.inOrbit();
    }

    /** How far the ship's nose is off {@code way}, in radians. */
    private double off(Vector3d way) {
        Vector3d nose = server.computeOnServer(s -> {
            ShipMotion m = motion(ship(s));
            Vec3 at = ship(s).nose();
            return new Quaterniond(m.qx(), m.qy(), m.qz(), m.qw()).transform(new Vector3d(at.x, at.y, at.z));
        });
        return nose.angle(way);
    }

    private Vector3d way(Heading heading) {
        return server.computeOnServer(s -> {
            ShipMotion m = motion(ship(s));
            return Ways.of(new Vector3d(m.x(), m.y(), m.z()), new Vector3d(m.vx(), m.vy(), m.vz())).way(heading);
        });
    }

    private Heading holds() {
        return server.computeOnServer(s -> ship(s).hold().heading());
    }

    /** Opens the ring, moves the mouse {@code (dx, dy)} from its middle, and lets go. */
    private void choose(double dx, double dy, String picture) {
        context.getInput().holdKey(InputConstants.KEY_B);
        context.waitFor(minecraft -> HoldRing.isOpen(), 40);
        context.waitTick();
        context.getInput().moveCursor(0, 0.1); // the game takes no notice of the first move after it grabs the mouse
        context.waitTick();
        context.getInput().moveCursor(dx, dy);
        context.waitTicks(2);
        if (picture != null) {
            context.takeScreenshot(picture);
        }
        context.getInput().releaseKey(InputConstants.KEY_B);
        context.waitTicks(6);
        check(!context.computeOnClient(minecraft -> HoldRing.isOpen()), "the ring is gone");
    }

    private void chooses() {
        float yaw = context.computeOnClient(minecraft -> minecraft.player.getYRot());
        choose(90, 0, "worldengine-cockpit-2-ring");
        check(holds() == Heading.PROGRADE, "prograde is on the right: " + holds());
        check(context.computeOnClient(minecraft -> minecraft.player.getYRot()) == yaw, "the pilot looks where they did");
        context.waitTicks(20);
        context.takeScreenshot("worldengine-cockpit-3-turning");
        context.waitTicks(160);
        double off = off(way(Heading.PROGRADE));
        check(off < 0.03, "it points along: " + off);
        context.takeScreenshot("worldengine-cockpit-4-prograde");
        choose(0, -90, null);
        check(holds() == Heading.OUTWARDS, "outwards is at the top: " + holds());
        context.waitTicks(160);
        off = off(way(Heading.OUTWARDS));
        check(off < 0.03, "it points outwards: " + off);
        // Nothing is planned yet, so there is nothing to choose there.
        choose(70, 70, "worldengine-cockpit-5-nothing-planned");
        check(holds() == Heading.OUTWARDS, "still: " + holds());
    }

    private void taps() {
        for (Heading wanted : new Heading[] {Heading.NONE, Heading.OUTWARDS}) {
            context.getInput().pressKey(InputConstants.KEY_B);
            context.waitTicks(8);
            check(holds() == wanted, "a tap: " + holds() + ", wanted " + wanted);
        }
    }

    private Burn burn() {
        return context.computeOnClient(minecraft -> PlannedBurn.burn());
    }

    private double until() {
        return context.computeOnClient(minecraft -> PlannedBurn.burn().at() - Navigator.fix(1).clock().ships());
    }

    /** Clicks the {@code n}th of the map's buttons that say {@code text}. */
    private void click(String text, int n) {
        double[] at = context.computeOnClient(minecraft -> {
            List<Button> buttons = minecraft.gui.screen().children().stream().filter(Button.class::isInstance)
                    .map(Button.class::cast).filter(b -> b.visible && b.getMessage().getString().equals(text)).toList();
            check(buttons.size() > n, "there is a button " + text);
            double scale = minecraft.getWindow().getGuiScale();
            Button button = buttons.get(n);
            return new double[] {(button.getX() + button.getWidth() / 2.0) * scale,
                (button.getY() + button.getHeight() / 2.0) * scale};
        });
        context.getInput().setCursorPos(at[0], at[1]);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTick();
    }

    private void map() {
        context.getInput().pressKey(InputConstants.KEY_M);
        context.waitForScreen(MapScreen.class);
        context.waitTicks(3);
    }

    /** Forty metres per second along, ten sideways, in half a minute. */
    private void plans() {
        map();
        click("Plan a burn", 0);
        check(burn() != null && burn().change().length() == 0, "planned, but for nothing yet: " + burn());
        for (int i = 0; i < 4; i++) {
            click("+10", 0); // the row of the time has other steps
        }
        for (int i = 0; i < 12; i++) {
            click("+1", 1);
        }
        click("-1", 1);
        click("-1", 1);
        for (int i = 0; until() > 95 && i < 9; i++) {
            click("-60", 0);
        }
        for (int i = 0; until() > 35 && i < 19; i++) {
            click("-5", 0);
        }
        Burn burn = burn();
        check(Math.abs(burn.along() - 40) < 1e-9 && Math.abs(burn.normal() - 10) < 1e-9 && burn.outwards() == 0,
                "as the buttons say: " + burn);
        check(until() > 10 && until() < 36, "soon: " + until());
        context.waitTicks(2);
        context.takeScreenshot("worldengine-cockpit-6-planned");
        // The pilot goes back to their seat; the burn stays planned.
        context.getInput().pressKey(InputConstants.KEY_M);
        context.waitTicks(3);
        check(burn() != null, "still planned");
        choose(70, 70, "worldengine-cockpit-7-to-the-burn");
        check(holds() == Heading.FIXED, "it is to turn there: " + holds());
    }

    /** Burns when the panel says so and for as long, and gets the orbit the map showed. */
    private void burns() {
        Conic planned = context.computeOnClient(minecraft -> PlannedBurn.burn().after(WorldEngineMod.core().orbits(),
                Navigator.fix(1).clock()).path());
        boolean lit = false;
        for (int t = 0; burn() != null; t++) {
            check(t < 1_200, "the burn is done");
            double[] now = context.computeOnClient(minecraft -> {
                Burn burn = PlannedBurn.burn();
                Navigator.Fix fix = Navigator.fix(1);
                return burn == null ? new double[] {0, 0} : new double[] {burn.left(WorldEngineMod.core().orbits(),
                        fix.state(), fix.clock()).length(), burn.at() - fix.clock().ships()};
            });
            if (!lit && now[1] < 2) {
                double off = off(context.computeOnClient(minecraft -> PlannedBurn.burn().change()));
                check(off < 0.03, "it points where the burn is to: " + off);
                context.takeScreenshot("worldengine-cockpit-8-ready");
                context.getInput().holdKey(InputConstants.KEY_SPACE);
                lit = true;
            }
            // Gently, or a tick is worth more than the rest of the burn.
            if (lit && server.computeOnServer(s -> ship(s).throttle()) > 0.1) {
                context.getInput().releaseKey(InputConstants.KEY_SPACE);
            }
            if (lit && now[0] > 0 && now[0] < 1.5) {
                break;
            }
            context.waitTick();
        }
        // Also if the last of it went by in one tick.
        context.getInput().pressKey(InputConstants.KEY_X);
        context.takeScreenshot("worldengine-cockpit-9-burnt");
        context.waitTicks(20);
        Conic real = server.computeOnServer(s -> {
            ShipMotion m = ship(s).inOrbit();
            return WorldEngineMod.core().orbits().conic(0, new SpaceState(m.x(), m.y(), m.z(), m.vx(), m.vy(), m.vz()));
        });
        WorldEngineMod.LOGGER.info("Cockpit: planned {}, flown {}", planned, real);
        check(Math.abs(real.apoapsis() / planned.apoapsis() - 1) < 0.04 && Math.abs(real.periapsis()
                / planned.periapsis() - 1) < 0.02, "the orbit is " + real + ", planned " + planned);
        double tilt = new Vector3d(real.nx(), real.ny(), real.nz()).angle(new Vector3d(planned.nx(), planned.ny(),
                planned.nz()));
        check(tilt < 0.01, "its plane is off by " + tilt);
        Course course = context.computeOnClient(minecraft -> Navigator.course());
        check(course != null && course.end() == Course.End.NONE, "and stays there: " + course);
        map();
        context.takeScreenshot("worldengine-cockpit-10-flown");
        context.getInput().pressKey(InputConstants.KEY_M);
        context.waitTicks(3);
    }
}
