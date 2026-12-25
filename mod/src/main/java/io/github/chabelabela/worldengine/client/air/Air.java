package io.github.chabelabela.worldengine.client.air;

import io.github.chabelabela.worldengine.planet.PlanetSpec;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * The air round a planet, as light sees it (M4): the sunlight it scatters into the eye, and how much of what is behind
 * it comes through. {@code shaders/include/air.glsl} works out the same for each pixel; this is for the few places where
 * the game itself has to know.
 *
 * <p>Air gets thinner with height much faster than on Earth, in proportion to the planet's size, and is as much
 * denser: so from the ground the sky is as blue as Earth's.
 *
 * @param radius of the planet, in metres
 * @param height metres in which the air gets e times thinner
 * @param dustHeight the same for dust and drops
 * @param scatter how much of the light a metre of the air at sea level scatters: red, green and blue
 * @param toSun how much a metre of it takes from sunlight on its way; more, for sunsets as red as on Earth, whose air
 *     sunlight crosses for much longer
 * @param dust how much of the light a metre of dust scatters
 */
public record Air(double radius, double height, double dustHeight, Vector3dc scatter, Vector3dc toSun, double dust) {
    /** The air ends this many of its heights up. */
    static final double TOP = 8;
    /** Of the light that dust takes away, this much more than it scatters. */
    static final double DUST_TAKES = 1.1;
    /** How much dust scatters forwards. */
    static final double FORWARDS = 0.76;
    static final double SUN = 30;
    /** What the air shines with by itself, for nights that aren't quite black. */
    static final Vector3dc GLOW = new Vector3d(0.0011, 0.0014, 0.005);
    /** How much more dust, or drops, there is in the rain. */
    private static final double WET = 0.16;
    private static final int STEPS = 16;
    /** Metres to either side that the planet's shadow fades over: the sun isn't a point, and air bends its light. */
    private static final double EDGE = 60;

    /**
     * The weather: how grey the sky is, how wet the air here (none under a roof), how much thunder there is; 0 to 1
     * each.
     */
    public record Weather(double grey, double wet, double thunder) {
        public static final Weather CLEAR = new Weather(0, 0, 0);
    }

    /**
     * What the air does to what is behind it: the light it adds, and how much of the light from behind comes through, in
     * red, green and blue.
     */
    public record Seen(Vector3d light, Vector3d through) {
        /** The colour of the sky, with nothing but black behind it. */
        public Vector3d sky() {
            return display(light);
        }

        /** What is seen of ground of a {@code color}, as it is on the screen. */
        public Vector3d ground(Vector3dc color) {
            Vector3d thickness = new Vector3d(1).sub(through).max(new Vector3d(1.0e-6));
            return display(light.div(thickness, new Vector3d())).mul(thickness).fma(1, through.mul(color,
                    new Vector3d()));
        }
    }

    /** The air of {@code planet}, or null if it has none. */
    public static Air of(PlanetSpec planet) {
        if (!planet.hasAir()) {
            return null;
        }
        double height = planet.radius() / 35;
        Vector3d scatter = new Vector3d(0.032, 0.090, 0.28).div(height);
        Vector3d toSun = new Vector3d(0, 0.17, 0).div(height).add(scatter.mul(2.2, new Vector3d()));
        return new Air(planet.radius(), height, height / 4, scatter, toSun, 0.012 / (height / 4));
    }

    double top() {
        return radius + TOP * height;
    }

    /** How much of the light a metre of dust scatters in {@code weather}. */
    double dust(Weather weather) {
        return dust + WET * weather.wet / dustHeight;
    }

    /** How much dust scatters forwards in {@code weather}. */
    static double forwards(Weather weather) {
        return FORWARDS * (1 - weather.wet);
    }

