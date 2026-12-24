package io.github.chabelabela.worldengine.ship.fly;

import io.github.chabelabela.worldengine.nativebridge.Afloat;
import io.github.chabelabela.worldengine.nativebridge.ShipFittings;
import io.github.chabelabela.worldengine.nativebridge.ShipForce;
import io.github.chabelabela.worldengine.physics.PhysicsThread;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Flies and steers a host's ships: works their throttles, rudders and ballast tanks as their pilots do, and gives the
 * physics world what their parts do whenever that changes. A ship nobody sits in keeps its throttle, its wheels go on
 * holding it, and its pumps its depth.
 */
public final class ShipFlight {
    /** The throttle goes from nothing to full in this many ticks. */
    static final int THROTTLE_TICKS = 20;

    /** All that decides what a ship's thrusters and wheels do; {@code parts} is its {@link ShipParts#version}. */
    private record Controls(int parts, float throttle, boolean assist, Vec3 command) {
    }

    /** All that decides what its parts in the water do. */
    private record Fitted(int parts, float throttle, Helm helm, double ballast) {
    }

    /** What is remembered of a ship from tick to tick. */
    private static final class Memory {
        Controls controls;
        Fitted fitted;
        /** 1 or -1 while the throttle stays at zero because it came there that way and is still pushed on, or 0. */
        int stopped;
        final DepthHold depth = new DepthHold();
        /**
         * Whether it was made to dive, by its tanks or its rudders, and hasn't emptied its tanks since. One that floats
         * may bob under for a moment, and isn't to be held there.
         */
        boolean dives;

        Memory(ShipRecord ship) {
            dives = ship.ballast() > 0;
        }
    }

    private final PhysicsThread physics;
    private final Map<Integer, Memory> memories = new HashMap<>();

    public ShipFlight(PhysicsThread physics) {
        this.physics = physics;
    }

    /** Ship {@code id} is gone. */
    public void forget(int id) {
        memories.remove(id);
    }

    /** One server tick of {@code ship}, with everyone's {@code seats}; true if something changed that is saved. */
    public boolean tick(ShipRecord ship, Collection<SeatEntity> seats) {
        Memory memory = memories.computeIfAbsent(ship.id(), id -> new Memory(ship));
        ShipParts parts = ship.parts();
        boolean assist = ship.assist();
        boolean cut = false;
        Vec3 command = Vec3.ZERO;
        int lever = 0;
        int turn = 0;
        int lean = 0;
        int tanks = 0;
        Direction forward = ship.helm().forward();
        for (SeatEntity seat : seats) {
            if (seat.ship() == ship) {
                PilotKeys keys = seat.takeKeys();
                forward = seat.facing();
                command = command.add(keys.command(forward));
                lever += keys.lever();
                turn += keys.turn();
                lean += keys.lean();
                tanks += keys.tanks();
                cut |= (keys.bits() & PilotKeys.CUT) != 0;
                if ((keys.bits() & PilotKeys.ASSIST) != 0) {
                    assist = !assist;
                }
            }
        }
        float throttle = cut ? 0 : throttle(memory, ship.throttle(), lever, !parts.propellers().isEmpty());
        boolean changed = throttle != ship.throttle() || assist != ship.assist();
        ship.setControls(throttle, assist);
        if (!parts.rudders().isEmpty()) {
            ship.setHelm(ship.helm().towards(Mth.clamp(turn, -1, 1), Mth.clamp(lean, -1, 1), forward));
        }
        double ballast = ballast(memory, ship, Mth.clamp(tanks, -1, 1));
        changed |= ballast != ship.ballast();
        ship.setBallast(ballast);

        int id = ship.id();
        Controls controls = new Controls(parts.version(), throttle, assist, new Vec3(Mth.clamp(command.x, -1, 1),
                Mth.clamp(command.y, -1, 1), Mth.clamp(command.z, -1, 1)));
        if (!controls.equals(memory.controls)) {
            memory.controls = controls;
            List<ShipForce> forces = parts.forces(Math.max(throttle, 0));
            double torque = parts.torque();
            physics.submit(world -> {
                world.setShipControls(id, forces, 0, 0, 0);
                world.setShipSteering(id, torque, controls.command.x, controls.command.y, controls.command.z,
                        controls.assist);
            });
        }
        Fitted fitted = new Fitted(parts.version(), throttle, ship.helm(), ballast);
        if (!fitted.equals(memory.fitted)) {
            memory.fitted = fitted;
            ShipFittings fittings = parts.fittings(throttle, ship.helm(), ship.box().getCenter(), ballast);
            physics.submit(world -> world.setShipFittings(id, fittings));
        }
        return changed;
    }

    /**
     * Where the throttle is a tick later. It goes below zero only with propellers, which can drive a ship astern, and
     * stops at zero until the key is let go.
     */
    private static float throttle(Memory memory, float throttle, int lever, boolean astern) {
        int way = Mth.clamp(lever, -1, 1);
        if (way != memory.stopped) {
            memory.stopped = 0;
        }
        if (way == 0 || memory.stopped != 0) {
            return throttle;
        }
        // To whole thousandths, so that going up and down again ends at exactly nothing.
        float now = Math.round(Mth.clamp(throttle + (float) way / THROTTLE_TICKS, astern ? -1 : 0, 1) * 1000) / 1000F;
        if (throttle != 0 && now * throttle <= 0) {
            memory.stopped = way;
            return 0;
        }
        return now;
    }

    /**
     * The water in {@code ship}'s tanks a tick later, in kg: the pumps fill them while {@code way} is 1 and empty them
     * while it is -1; else, with assist on, they hold the ship at its depth.
     */
    private static double ballast(Memory memory, ShipRecord ship, int way) {
        ShipParts parts = ship.parts();
        double most = parts.tanks() * ShipParts.TANK;
        double now = Math.min(ship.ballast(), most);
        double rate = parts.pumps() * ShipParts.PUMPING * 1000 / 20;
        Afloat afloat = ship.afloat();
        memory.dives |= way > 0 || ship.helm().lean() < 0;
        if (way == 0 && memory.dives && ship.assist() && ship.helm().lean() == 0 && ship.mass() != null && most > 0) {
            double wanted = memory.depth.ballast(ship.frame().toWorld(ship.box().getCenter()).y, ship.motion().vy(),
                    ship.mass().mass(), now, 20 * rate, afloat, ship.gravity());
            return Mth.clamp(now + Mth.clamp(wanted - now, -rate, rate), 0, most);
        }
        memory.depth.letGo();
        // There is nothing to fill them with out of the water.
        double then = way > 0 && !afloat.inWater() ? now : Mth.clamp(now + way * rate, 0, most);
        memory.dives &= way >= 0 || then > 0;
        return then;
    }
}
