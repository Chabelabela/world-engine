package io.github.chabelabela.worldengine.client.ship;

import java.util.ArrayList;
import java.util.List;

/**
 * A ship that has just come apart, and its pieces, until each has meshes of its own blocks only (M5c): until then that of
 * the whole stays, so that nothing is seen to vanish, and then all are drawn anew in the same frame.
 */
final class Parting {
    /** So many ticks it takes at most. */
    private static final int LONGEST = 20;

    private final List<ClientShip> ships = new ArrayList<>();
    private int ticks;

    void add(ClientShip ship) {
        ships.add(ship);
    }

    /** One client tick of the whole. */
    void tick() {
        ticks++;
    }

    /** Whether all are ready to be drawn by themselves. */
    boolean over() {
        return ticks > LONGEST || ships.stream().allMatch(ship -> ship.closed() || ship.meshed());
    }
}
