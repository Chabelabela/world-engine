package io.github.chabelabela.worldengine.nativebridge;

/**
 * Which point of a planet's surface frame something is over: the {@code face} (0-5), {@code x} and {@code z} on its grid,
 * {@code altitude} metres above the datum; and how it moves in the level ({@code vx}, {@code vy}, {@code vz}, m/s).
 */
public record OverGround(int face, double x, double altitude, double z, double vx, double vy, double vz) {
}
