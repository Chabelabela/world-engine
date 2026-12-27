package io.github.chabelabela.worldengine.ship.nav;

import io.github.chabelabela.worldengine.nativebridge.Body;
import io.github.chabelabela.worldengine.nativebridge.Heading;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import org.joml.Vector3d;

/**
 * The directions a pilot steers by (M5f), along axes that don't turn, of which the planets turn about the second:
 * {@code up}, away from the body the ship is at, and {@code along}, the way it moves, or null if it goes nowhere. The
 * core has the same ones for ships that hold a {@link Heading}, but those follow the way they move only from 3 m/s on.
 */
public record Ways(Vector3d up, Vector3d along) {
    /** Slower than this, in m/s, something goes nowhere in particular. */
    private static final double DRIFTING = 0.5;

    /** Those of a ship at {@code place} from the body's centre that moves at {@code velocity}. */
    public static Ways of(Vector3d place, Vector3d velocity) {
        return new Ways(place.normalize(new Vector3d()),
                velocity.length() > DRIFTING ? velocity.normalize(new Vector3d()) : null);
    }

    /** How the ground and the air move at {@code place} from the centre of {@code body}, which turns by {@code clock}. */
    public static Vector3d ground(Body body, Vector3d place, SpaceClock clock) {
        return new Vector3d(0, 2 * Math.PI / body.day() * clock.pace(), 0).cross(place);
    }

    /** Where {@code heading} is, a unit vector, or null if there is no such direction now. */
    public Vector3d way(Heading heading) {
        return switch (heading) {
            case PROGRADE -> along == null ? null : new Vector3d(along);
            case RETROGRADE -> along == null ? null : along.negate(new Vector3d());
            case NORMAL -> normal(1);
            case ANTINORMAL -> normal(-1);
            case OUTWARDS -> outwards(1);
            case INWARDS -> outwards(-1);
            case UP -> new Vector3d(up);
            case NONE, FIXED -> null;
        };
    }

    private Vector3d normal(double sign) {
        Vector3d normal = along == null ? null : up.cross(along, new Vector3d());
        return normal == null || normal.length() < 1.0e-6 ? null : normal.normalize(sign);
    }

    private Vector3d outwards(double sign) {
        Vector3d normal = normal(1);
        return normal == null ? up.mul(sign, new Vector3d()) : along.cross(normal, new Vector3d()).normalize(sign);
    }

    /** Level, and towards where the planet's axis points; at a pole, any way. */
    public Vector3d north() {
        return up.cross(east(), new Vector3d()).normalize();
    }

    /** Level, and the way the ground turns. */
    public Vector3d east() {
        Vector3d east = new Vector3d(0, 1, 0).cross(up);
        return east.length() < 1.0e-6 ? new Vector3d(1, 0, 0) : east.normalize();
    }
}
