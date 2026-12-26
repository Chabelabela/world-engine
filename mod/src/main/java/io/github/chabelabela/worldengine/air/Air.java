package io.github.chabelabela.worldengine.air;

import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.RideShips;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Where there is air to breathe (M5g): around home up to {@link #THIN}, and in rooms that a Life Support keeps
 * filled, on the ground and aboard ships.
 */
public final class Air {
    /** From this many metres above a planet's datum on, its air is too thin to breathe: a twentieth of the ground's. */
    public static final double THIN = 900;
    /** The Life Supports at work in each level. Server thread only. */
    private static final Map<ServerLevel, Set<LifeSupportEntity>> AT_WORK = new WeakHashMap<>();

    private Air() {
    }

    /** Whether one can breathe out in the open at {@code at}, a place of {@code level}. */
    public static boolean outside(Level level, Vec3 at) {
        if (!UniverseTime.isUniverse(level)) {
            return true;
        }
        RideShip ship = Plots.at(level, at.x, at.z);
        if (ship != null && ship.berthed()) {
            return false; // in space
        }
        Vec3 there = ship == null ? at : Plots.toWorld(level, at);
        PlanetSpec planet = Planets.around(there.x, there.z);
        return planet == null || planet.hasAir() && there.y - LevelShape.SEA_LEVEL < THIN;
    }

    /** Whether one can breathe at {@code at}. */
    public static boolean at(ServerLevel level, Vec3 at) {
        return outside(level, at) || inRoom(level, at);
    }

    /** Whether {@code at} is in a room full of air, of the world or of a ship that is there. */
    private static boolean inRoom(ServerLevel level, Vec3 at) {
        Set<LifeSupportEntity> machines = AT_WORK.get(level);
        if (machines == null || machines.isEmpty()) {
            return false;
        }
        if (in(machines, BlockPos.containing(at))) {
            return true;
        }
        for (RideShip ship : RideShips.in(level)) {
            if (!ship.berthed() && ship.frame() != null && ship.worldBox().contains(at)
                    && in(machines, BlockPos.containing(ship.toPlot(ship.frame().toShip(at))))) {
                return true;
            }
        }
        return false;
    }

    private static boolean in(Set<LifeSupportEntity> machines, BlockPos pos) {
        for (LifeSupportEntity machine : machines) {
            if (machine.room().has(pos)) {
                return true;
            }
        }
        return false;
    }

    /** Call once, from the mod initializer. */
    public static void register() {
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> AT_WORK.clear());
    }

    static void starts(ServerLevel level, LifeSupportEntity machine) {
        AT_WORK.computeIfAbsent(level, key -> Collections.newSetFromMap(new IdentityHashMap<>())).add(machine);
    }

    static void stops(ServerLevel level, LifeSupportEntity machine) {
        Set<LifeSupportEntity> machines = AT_WORK.get(level);
        if (machines != null) {
            machines.remove(machine);
        }
    }
}
