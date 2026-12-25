package io.github.chabelabela.worldengine.gametest.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.chabelabela.worldengine.client.Clock;
import io.github.chabelabela.worldengine.client.far.FarRenderer;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector4d;

/**
 * Records what the player sees frame by frame, some ticks apart (M4f), and finds what pops up in it. Every frame is
 * compared with the one before, moved along: for each pixel, the place on the planet that is seen there is looked for in
 * the last frame. What differs then, on average over a square of {@link #SQUARE} pixels, came or went, or stands out of
 * the ground so much that it moves differently. That goes on from frame to frame, while something that pops up does so
 * in one of them. So a pop is how much more a square changes in a frame than in those before and after it.
 *
 * <p>Two things are measured: how the square's colour changes, on average over it, and how much its pixels do. The second
 * is never nothing, as they don't fall on the same places twice, but it shows what the first can't: that a wood or a
 * slope looks different at once though it is as green as it was. What happens to all of the picture at once, as when it
 * gets darker or whoever sees it is moved, may be too little to be seen in any one square: that is {@link #jump}.
 */
final class Recording {
    private static final int SQUARE = 16;
    /** Numbers for each square: how its three colours change, and how much its pixels do. */
    private static final int NUMBERS = 4;

    /** Where a frame was taken from: on to the screen, and where the planet is. */
    private record Pose(Matrix4d toScreen, Quaterniond toLevel, Vector3d eye) {
    }

    /** A frame's place in the recording, its height in metres above the datum, and how its squares differ from the last. */
    record Frame(int number, double altitude, boolean orbit, float[] changes) {
    }

    /** Something that pops up in a frame, how much (of 255), and where on the screen its square begins. */
    record Pop(Frame frame, double size, int x, int y) {
        @Override
        public String toString() {
            return String.format(Locale.ROOT, "%.1f of 255 in frame %d at %.0f m, %d, %d", size, frame.number,
                    frame.altitude, x, y);
        }
    }

    private final ClientGameTestContext context;
    private final PlanetSpec planet;
    private final double ground;
    private final Path folder;
    private final double start = Clock.seconds();
    final List<Frame> frames = new ArrayList<>();
    private int ticks;
    private int width;
    private int height;
    private int[] last;
    private Pose lastPose;

    /** The ground that is seen is {@code ground} metres above the datum. Frames are kept in {@code folder}, if any. */
    Recording(ClientGameTestContext context, PlanetSpec planet, double ground, Path folder) {
        this.context = context;
        this.planet = planet;
        this.ground = ground;
        this.folder = folder;
        // The frames in between needn't show anything.
        context.runOnClient(minecraft -> {
            FarRenderer.paused = true;
            Clock.recorded = start;
        });
    }

    void end() {
        context.runOnClient(minecraft -> {
            FarRenderer.paused = false;
            Clock.recorded = Double.NaN;
        });
    }

    /** Lets a tick go by, also for whatever fades. */
    void tick() {
        ticks++;
        context.runOnClient(minecraft -> Clock.recorded = start + ticks / 20.0);
        context.waitTick();
    }

    /** How high the camera is above the datum, in metres. */
    double altitude() {
        return context.computeOnClient(minecraft -> sight(minecraft).eye().length() - planet.radius());
    }

    private SpaceView.Sight sight(Minecraft minecraft) {
        SpaceView view = SpaceView.at(minecraft.level, minecraft.gameRenderer.mainCamera().position(), 1);
        return view.sights().get(Planets.ALL.indexOf(planet));
    }

    /** Takes a frame. */
    Frame take(boolean orbit) {
        int[][] taken = new int[1][];
        Pose pose = context.computeOnClient(minecraft -> {
            FarRenderer.paused = false;
            minecraft.gameRenderer.update(DeltaTracker.ONE);
            minecraft.gameRenderer.extract(DeltaTracker.ONE, true);
            minecraft.gameRenderer.render();
            RenderSystem.getDevice().createCommandEncoder().submit();
            FarRenderer.paused = true;
            CameraRenderState camera = minecraft.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
            Matrix4d toScreen = new Matrix4d(camera.projectionMatrix).mul(new Matrix4d(camera.viewRotationMatrix));
            SpaceView.Sight sight = sight(minecraft);
            Screenshot.takeScreenshot(minecraft.gameRenderer.mainRenderTarget(), image -> {
                try (image) {
                    width = image.getWidth();
                    height = image.getHeight();
                    taken[0] = image.getPixels();
                    save(image);
                }
            });
            return new Pose(toScreen, new Quaterniond(sight.toLevel()), new Vector3d(sight.eye()));
        });
        for (int i = 0; context.computeOnClient(minecraft -> taken[0] == null); i++) {
            if (i == 1_000) {
                throw new AssertionError("no picture");
            }
            // It comes once the GPU has drawn it. No tick goes by.
            context.runOnClient(minecraft -> {
                RenderSystem.getDevice().createCommandEncoder().submit();
                RenderSystem.executePendingTasks();
            });
        }
        Frame frame = new Frame(frames.size(), pose.eye.length() - planet.radius(), orbit,
                last == null ? null : changes(taken[0], pose));
        frames.add(frame);
        last = taken[0];
        lastPose = pose;
        return frame;
    }

