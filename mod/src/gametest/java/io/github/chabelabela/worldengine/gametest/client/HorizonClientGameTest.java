package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.GpuTimes;
import io.github.chabelabela.worldengine.client.WorldEngineDebugEntry;
import io.github.chabelabela.worldengine.client.far.FarRenderer;
import io.github.chabelabela.worldengine.client.far.FarSettings;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.OptionsList;
import net.minecraft.client.gui.components.debug.DebugScreenEntryStatus;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.joml.Vector4d;

/**
 * What a player does with the far terrain (M4f): sets it among the video settings and with a command, and looks at what
 * it costs on the F3 screen. And each planet is where it should be, and as large, seen from the other.
 */
public class HorizonClientGameTest implements FabricClientGameTest {
    private static final int HOME = Planets.ALL.indexOf(Planets.HOME);
    private static final int MOON = Planets.ALL.indexOf(Planets.MOON);
    /** The middle of the moon's face E1. */
    private static final int MOON_X = 106_144;

    private ClientGameTestContext context;
    private TestServerContext server;

    @Override
    public void runTest(ClientGameTestContext context) {
        this.context = context;
        try (TestSingleplayerContext singleplayer = context.worldBuilder()
                .adjustSettings(creator -> {
                    creator.setSeed("worldengine");
                    creator.setWorldType(creator.getNormalPresetList().stream()
                            .filter(type -> type.preset() != null
                                    && type.preset().is(Identifier.fromNamespaceAndPath("worldengine", "universe")))
                            .findFirst().orElseThrow());
                })
                .create()) {
            server = singleplayer.getServer();
            server.runCommand("gamerule send_command_feedback false");
            server.runCommand("gamemode spectator @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("weather clear");
            context.runOnClient(minecraft -> {
                minecraft.options.setCameraType(CameraType.FIRST_PERSON);
                minecraft.options.renderDistance().set(8);
                minecraft.options.cloudStatus().set(CloudStatus.FANCY);
                FarSettings.set(FarSettings.NORMAL);
            });
            server.runCommand("tp @a 0 713 0 40 20");
            FarClientGameTest.settle(context, "horizon");
            costs();
            command();
            button();
            other(MOON, "0 5000 0", "moon-from-home");
            other(HOME, MOON_X + " 800 0", "home-from-moon");
            context.runOnClient(minecraft -> FarSettings.set(FarSettings.OFF));
        }
    }

    /** The F3 screen tells what is drawn, and how long the GPU takes for each part. */
    private void costs() {
        if (context.computeOnClient(minecraft -> !Double.isNaN(GpuTimes.millis(GpuTimes.Part.GROUND)))) {
            throw new AssertionError("the GPU is measured though nobody looks");
        }
        context.runOnClient(minecraft -> {
            if (minecraft.gui.hud.isHidden()) {
                minecraft.gui.hud.toggle(); // by a test before this one
            }
            minecraft.debugEntries.setStatus(WorldEngineDebugEntry.ID, DebugScreenEntryStatus.IN_OVERLAY);
            minecraft.debugEntries.setOverlayVisible(true);
        });
        context.waitFor(minecraft -> {
            for (GpuTimes.Part part : GpuTimes.Part.values()) {
                if (!(GpuTimes.millis(part) > 0)) {
                    return false;
                }
            }
            return true;
        }, 200);
        context.takeScreenshot("worldengine-horizon-f3");
        List<String> lines = context.computeOnClient(minecraft -> WorldEngineDebugEntry.lines());
        WorldEngineMod.LOGGER.info("Horizon: F3 says {}", lines);
        context.runOnClient(minecraft -> {
            minecraft.debugEntries.setStatus(WorldEngineDebugEntry.ID, DebugScreenEntryStatus.NEVER);
            minecraft.debugEntries.setOverlayVisible(false);
        });
        context.waitFor(minecraft -> Double.isNaN(GpuTimes.millis(GpuTimes.Part.GROUND)), 200);
    }

    private void command() {
        for (FarSettings to : new FarSettings[] {FarSettings.OFF, FarSettings.LOW, FarSettings.NORMAL}) {
            context.runOnClient(minecraft -> minecraft.player.connection
                    .sendCommand("farterrain " + to.name().toLowerCase(Locale.ROOT)));
            expect(to, "the command");
        }
        context.runOnClient(minecraft -> minecraft.player.connection.sendCommand("farterrain nonsense"));
        expect(FarSettings.NORMAL, "a wrong command");
        FarClientGameTest.settle(context, "horizon-again");
    }

    /** Clicks the button among the video settings, until all there is to choose has been chosen. */
    private void button() {
        context.setScreen(() -> new VideoSettingsScreen(null, Minecraft.getInstance(), Minecraft.getInstance().options));
        context.waitTicks(2);
        for (FarSettings to : new FarSettings[] {FarSettings.HIGH, FarSettings.OFF, FarSettings.LOW,
            FarSettings.NORMAL}) {
            double[] at = findButton();
            context.getInput().setCursorPos(at[0], at[1]);
            context.waitTick();
            if (to == FarSettings.HIGH) {
                context.waitTicks(20); // for its tooltip
                context.takeScreenshot("worldengine-horizon-settings");
            }
            context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
            expect(to, "the button");
        }
        context.setScreen(() -> null);
    }

    /** Scrolls so that the button can be seen, and tells where in the window it is then. */
    private double[] findButton() {
        context.runOnClient(minecraft -> {
            OptionsList list = list(minecraft);
            list.setScrollAmount(list.scrollAmount() + ((LayoutElement) row(list)).getY() - list.getY()
                    - list.getHeight() / 2.0);
        });
        context.waitTicks(2); // options are laid out as they are drawn
        return context.computeOnClient(minecraft -> {
            AbstractWidget button = button(row(list(minecraft)));
            double scale = minecraft.getWindow().getGuiScale();
            return new double[] {(button.getX() + button.getWidth() / 2.0) * scale,
                (button.getY() + button.getHeight() / 2.0) * scale};
        });
    }

    private static OptionsList list(Minecraft minecraft) {
        return (OptionsList) minecraft.gui.screen().children().stream()
                .filter(child -> child instanceof OptionsList).findFirst().orElseThrow();
    }

    private static GuiEventListener row(OptionsList list) {
        for (GuiEventListener row : list.children()) {
            if (button(row) != null) {
                return row;
            }
        }
        throw new AssertionError("there is no button for the far terrain");
    }

    private static AbstractWidget button(GuiEventListener row) {
        for (GuiEventListener option : ((ContainerEventHandler) row).children()) {
            if (option instanceof CycleButton<?> button
                    && button.getMessage().getString().startsWith("Far Terrain")) {
                return button;
            }
        }
        return null;
    }

    private void expect(FarSettings to, String what) {
        context.waitTicks(2);
        FarSettings now = context.computeOnClient(minecraft -> FarSettings.get());
        if (now != to) {
            throw new AssertionError(what + " should have set " + to + ", but it is " + now);
        }
    }

    /** From {@code place}, at a time when it is high up, the other planet is drawn: all of its disc, and nothing else. */
    private void other(int body, String place, String name) {
        PlanetSpec planet = Planets.ALL.get(body);
        Vector3d way = null;
        for (int time = 0; time < 24_000 && (way == null || way.y < 0.35 * way.length()); time += 1_000) {
            server.runCommand("time set " + time);
            server.runCommand("tp @a " + place + " 0 0");
            context.waitTicks(5);
            way = context.computeOnClient(minecraft -> towards(minecraft, body));
        }
        if (way.y < 0.35 * way.length()) {
            throw new AssertionError(name + ": it never rises: " + way);
        }
        Vector3d to = way;
        double yaw = Math.toDegrees(Math.atan2(-to.x, to.z));
        double pitch = -Math.toDegrees(Math.asin(to.y / to.length()));
        server.runCommand("tp @a " + place + " " + yaw + " " + pitch);
        FarClientGameTest.settle(context, name);
        context.takeScreenshot("worldengine-horizon-" + name);
        BufferedImage image = FarClientGameTest.read(FarClientGameTest.marked(context, name));
        Vector4d middle = context.computeOnClient(minecraft -> {
            CameraRenderState camera = minecraft.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
            Vector3d now = towards(minecraft, body);
            return new Matrix4d(camera.projectionMatrix).mul(new Matrix4d(camera.viewRotationMatrix))
                    .transform(new Vector4d(now, 1));
        });
        double x = (middle.x / middle.w + 1) / 2 * image.getWidth();
        double y = (1 - middle.y / middle.w) / 2 * image.getHeight();
        double tall = context.computeOnClient(minecraft -> (double) minecraft.gameRenderer.gameRenderState()
                .levelRenderState.cameraRenderState.projectionMatrix.m11()) / 2 * image.getHeight();
        double sin = planet.radius() / to.length();
        double radius = sin / Math.sqrt(1 - sin * sin) * tall;
        int gaps = 0;
        int beside = 0;
        int inside = 0;
        for (int py = 0; py < image.getHeight(); py++) {
            for (int px = 0; px < image.getWidth(); px++) {
                double away = Math.hypot(px + 0.5 - x, py + 0.5 - y);
                boolean sky = FarClientGameTest.sky(image, px, py);
                if (away < radius * 0.98 - 1) {
                    inside++;
                    gaps += sky ? 1 : 0;
                } else if (away > radius * 1.06 + 1.5 && away < radius * 1.5 + 10) {
                    beside += sky ? 0 : 1;
                }
            }
        }
        WorldEngineMod.LOGGER.info("Horizon {}: {} km away, a disc of {} pixels across at {}, {}: {} pixels in it, {} of "
                + "them empty, {} beside it that aren't", name, to.length() / 1_000, 2 * radius, x, y, inside, gaps,
                beside);
        if (inside < 50 || gaps > 0 || beside > 0) {
            throw new AssertionError(name + ": the other planet isn't where or as large as it should be");
        }
        int[] drawn = context.computeOnClient(minecraft -> FarRenderer.drawn());
        WorldEngineMod.LOGGER.info("Horizon {}: {} quads in {} draws", name, drawn[1], drawn[2]);
    }

    /** From the camera to the middle of a planet, along the level's axes. */
    private static Vector3d towards(Minecraft minecraft, int body) {
        SpaceView view = SpaceView.at(minecraft.level, minecraft.gameRenderer.mainCamera().position(), 1);
        SpaceView.Sight sight = view.sights().stream().filter(one -> one.body() == body).findFirst().orElseThrow();
        return sight.toLevel().transform(new Vector3d(sight.eye()).negate());
    }
}
