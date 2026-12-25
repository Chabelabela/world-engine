package io.github.chabelabela.worldengine.nativebridge;

/** A direction that a ship holds its nose in, for {@link NativeCore.PhysicsWorld#setShipHeading}. */
public enum Heading {
    // In the order of we_physics_set_ship_heading.
    NONE,
    /** The way it moves: over the ground, through the air, or in orbit. */
    PROGRADE,
    RETROGRADE,
    /** Square to its orbit, northwards if that goes eastwards. */
    NORMAL,
    ANTINORMAL,
    /** Away from what it orbits, square to the way it moves. */
    OUTWARDS,
    INWARDS,
    UP,
    /** One that is given, along axes that don't turn. */
    FIXED
}
