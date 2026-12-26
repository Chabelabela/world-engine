package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.ship.nav.Ways;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * How a ball is looked at that shows how a ship is turned (M5f): all directions are on it as they are around the ship,
 * and its middle is where the ship's {@code nose} points. {@code right} and {@code top} are the directions at its right
 * and top. All along axes that don't turn, as the {@code ways} are.
 */
record BallView(Ways ways, Vector3d up, Vector3d north, Vector3d east, Vector3d nose, Vector3d right, Vector3d top) {
    /**
     * For a ship whose axes {@code turn} takes to those that don't, with its {@code nose} and the way its pilot looks,
     * {@code ahead}, in its frame. The keys that turn it move the ball alike whichever its nose is: to lean forward
     * brings what is below the middle nearer to it.
     */
    static BallView of(Ways ways, Quaterniondc turn, Vector3dc nose, Vector3dc ahead) {
        Vector3d up = new Vector3d(0, 1, 0);
        Vector3d right = Math.abs(nose.dot(up)) < 0.9 ? nose.cross(up, new Vector3d()) : ahead.cross(up, new Vector3d());
        right.normalize();
        Vector3d top = right.cross(nose, new Vector3d()).normalize();
        return new BallView(ways, ways.up(), ways.north(), ways.east(), turn.transform(new Vector3d(nose)),
                turn.transform(right), turn.transform(top));
    }

    /** Where {@code way}, a unit vector, is on a ball of radius 1: to the right, up, and towards who looks at it. */
    Vector3d place(Vector3dc way) {
        return new Vector3d(way.dot(right), way.dot(top), way.dot(nose));
    }

    /** The unit vector that is {@code pitch} above the horizon at {@code heading} from north by east, in radians. */
    Vector3d way(double heading, double pitch) {
        double level = Math.cos(pitch);
        return new Vector3d().fma(level * Math.cos(heading), north).fma(level * Math.sin(heading), east)
                .fma(Math.sin(pitch), up);
    }

    /** How far the nose is above the horizon, in degrees. */
    double pitch() {
        return Math.toDegrees(Math.asin(Math.clamp(nose.dot(up), -1, 1)));
    }

    /** Where the nose points along the horizon, in degrees from north by east, 0 to 360. */
    double heading() {
        double heading = Math.toDegrees(Math.atan2(nose.dot(east), nose.dot(north)));
        return heading < 0 ? heading + 360 : heading;
    }
}
