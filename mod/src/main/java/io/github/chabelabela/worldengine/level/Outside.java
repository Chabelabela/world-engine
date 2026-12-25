package io.github.chabelabela.worldengine.level;

import io.github.chabelabela.worldengine.planet.Daylight;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.LocalTime;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import net.minecraft.core.BlockPos;
import net.minecraft.util.ARGB;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.timeline.Timelines;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * How much of what there is around a place in the universe level is as in space (M3c): none on the ground, all of it
 * aboard a ship in orbit ({@code share} 1), and in between, more and more of it with height, so that nothing is seen to
 * change where a ship goes into orbit. {@code daylight} is how much sunlight there is out there ({@link Daylight}).
 * {@code airless} tells that it is over a planet without air (M4): there the sky is as in space from the ground up, and
 * no weather dims the light; {@code night} is how much of a night Minecraft has on the ground there.
 */
public record Outside(double share, double daylight, boolean airless, double night) {
    /** Metres above the datum where the sky begins to turn into space, above all mountains, and where it is space. */
    static final double FROM = 700;
    static final double TO = 1_150;
    /** Metres above the datum between which a planet's clouds lie (M4), and over which its weather ends. */
    public static final double CLOUDS_FROM = 260;
    public static final double CLOUDS_TO = 292;
    /** How brightly the stars shine in space. In a clear night on the ground it is 0.5. */
    private static final float STARS = 0.85F;
    private static final Vector3f WHITE = new Vector3f(1, 1, 1);
    public static final Outside NOTHING = new Outside(0, 1);
    /** Minecraft's sky light goes from day to night between these, in days from noon. */
    public static final double DUSK = 0.219583;
    public static final double DARK = 0.2975;

    private Outside(double share, double daylight) {
        this(share, daylight, false, 0);
    }

    /** How much of the sky is as in space. */
    public double bare() {
        return airless ? 1 : share;
    }

    /** The share of space at {@code altitude} metres above a planet's datum. */
    public static double shareAt(double altitude) {
        double t = Math.clamp((altitude - FROM) / (TO - FROM), 0, 1);
        return t * t * (3 - 2 * t);
    }

    /** How much of a night Minecraft has, {@code days} before or after noon: 0 to 1. */
    public static double nightAt(double days) {
        return Math.clamp((days - DUSK) / (DARK - DUSK), 0, 1);
    }

    /** How much of the level's weather there is at {@code position}: none above the clouds, and none without air. */
    public static double weather(Level level, Vec3 position) {
        RideShip ship = Plots.at(level, position.x, position.z);
        if (ship != null && ship.berthed()) {
            return 0;
        }
        Vec3 there = ship == null ? position : Plots.toWorld(level, position);
        LocalSkies.Place place = LocalSkies.at(there.x, there.z);
        if (place == null) {
            return 1;
        }
        return place.planet().hasAir() ? weatherAt(there.y - LevelShape.SEA_LEVEL) : 0;
    }

    /** Whether what falls from the clouds, when it does, falls on {@code pos}: not where the level's weather ends. */
    public static boolean isBelowTheClouds(Level level, BlockPos pos) {
        return !UniverseTime.isUniverse(level) || weather(level, Vec3.atCenterOf(pos)) >= 0.5;
    }

    /** How much weather there is {@code altitude} metres above the datum of a planet with air. */
    static double weatherAt(double altitude) {
        double t = Math.clamp((altitude - CLOUDS_FROM) / (CLOUDS_TO - CLOUDS_FROM), 0, 1);
        return 1 - t * t * (3 - 2 * t);
    }

    /** What it is like at {@code position}. */
    public static Outside at(Level level, Vec3 position) {
        RideShip ship = Plots.at(level, position.x, position.z);
        if (ship != null) {
            return ship.berthed() ? new Outside(1, ship.daylight()) : NOTHING;
        }
        double altitude = position.y - LevelShape.SEA_LEVEL;
        LocalSkies.Place place = LocalSkies.at(position.x, position.z);
        if (place == null || place.planet().hasAir() && !(altitude > FROM)) {
            return NOTHING;
        }
        long time = level.dimensionType().defaultClock()
                .map(clock -> level.clockManager().getInstance(clock).totalTicks()).orElse(0L);
        double hour = 2 * Math.PI * (place.planet().localTicks(time, place.sky().longitude())
                % (double) LocalTime.MINECRAFT_DAY / LocalTime.MINECRAFT_DAY - 0.25);
        double radius = place.planet().radius();
        double up = Math.cos(place.sky().latitude()) * Math.cos(hour); // towards the sun
        double away = radius + altitude;
        return new Outside(shareAt(altitude),
                Daylight.at(away * up, away * Math.sqrt(Math.max(0, 1 - up * up)), 0, radius),
                !place.planet().hasAir(), nightAt(Math.acos(Math.cos(hour)) / (2 * Math.PI)));
    }

    /** Has the sky and the light of the universe level turn into those of space with height, whatever the weather. */
    public static void addLayers(EnvironmentAttributeSystem.Builder builder, Level level) {
        builder.addPositionalLayer(EnvironmentAttributes.SKY_COLOR, (color, position, biomes) -> {
            double share = at(level, position).bare();
            return share == 0 ? color : new Vector3f(color).mul((float) (1 - share));
        });
        builder.addPositionalLayer(EnvironmentAttributes.FOG_COLOR, (color, position, biomes) -> {
            double share = at(level, position).bare();
            return share == 0 ? color : new Vector3f(color).mul((float) (1 - share));
        });
        // The planet has clouds of its own.
        builder.addPositionalLayer(EnvironmentAttributes.CLOUD_COLOR,
                (color, position, biomes) -> new Vector4f(0));
        builder.addPositionalLayer(EnvironmentAttributes.SUNRISE_SUNSET_COLOR, (color, position, biomes) -> {
            double share = at(level, position).bare();
            return share == 0 ? color : new Vector4f(color.x(), color.y(), color.z(), color.w() * (float) (1 - share));
        });
        builder.addPositionalLayer(EnvironmentAttributes.STAR_BRIGHTNESS, (stars, position, biomes) ->
                stars + (STARS - stars) * (float) at(level, position).bare());
        builder.addPositionalLayer(EnvironmentAttributes.SKY_LIGHT_FACTOR, (light, position, biomes) -> {
            Outside there = at(level, position);
            float ground = there.airless ? 1 + (Timelines.NIGHT_SKY_LIGHT_FACTOR - 1) * (float) there.night : light;
            float sun = Timelines.NIGHT_SKY_LIGHT_FACTOR + (1 - Timelines.NIGHT_SKY_LIGHT_FACTOR) * (float) there.daylight;
            return ground + (sun - ground) * (float) there.share;
        });
        builder.addPositionalLayer(EnvironmentAttributes.SKY_LIGHT_COLOR, (color, position, biomes) -> {
            Outside there = at(level, position);
            if (there == NOTHING) {
                return color;
            }
            Vector3f night = ARGB.vector3fFromRGB24(Timelines.NIGHT_SKY_LIGHT_COLOR);
            Vector3f ground = there.airless ? new Vector3f(WHITE).lerp(night, (float) there.night)
                    : new Vector3f(color);
            return ground.lerp(night.lerp(WHITE, (float) there.daylight, new Vector3f()), (float) there.share);
        });
    }
}
