package io.github.chabelabela.worldengine.nativebridge;

/**
 * Ship {@code id}'s motion after a step, whether it is asleep (at rest, costing almost nothing), how it lies in the
 * water, what is in its holds, its {@code orbit}, or null if it is in a planet's surface frame, and how much of its
 * {@code weight} something holds up there: 1 at rest or in steady flight, 0 in free fall.
 */
public record ShipState(int id, ShipMotion motion, boolean sleeping, Afloat afloat, ShipHolds holds,
        ShipOrbit orbit, double weight) {
}