    /**
     * What is seen {@code distance} metres far in {@code direction} from {@code eye}, a place from the planet's middle.
     * Directions are of length 1, along the same axes.
     */
    public Seen look(Vector3dc eye, Vector3dc direction, double distance, Vector3dc sun, Weather weather) {
        double along = direction.dot(eye);
        double beside = new Vector3d(eye).fma(-along, direction).lengthSquared();
        double half = Math.sqrt(Math.max(top() * top() - beside, 0));
        double from = Math.max(-along - half, 0);
        double to = Math.max(Math.min(-along + half, distance), from);
        boolean within = eye.lengthSquared() < top() * top();

        double turn = direction.dot(sun);
        double byAir = 3 / (16 * Math.PI) * (1 + turn * turn);
        double g = forwards(weather);
        double byDust = 3 / (8 * Math.PI) * (1 - g * g) * (1 + turn * turn)
                / ((2 + g * g) * Math.pow(1 + g * g - 2 * g * turn, 1.5));
        double dusty = dust(weather);
        Vector3d light = new Vector3d();
        Vector3d through = new Vector3d(1);
        double last = from;
        for (int i = 1; i <= STEPS; i++) {
            double part = (double) i / STEPS;
            double next = from + (to - from) * (within ? part * part : part);
            double step = next - last;
            Vector3d place = new Vector3d(eye).fma((last + next) / 2, direction);
            last = next;
            double up = Math.max(place.length() - radius, 0);
            double air = density(up / height) * step;
            double dustHere = Math.exp(-up / dustHeight) * dusty * step;
            Vector3d depth = toSun(place, sun, dusty);
            double day = dayAt(place, sun, Math.max(EDGE, step));
            for (int c = 0; c < 3; c++) {
                double scattered = scatter.get(c) * air;
                double lost = scattered + dustHere * DUST_TAKES;
                double kept = Math.exp(-lost);
                double direct = Math.exp(-depth.get(c)) * day;
                // What has been scattered before comes from everywhere, and has lost less on the way.
                double around = 0.5 / (4 * Math.PI) * Math.exp(-0.25 * depth.get(c)) * day;
                double added = scattered * (byAir * direct + around) + dustHere * (byDust * direct + around);
                light.setComponent(c, light.get(c)
                        + through.get(c) * added * (lost > 1.0e-9 ? (1 - kept) / lost : 1));
                through.setComponent(c, through.get(c) * kept);
            }
        }
        light.mul(SUN * (1 - 0.8 * weather.grey) * (1 - 0.5 * weather.thunder));
        Vector3d grey = new Vector3d(0.95, 0.98, 1.08).mul(light.dot(0.25, 0.6, 0.15));
        light.lerp(grey, 0.85 * weather.grey);
        light.add(new Vector3d(1).sub(through).mul(GLOW));
        return new Seen(light, through);
    }

    private static double density(double up) {
        double end = Math.exp(-TOP);
        return Math.max(Math.exp(-up) - end, 0) / (1 - end);
    }

    /**
     * How much of the sun is seen from {@code place} past the planet, whose shadow has an edge {@code edge} metres to
     * either side: as wide as a step at least, or one would see the steps.
     */
    private double dayAt(Vector3d place, Vector3dc sun, double edge) {
        double r = place.length();
        double up = place.dot(sun) / r;
        double lowest = up < 0 ? r * Math.sqrt(Math.max(1 - up * up, 0)) - radius : 10_000;
        double t = Math.clamp((lowest + edge) / (2 * edge), 0, 1);
        return t * t * (3 - 2 * t);
    }

    /** What sunlight goes through on its way to {@code place}. */
    private Vector3d toSun(Vector3d place, Vector3dc sun, double dusty) {
        double r = place.length();
        double up = place.dot(sun) / r;
        double air = way(radius / height, (r - radius) / height, up) * height;
        double dustThere = way(radius / dustHeight, (r - radius) / dustHeight, up) * dustHeight;
        return new Vector3d(toSun).mul(air).add(new Vector3d(dustThere * dusty * DUST_TAKES));
    }

    /**
     * How much air there is from a height to its end in a direction, as metres of that at sea level, in units of the
     * height in which it gets e times thinner. {@code cos} is that of the angle from straight up. This is Chapman's
     * function, within a few percent.
     */
    static double way(double radius, double height, double cos) {
        double r = Math.max(radius + height, 1.0e-6);
        double upwards = upwards(r, Math.abs(cos)) * Math.exp(-height);
        if (cos >= 0) {
            return upwards;
        }
        double lowest = Math.sqrt(Math.max(1 - cos * cos, 0)) * r;
        return 2 * upwards(lowest, 0) * Math.exp(Math.min(radius - lowest, 30)) - upwards;
    }

    private static double upwards(double r, double cos) {
        double y = cos * Math.sqrt(r / 2);
        return Math.sqrt(2 * r) / (y + Math.sqrt(y * y + 4 / Math.PI));
    }

    /** Light as the screen shows it: what is too bright gets no brighter, and keeps its colour for the most part. */
    static Vector3d display(Vector3dc light) {
        double most = Math.max(Math.max(light.x(), light.y()), Math.max(light.z(), 1.0e-9));
        double scale = 0.8 * (1 - Math.exp(-most)) / most;
        Vector3d shown = new Vector3d();
        for (int c = 0; c < 3; c++) {
            shown.setComponent(c, Math.pow(light.get(c) * scale + 0.2 * (1 - Math.exp(-light.get(c))), 1 / 2.2));
        }
        return shown;
    }
}
