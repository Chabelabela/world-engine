package io.github.chabelabela.worldengine.client.space;

import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * A place in space (M3c): {@code place} is in metres from the centre of the body all others go round, along axes that
 * don't turn (+X to the sun, +Y north), and {@code turn} turns the axes of the level there into those. {@code body} is
 * the one it is at, and {@code clock} what time it is.
 */
public record SpacePlace(int body, Vector3d place, Quaterniond turn, SpaceClock clock) {
    /** Where the centre of {@code body} is when the planets' clock says {@code planets}. */
    public static Vector3d centre(NativeOrbits orbits, int body, double planets) {
        return new Vector3d(orbits.centre(body, planets));
    }
}
