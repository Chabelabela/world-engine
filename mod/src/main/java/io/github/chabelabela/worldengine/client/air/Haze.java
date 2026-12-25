package io.github.chabelabela.worldengine.client.air;

import io.github.chabelabela.worldengine.client.air.Air.Weather;
import io.github.chabelabela.worldengine.client.far.FarTerrain;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.level.Outside;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.Planets;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * The air before Minecraft's own blocks (M4), which have but one fog: a colour, more of it the farther away they are. It
 * is chosen so that where the chunks end they look just like the far ground, which {@link AirRenderer} draws the air
 * before, or like the sky at the horizon if there is none.
 */
public final class Haze {
    /** The ground the fog is chosen for: grass, sand, stone and water are not far from it. */
    private static final Vector3d GROUND = new Vector3d(0.33, 0.40, 0.28);
    /** Metres above the sea of the ground at the edge of the chunks, more or less. */
    private static final double GROUND_HEIGHT = 15;
    /** Beyond it there is nothing to see. */
    private static final float FAR = 1.0e7F;
    /** A fog's colour may be brighter than white, as there is never much of it. */
    private static final double BRIGHTEST = 1.6;

    /** How wet the air at the camera is: 0 under a roof, in the desert less than elsewhere. */
    private static double wet;

    private Haze() {
    }

    /** Fog of {@code color}, of which there is none at the camera and nothing else {@code end} blocks away. */
    public record Fog(Vector3f color, float end) {
    }

    /** Minecraft says how much of its fog of rain there is at the camera. */
    public static void wet(float amount) {
        wet = Math.clamp(amount, 0, 1);
    }

    /** The weather of the air round the camera. */
    static Weather weather(ClientLevel level, Vec3 camera, float partialTick) {
        double low = 1 - Outside.at(level, camera).bare();
        return new Weather(level.getRainLevel(partialTick) * low, wet, level.getThunderLevel(partialTick) * low);
    }

    /** The fog for the chunks round {@code camera}, which end {@code reach} blocks away; null for Minecraft's own. */
    public static Fog at(ClientLevel level, Camera camera, double reach, float partialTick) {
        SpaceView view = SpaceView.at(level, camera.position(), partialTick);
        if (view == null) {
            return null;
        }
        for (SpaceView.Sight sight : view.sights()) {
            Air air = Air.of(Planets.ALL.get(sight.body()));
            if (air != null) {
                Vector3fc ahead = camera.forwardVector();
                return fog(air, sight.toLevel().transform(new Vector3d(sight.eye())), new Vector3d(ahead),
                        sight.toLevel().transform(new Vector3d(sight.sun())),
                        weather(level, camera.position(), partialTick), camera.position().y - LevelShape.SEA_LEVEL,
                        reach, FarTerrain.fills());
            }
        }
        return null;
    }

    /**
     * The fog for chunks that end {@code reach} blocks from {@code eye}, a place from the planet's middle along the
     * level's axes, {@code above} metres above the sea. {@code goesOn} tells whether there is far ground beyond.
     */
    static Fog fog(Air air, Vector3d eye, Vector3d ahead, Vector3d sun, Weather weather, double above, double reach,
            boolean goesOn) {
        double level = Math.hypot(ahead.x, ahead.z);
        Vector3d towards = level > 1.0e-6 ? new Vector3d(ahead.x / level, 0, ahead.z / level) : new Vector3d(1, 0, 0);
        Vector3d way = new Vector3d(towards).mul(reach).add(0, Math.min(GROUND_HEIGHT - above, 0), 0);
        double distance = way.length();
        Air.Seen edge = air.look(eye, way.div(distance), distance, sun, weather);
        double share = 1 - (edge.through().x + edge.through().y + edge.through().z) / 3;
        if (share < 1.0e-4) {
            return new Fog(new Vector3f(), FAR);
        }
        Vector3d color;
        if (goesOn) {
            color = edge.ground(GROUND).fma(share - 1, GROUND).div(share)
                    .max(new Vector3d()).min(new Vector3d(BRIGHTEST));
        } else {
            // The horizon is a bit below, the more so the higher one is.
            double cos = Math.min(air.radius() / eye.length(), 1);
            color = air.look(eye, towards.mul(cos).add(0, -Math.sqrt(1 - cos * cos), 0), 1.0e9, sun, weather).sky();
        }
        return new Fog(new Vector3f(color), (float) Math.min(distance / share, FAR));
    }
}
