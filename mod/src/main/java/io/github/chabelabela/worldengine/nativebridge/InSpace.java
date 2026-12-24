package io.github.chabelabela.worldengine.nativebridge;

/**
 * How a point of a planet's surface frame is in space: its place and velocity about the planet, and the unit quaternion
 * ({@code qx}, {@code qy}, {@code qz}, {@code qw}) that turns the level's axes there into axes that don't turn.
 */
public record InSpace(SpaceState state, double qx, double qy, double qz, double qw) {
}
