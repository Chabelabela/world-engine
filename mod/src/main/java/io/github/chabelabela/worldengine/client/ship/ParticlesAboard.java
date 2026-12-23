package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/**
 * The smoke, crumbs and flames of ships' blocks (M2d). They live in the ship's plot, where they fall on its floors and
 * go along with it however fast it is, and are drawn where the ship is, in the ship's light.
 */
public final class ParticlesAboard {
    /** A particle, by {@code ParticleMixin}. */
    public interface Placed {
        /** Where it was a tick ago. */
        Vec3 worldengine$old();

        /** Where it is. */
        Vec3 worldengine$now();

        /** Is from {@code old} to {@code now} from here on, in the light {@code light}, or its own for -1. */
        void worldengine$put(Vec3 old, Vec3 now, int light);
    }

    private ParticlesAboard() {
    }

    /** Runs {@code draw} with {@code particle} where it is seen. */
    public static void draw(ClientLevel level, Placed particle, Runnable draw) {
        Vec3 old = particle.worldengine$old();
        Vec3 now = particle.worldengine$now();
        RideShip ship = Plots.at(level, now.x, now.z);
        if (ship == null) {
            draw.run();
            return;
        }
        Vec3 at = Plots.toShip(ship, now);
        particle.worldengine$put(ship.before().toWorld(Plots.toShip(ship, old)), ship.frame().toWorld(at),
                ClientShips.light(ship, at));
        try {
            draw.run();
        } finally {
            particle.worldengine$put(old, now, -1);
        }
    }
}
