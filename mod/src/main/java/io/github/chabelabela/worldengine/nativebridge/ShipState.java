package io.github.chabelabela.worldengine.nativebridge;

/**
 * Ship {@code id}'s motion after a step, whether it is asleep (at rest, costing almost nothing), how it lies in the
 * water, what is in its holds, and its {@code orbit}, or null if it is in a planet's surface frame.
 */
public record ShipState(int id, ShipMotion motion, boolean sleeping, Afloat afloat, ShipHolds holds,
        ShipOrbit orbit) {
}