    private void save(NativeImage image) {
        if (folder == null) {
            return;
        }
        try {
            Files.createDirectories(folder);
            image.writeToFile(folder.resolve(String.format(Locale.ROOT, "%05d.png", frames.size())));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** How each square differs from what was there in the last frame. */
    private float[] changes(int[] now, Pose pose) {
        int across = width / SQUARE;
        int down = height / SQUARE;
        float[] changes = new float[across * down * NUMBERS];
        Matrix4d back = pose.toScreen.invert(new Matrix4d());
        Quaterniond toPlanet = pose.toLevel.conjugate(new Quaterniond());
        double radius = planet.radius() + ground;
        Vector4d corner = new Vector4d();
        Vector3d way = new Vector3d();
        double high = pose.eye.lengthSquared() - radius * radius;
        for (int y = 0; y < down * SQUARE; y++) {
            for (int x = 0; x < across * SQUARE; x++) {
                back.transform(corner.set(2 * (x + 0.5) / width - 1, 1 - 2 * (y + 0.5) / height, 0.5, 1));
                toPlanet.transform(way.set(corner.x, corner.y, corner.z).div(corner.w).normalize());
                double towards = way.dot(pose.eye);
                double under = towards * towards - high;
                if (towards < 0 && under > 0) {
                    // Where that is, from where the last frame was taken.
                    way.mul(-towards - Math.sqrt(under)).add(pose.eye).sub(lastPose.eye);
                }
                lastPose.toLevel.transform(way);
                lastPose.toScreen.transform(corner.set(way.x, way.y, way.z, 1));
                double wasX = (corner.x / corner.w + 1) / 2 * width - 0.5;
                double wasY = (1 - corner.y / corner.w) / 2 * height - 0.5;
                if (corner.w <= 0 || wasX < 0 || wasY < 0 || wasX >= width - 1 || wasY >= height - 1) {
                    continue; // it wasn't in the picture
                }
                int left = (int) wasX;
                int above = (int) wasY;
                double right = wasX - left;
                double below = wasY - above;
                int i = above * width + left;
                int at = (y / SQUARE * across + x / SQUARE) * NUMBERS;
                int color = now[y * width + x];
                double all = 0;
                for (int shift = 0; shift <= 16; shift += 8) {
                    double was = ((last[i] >> shift & 0xFF) * (1 - right) + (last[i + 1] >> shift & 0xFF) * right)
                            * (1 - below)
                            + ((last[i + width] >> shift & 0xFF) * (1 - right) + (last[i + width + 1] >> shift & 0xFF)
                            * right) * below;
                    double change = ((color >> shift & 0xFF) - was) / (SQUARE * SQUARE);
                    changes[at + shift / 8] += (float) change;
                    all += change;
                }
                changes[at + 3] += (float) Math.abs(all / 3);
            }
        }
        return changes;
    }

    /**
     * What pops up, the most first: in colour, or in {@code detail}. The first frames and the last have none to compare
     * with.
     */
    List<Pop> pops(boolean detail) {
        List<Pop> pops = new ArrayList<>();
        int across = width / SQUARE;
        for (int i = 2; i < frames.size() - 1; i++) {
            float[] before = frames.get(i - 1).changes;
            float[] now = frames.get(i).changes;
            float[] after = frames.get(i + 1).changes;
            for (int square = 0; square < now.length / NUMBERS; square++) {
                double size = size(now, square, detail)
                        - Math.max(size(before, square, detail), size(after, square, detail));
                if (size > 1) {
                    pops.add(new Pop(frames.get(i), size, square % across * SQUARE, square / across * SQUARE));
                }
            }
        }
        pops.sort(Comparator.comparingDouble(Pop::size).reversed());
        return pops;
    }

    /** How much more all of the picture changes in a frame than in those before and after it, for the frame's number. */
    double jump(int number) {
        return number < 2 || number > frames.size() - 2 ? 0
                : all(number) - Math.max(all(number - 1), all(number + 1));
    }

    private double all(int number) {
        float[] changes = frames.get(number).changes;
        double sum = 0;
        for (int square = 0; square < changes.length / NUMBERS; square++) {
            sum += size(changes, square, false);
        }
        return sum / (changes.length / NUMBERS);
    }

    private static double size(float[] changes, int square, boolean detail) {
        int at = NUMBERS * square;
        return detail ? changes[at + 3] : Math.max(Math.abs(changes[at]),
                Math.max(Math.abs(changes[at + 1]), Math.abs(changes[at + 2])));
    }
}
