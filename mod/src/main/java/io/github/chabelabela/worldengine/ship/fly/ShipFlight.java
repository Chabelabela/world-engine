package io.github.chabelabela.worldengine.ship.fly;

import io.github.chabelabela.worldengine.nativebridge.ShipForce;
import io.github.chabelabela.worldengine.physics.PhysicsThread;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Flies a host's ships: works their throttles as their pilots do, and gives the physics world what their thrusters and
 * reaction wheels do whenever that changes. A ship nobody sits in keeps its throttle, and its wheels go on holding it.
 */
public final class ShipFlight {
    /** The throttle goes from nothing to full in this many ticks. */
    static final int THROTTLE_TICKS = 20;

    /** All that decides what a ship's parts do; {@code parts} is their {@link ShipParts#version}. */
    private record Controls(int parts, float throttle, boolean assist, Vec3 command) {
    }

    private final PhysicsThread physics;
    private final Map<Integer, Controls> sent = new HashMap<>();

    public ShipFlight(PhysicsThread physics) {
        this.physics = physics;
    }

    /** Ship {@code id} was built (again) in the physics world, which knows nothing of its parts, or is gone. */
    public void forget(int id) {
        sent.remove(id);
    }

    /** One server tick of {@code ship}, with everyone's {@code seats}; true if its throttle or assist changed. */
    public boolean tick(ShipRecord ship, Collection<SeatEntity> seats) {
        float throttle = ship.throttle();
        boolean assist = ship.assist();
        Vec3 command = Vec3.ZERO;
        for (SeatEntity seat : seats) {
            if (seat.ship() == ship) {
                PilotKeys keys = seat.takeKeys();
                command = command.add(keys.command(seat.facing()));
                throttle += (float) keys.lever() / THROTTLE_TICKS;
                if ((keys.bits() & PilotKeys.CUT) != 0) {
                    throttle = 0;
                }
                if ((keys.bits() & PilotKeys.ASSIST) != 0) {
                    assist = !assist;
                }
            }
        }
        // To whole thousandths, so that going up and down again ends at exactly nothing.
        throttle = Math.round(Mth.clamp(throttle, 0, 1) * 1000) / 1000F;
        boolean changed = throttle != ship.throttle() || assist != ship.assist();
        ship.setControls(throttle, assist);
        Controls now = new Controls(ship.parts().version(), throttle, assist, new Vec3(Mth.clamp(command.x, -1, 1),
                Mth.clamp(command.y, -1, 1), Mth.clamp(command.z, -1, 1)));
        if (!now.equals(sent.put(ship.id(), now))) {
            int id = ship.id();
            List<ShipForce> forces = ship.parts().forces(throttle);
            double torque = ship.parts().torque();
            physics.submit(world -> {
                world.setShipControls(id, forces, 0, 0, 0);
                world.setShipSteering(id, torque, now.command.x, now.command.y, now.command.z, now.assist);
            });
        }
        return changed;
    }
}
