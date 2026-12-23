package io.github.chabelabela.worldengine.ship.ride;

import io.github.chabelabela.worldengine.ship.ShipHost;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** The ships of a level: the server's own, or those the client has been sent. */
public final class RideShips {
    private static volatile Function<Level, Collection<? extends RideShip>> client = level -> List.of();

    private RideShips() {
    }

    /** Tells the client's ships. Call once, from the client initializer. */
    public static void setClient(Function<Level, Collection<? extends RideShip>> ships) {
        client = ships;
    }

    public static Collection<? extends RideShip> in(Level level) {
        return level instanceof ServerLevel server ? ShipHost.shipsIn(server) : client.apply(level);
    }

    /** Ship {@code id} of {@code level}, or null. */
    public static RideShip get(Level level, int id) {
        if (id != 0) {
            for (RideShip ship : in(level)) {
                if (ship.id() == id) {
                    return ship;
                }
            }
        }
        return null;
    }
}
