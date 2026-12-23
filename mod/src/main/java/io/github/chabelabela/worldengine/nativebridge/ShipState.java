package io.github.chabelabela.worldengine.nativebridge;

/**
 * Ship {@code id}'s motion after a step, whether it is asleep (at rest, costing almost nothing), how it lies in the
 * water, and what is in its holds.
 */
public record ShipState(int id, ShipMotion motion, boolean sleeping, Afloat afloat, ShipHolds holds) {
}
