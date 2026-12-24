package io.github.chabelabela.worldengine.nativebridge;

/**
 * What a ship in orbit has besides its motion, which is about the {@code body}'s centre along axes that don't turn and
 * tells where its centre of mass is, not its frame's origin. {@code changes} grows whenever it leaves the path it was
 * coasting on. {@code untilLow}: the seconds until it gets below 1,500 m (the core's {@code we_sim::LOW}) if it coasts,
 * infinite if it won't, and 0 while that isn't known yet.
 */
public record ShipOrbit(int body, int changes, double untilLow) {
}
