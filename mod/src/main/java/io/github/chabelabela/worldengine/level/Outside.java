package io.github.chabelabela.worldengine.level;

import io.github.chabelabela.worldengine.planet.Daylight;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.LocalTime;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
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
 */
public record Outside(double share, double daylight) {
    /** Metres above the datum where the sky begins to turn into space, above all mountains, and where it is space. */
    static final double FROM = 700;
    static final double TO = 1_150;
    /** How brightly the stars shine in space. In a clear night on the ground it is 0.5. */
    private static final float STARS = 0.85F;
    private static final Vector3f WHITE = new Vector3f(1, 1, 1);
    public static final Outside NOTHING = new Outside(0, 1);

    /** The share of space at {@code altitude} metres above a planet's datum. */
    public static double shareAt(double altitude) {
        double t = Math.clamp((altitude - FROM) / (TO - FROM), 0, 1);
        return t * t * (3 - 2 * t);
    }

    /** What it is like at {@code position}. */
    public static Outside at(Level level, Vec3 position) {
        RideShip ship = Plots.at(level, position.x, position.z);
        if (ship != null) {
            return ship.berthed() ? new Outside(1, ship.daylight()) : NOTHING;
        }
        double altitude = position.y - LevelShape.SEA_LEVEL;
        if (!(altitude > FROM)) {
            return NOTHING;
        }
        LocalSkies.Place place = LocalSkies.at(position.x, position.z);
        if (place == null) {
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
                Daylight.at(away * up, away * Math.sqrt(Math.max(0, 1 - up * up)), 0, radius));
    }

    /** Has the sky and the light of the universe level turn into those of space with height, whatever the weather. */
    public static void addLayers(EnvironmentAttributeSystem.Builder builder, Level level) {
        builder.addPositionalLayer(EnvironmentAttributes.SKY_COLOR, (color, position, biomes) -> {
            double share = at(level, position).share;
            return share == 0 ? color : new Vector3f(color).mul((float) (1 - share));
        });
        builder.addPositionalLayer(EnvironmentAttributes.FOG_COLOR, (color, position, biomes) -> {
            double share = at(level, position).share;
            return share == 0 ? color : new Vector3f(color).mul((float) (1 - share));
        });
        builder.addPositionalLayer(EnvironmentAttributes.CLOUD_COLOR, (color, position, biomes) -> {
            double share = at(level, position).share;
            return share == 0 ? color : new Vector4f(color.x(), color.y(), color.z(), color.w() * (float) (1 - share));
        });
        builder.addPositionalLayer(EnvironmentAttributes.SUNRISE_SUNSET_COLOR, (color, position, biomes) -> {
            double share = at(level, position).share;
            return share == 0 ? color : new Vector4f(color.x(), color.y(), color.z(), color.w() * (float) (1 - share));
        });
        builder.addPositionalLayer(EnvironmentAttributes.STAR_BRIGHTNESS, (stars, position, biomes) ->
                stars + (STARS - stars) * (float) at(level, position).share);
        builder.addPositionalLayer(EnvironmentAttributes.SKY_LIGHT_FACTOR, (light, position, biomes) -> {
            Outside there = at(level, position);
            float sun = Timelines.NIGHT_SKY_LIGHT_FACTOR + (1 - Timelines.NIGHT_SKY_LIGHT_FACTOR) * (float) there.daylight;
            return light + (sun - light) * (float) there.share;
        });
        builder.addPositionalLayer(EnvironmentAttributes.SKY_LIGHT_COLOR, (color, position, biomes) -> {
            Outside there = at(level, position);
            return there.share == 0 ? color : new Vector3f(color).lerp(
                    ARGB.vector3fFromRGB24(Timelines.NIGHT_SKY_LIGHT_COLOR).lerp(WHITE, (float) there.daylight),
                    (float) there.share);
        });
    }
}
