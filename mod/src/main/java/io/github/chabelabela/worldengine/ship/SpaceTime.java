package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.nativebridge.ShipState;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.physics.PhysicsSnapshot;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.gamerules.GameRules;

/**
 * Time for ships in orbit (M3, {@link SpaceClock}): the planets turn by Minecraft's day clock, and time warp speeds that
 * up together with the ships' own clock, by up to {@link #MAX_WARP}.
 *
 * <p>Whoever flies a ship in orbit may {@link #wish} for a warp, and the lowest wish of all of them counts. It ends when
 * a ship in orbit fires its engines, when one of theirs gets to another body, and {@link #LEAD} seconds before any ship
 * comes down to 1,500 m. Then everyone has to wish anew.
 */
public final class SpaceTime {
    /** The most that time is warped. */
    public static final double MAX_WARP = 100;
    /** Seconds before a ship comes down to where the ground begins, by which time runs normally again. */
    static final double LEAD = 20;
    private static final double TICKS_PER_SECOND = 20;

    /** The clock that turns the planets. */
    public interface DayClock {
        /** Seconds since the world began. */
        double seconds();

        /** Whether it runs at all. */
        boolean runs();

        /** How fast it runs, while it does: 1 as a rule. */
        float rate();

        void setRate(float rate);

        /** Minecraft's own day clock, in {@code level}. */
        static DayClock of(ServerLevel level) {
            MinecraftServer server = level.getServer();
            ServerClockManager clocks = server.clockManager();
            Holder<WorldClock> clock = level.dimensionType().defaultClock()
                    .orElseThrow(() -> new IllegalStateException("The level has no day clock"));
            return new DayClock() {
                @Override
                public double seconds() {
                    var now = clocks.getInstance(clock);
                    return (now.totalTicks() + (double) now.partialTick()) / TICKS_PER_SECOND;
                }

                @Override
                public boolean runs() {
                    return !clocks.getInstance(clock).isPaused()
                            && server.getGlobalGameRules().get(GameRules.ADVANCE_TIME);
                }

                @Override
                public float rate() {
                    return clocks.getInstance(clock).rate();
                }

                @Override
                public void setRate(float rate) {
                    clocks.setRate(clock, rate);
                }
            };
        }
    }

    private final DayClock day;
    private final Ships ships;
    private final Map<UUID, Double> wishes = new HashMap<>();
    /** The warp asked for by no pilot, but by a command, while no pilot is in orbit. */
    private double ordered = 1;
    private double warp = 1;
    /** How fast the day clock runs without warp. */
    private float own;
    /** The ships' clock once everything the physics world has been told to do is done. */
    private double flown;
    /** Which body each ship in orbit was at a tick ago. */
    private Map<Integer, Integer> bodies = new HashMap<>();

    SpaceTime(DayClock day, Ships ships) {
        this.day = day;
        this.ships = ships;
        this.flown = ships.flown();
        if (ships.ownRate() > 0) {
            day.setRate(ships.ownRate()); // the game ended while time was warped
            ships.setOwnRate(0);
        }
        this.own = day.rate();
    }

    /** What both clocks say now. */
    SpaceClock now() {
        return new SpaceClock(flown, day.seconds(), pace());
    }

    private double pace() {
        return day.runs() ? own : 0;
    }

    /** How many times as fast time in orbit goes as on the ground. */
    public double warp() {
        return warp;
    }

    /** {@code player}, if they fly a ship in orbit, would like time to go {@code wish} times as fast. */
    public void wish(UUID player, double wish) {
        wishes.put(player, clamp(wish));
    }

    /** What {@code player} last wished for, or 1. */
    public double wish(UUID player) {
        return wishes.getOrDefault(player, 1.0);
    }

    /** Someone who flies no ship orders time to go {@code wish} times as fast; pilots' wishes come first. */
    public void order(double wish) {
        ordered = clamp(wish);
    }

    private static double clamp(double wish) {
        return wish >= 1 ? Math.min(wish, MAX_WARP) : 1;
    }

    private void end() {
        wishes.clear();
        ordered = 1;
    }

    /**
     * Decides how fast time goes until the next server tick, and has the day clock go as fast. {@code latest} is the
     * last the physics world told, and {@code seats} those who may be flying.
     */
    void tick(PhysicsSnapshot latest, Collection<SeatEntity> seats) {
        double wanted = wanted(latest, seats);
        if (day.rate() != (float) (own * warp)) {
            own = day.rate(); // somebody set it
        }
        warp = wanted;
        if (day.rate() != (float) (own * warp)) {
            day.setRate((float) (own * warp));
        }
        if (ships.ownRate() != (warp == 1 ? 0 : own)) {
            ships.setOwnRate(warp == 1 ? 0 : own);
        }
    }

    private double wanted(PhysicsSnapshot latest, Collection<SeatEntity> seats) {
        Map<Integer, Integer> before = bodies;
        bodies = new HashMap<>();
        Map<UUID, Integer> pilots = new HashMap<>();
        for (SeatEntity seat : seats) {
            Entity pilot = seat.getFirstPassenger();
            if (pilot != null && seat.ship() instanceof ShipRecord ship && ship.orbit() != null) {
                pilots.put(pilot.getUUID(), ship.id());
            }
        }
        wishes.keySet().retainAll(pilots.keySet());
        if (!pilots.isEmpty()) {
            ordered = 1;
        }
        double most = MAX_WARP;
        boolean ends = false;
        for (ShipState state : latest.ships()) {
            ShipRecord ship = ships.get(state.id());
            if (ship == null || ship.orbit() == null || state.orbit() == null) {
                continue;
            }
            bodies.put(ship.id(), state.orbit().body());
            Integer last = before.get(ship.id());
            ends |= last != null && last != state.orbit().body()
                    && (pilots.isEmpty() || pilots.containsValue(ship.id()));
            ends |= !ship.parts().forces(Math.max(ship.throttle(), 0)).isEmpty();
            // Never more than half the way at once, as what is known of it is a tick or two old.
            double left = latest.clock().ships() + state.orbit().untilLow() - flown - LEAD;
            most = Math.min(most, left / 2 * TICKS_PER_SECOND);
        }
        if (bodies.isEmpty() || ends || !(most >= 1)) {
            end();
            return 1;
        }
        double wanted = ordered;
        if (!pilots.isEmpty()) {
            wanted = MAX_WARP;
            for (UUID pilot : pilots.keySet()) {
                wanted = Math.min(wanted, wish(pilot));
            }
        }
        return Math.min(wanted, most);
    }

    /** The physics world has been told to go on by a tick at the present {@link #warp}. */
    void ticked() {
        flown += warp / TICKS_PER_SECOND;
        ships.setFlown(flown);
    }

    /** The world stops: its day clock runs as it did before any warp. */
    void close() {
        if (warp != 1) {
            warp = 1;
            day.setRate(own);
        }
        ships.setOwnRate(0);
    }
}
