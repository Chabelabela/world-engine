package io.github.chabelabela.worldengine.client.space;

import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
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
        Vector3d centre = new Vector3d();
        for (int b = body; orbits.body(b).parent() >= 0; b = orbits.body(b).parent()) {
            SpaceState at = orbits.bodyState(b, planets);
            centre.add(at.x(), at.y(), at.z());
        }
        return centre;
    }
}
