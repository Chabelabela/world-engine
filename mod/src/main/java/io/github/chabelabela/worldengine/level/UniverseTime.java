package io.github.chabelabela.worldengine.level;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.planet.Daylight;
import io.github.chabelabela.worldengine.planet.LocalTime;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import java.util.function.Supplier;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.clock.ClockInstance;
import net.minecraft.world.clock.ClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.attribute.WeatherAttributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.timeline.Timeline;

/**
 * Local time of day in the universe level (M1f). Minecraft drives the day through timelines (sky colour, sky light,
 * sun and moon angles, monsters burning, villager schedules, ...) sampled from the world's day clock. In the
 * universe level each timeline instead reads the clock as it stands where it is sampled: {@link LocalTime} for the
 * planet and longitude there ({@link LocalSkies}). Aboard a ship in orbit it is noon in sunlight and midnight in the
 * planet's shadow (M3c, {@link Daylight}).
 *
 * <p>How: the level's timeline layers get {@link LocalClocks}, and each timeline attribute also gets a positional
 * layer that changes nothing, so Minecraft samples it per position. While a value is sampled at a position (through
 * {@code EnvironmentAttributeValueSamplerMixin}) the clocks read that position's local time; values asked for
 * without a position, such as the level's overall sky darkness, keep the world clock: the reference meridian's time.
 * That includes the level's overall sky darkness ({@code Level.updateSkyBrightness}), which monster spawning's light
 * check, beds and {@code isBrightOutside} use, so those follow the reference meridian (see the plan's Known limits).
 */
public final class UniverseTime {
    /** The universe level's dimension type (data/worldengine/dimension_type/universe.json). */
    public static final ResourceKey<DimensionType> UNIVERSE =
            ResourceKey.create(Registries.DIMENSION_TYPE, WorldEngineMod.id("universe"));

    private static final ThreadLocal<Vec3> SAMPLED = new ThreadLocal<>();
    private static volatile Level tested;

    private UniverseTime() {
    }

    /** True if {@code level} is a World Engine universe level, on the server or the client. */
    public static boolean isUniverse(Level level) {
        return level.dimensionTypeRegistration().is(UNIVERSE) || level == tested;
    }

    /** Has {@code level} count as a universe level until the answer is closed. For tests, on the server thread. */
    public static AutoCloseable forTest(Level level) {
        tested = level;
        return () -> tested = null;
    }

    /** Runs {@code body} as sampling environment attributes at {@code position}, or, if null, without a position. */
    public static <T> T sampledAt(Vec3 position, Supplier<T> body) {
        Vec3 outer = SAMPLED.get();
        if (position == null) {
            SAMPLED.remove();
        } else {
            SAMPLED.set(position);
        }
        try {
            return body.get();
        } finally {
            if (outer == null) {
                SAMPLED.remove();
            } else {
                SAMPLED.set(outer);
            }
        }
    }

    /** True while an attribute is being sampled at a position on this thread. */
    public static boolean sampling() {
        return SAMPLED.get() != null;
    }

    /** The weather of the universe level {@code level} where an attribute is being sampled ({@link Outside#weather}). */
    public static WeatherAttributes.WeatherAccess weather(Level level, WeatherAttributes.WeatherAccess everywhere) {
        return new WeatherAttributes.WeatherAccess() {
            @Override
            public float rainLevel() {
                return here(everywhere.rainLevel());
            }

            @Override
            public float thunderLevel() {
                return here(everywhere.thunderLevel());
            }

            private float here(float amount) {
                Vec3 position = SAMPLED.get();
                return amount > 0 && position != null ? amount * (float) Outside.weather(level, position) : amount;
            }
        };
    }

    /**
     * Adds {@code timelines} to {@code builder} as those of the universe level {@code level} (null for none, and so no
     * ships): on local time, sampled per position.
     */
    public static void addTimelineLayers(EnvironmentAttributeSystem.Builder builder, HolderSet<Timeline> timelines,
            ClockManager worldClocks, Level level) {
        ClockManager local = new LocalClocks(worldClocks, level);
        for (Holder<Timeline> timeline : timelines) {
            builder.addTimelineLayer(timeline, local);
            for (EnvironmentAttribute<?> attribute : timeline.value().attributes()) {
                samplePerPosition(builder, attribute);
            }
        }
    }

    private static <V> void samplePerPosition(EnvironmentAttributeSystem.Builder builder,
            EnvironmentAttribute<V> attribute) {
        builder.addPositionalLayer(attribute, (value, position, interpolator) -> value);
    }

    /**
     * What a clock reads at {@code position} when the world's reads {@code worldTicks}: the local time there, or on a
     * ship in space the one that its sunlight stands for.
     */
    public static long localTicks(Level level, Vec3 position, long worldTicks) {
        RideShip ship = Plots.at(level, position.x, position.z);
        if (ship != null && ship.berthed()) {
            return Daylight.ticks(ship.daylight());
        }
        LocalSkies.Place place = LocalSkies.at(position.x, position.z);
        return place == null ? worldTicks : place.planet().localTicks(worldTicks, place.sky().longitude());
    }

    /** Clocks that read the local time where an attribute is being sampled, or the world's time elsewhere. */
    public static final class LocalClocks implements ClockManager {
        private final ClockManager world;
        private final Level level;

        LocalClocks(ClockManager world, Level level) {
            this.world = world;
            this.level = level;
        }

        @Override
        public ClockInstance getInstance(Holder<WorldClock> clock) {
            ClockInstance instance = world.getInstance(clock);
            Vec3 position = SAMPLED.get();
            if (position == null) {
                return instance;
            }
            return new LocalClock(localTicks(level, position, instance.totalTicks()), instance);
        }
    }

    private record LocalClock(long totalTicks, ClockInstance world) implements ClockInstance {
        @Override
        public float partialTick() {
            return world.partialTick();
        }

        @Override
        public float rate() {
            return world.rate();
        }

        @Override
        public boolean isPaused() {
            return world.isPaused();
        }
    }
}
