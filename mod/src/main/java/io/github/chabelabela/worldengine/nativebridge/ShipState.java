package io.github.chabelabela.worldengine.nativebridge;

/**
 * Ship {@code id}'s motion after a step, whether it is asleep (at rest, costing almost nothing), how it lies in the
 * water, what is in its holds, its {@code orbit}, or null if it is in a planet's surface frame, and how much of its
 * {@code weight} something holds up there: 1 at rest or in steady flight, 0 in free fall. {@code mass} is in kilograms, with
 * what is in its {@code tanks}: so much in each, in kilograms, in the order that they were given in. The centre of all that
 * is at ({@code cx}, {@code cy}, {@code cz}) in its frame. {@code skin} is how hot that is, and {@code stress} what it had to
 * take.
 */
public record ShipState(int id, ShipMotion motion, boolean sleeping, Afloat afloat, ShipHolds holds,
        ShipOrbit orbit, double weight, double mass, ShipAir air, double cx, double cy, double cz,
        SkinHeat skin, ShipStress stress, double[] tanks) {
}
