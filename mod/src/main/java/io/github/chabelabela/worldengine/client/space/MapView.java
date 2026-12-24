package io.github.chabelabela.worldengine.client.space;

import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/**
 * How the map is looked at (M3d): from {@code eye}, in metres along axes that don't turn, on a screen {@code width} by
 * {@code height}. {@code turn} turns those axes into the eye's: x right, y up, z towards who looks.
 */
public record MapView(Vector3d eye, Matrix3d turn, double unit, int width, int height) {
    /** The angle from the top of the screen to its bottom, in degrees. */
    public static final double FOV = 45;
    /** How much of the screen's height, from its middle to its top, one metre is that is one metre away. */
    private static final double FOCAL = 1 / Math.tan(Math.toRadians(FOV / 2));

    /** A point on the screen: x and y in its pixels from the top left, and how many metres it is away. */
    public record Spot(double x, double y, double away) {
    }

    /**
     * A look at {@code focus} from {@code distance} metres away, {@code yaw} round the planets' axis from the side of the
     * sun and {@code pitch} above their equator, in radians. Whoever would be in the body at {@code centre} with
     * {@code radius} is moved out of it.
     */
    public static MapView of(Vector3d focus, double yaw, double pitch, double distance, Vector3d centre, double radius,
            int width, int height) {
        Vector3d way = new Vector3d(Math.cos(pitch) * Math.cos(yaw), Math.sin(pitch), -Math.cos(pitch) * Math.sin(yaw));
        Vector3d eye = way.mul(distance, new Vector3d()).add(focus);
        Vector3d out = eye.sub(centre, new Vector3d());
        if (out.length() < radius * 1.02) {
            eye.set(out.normalize(radius * 1.02)).add(centre);
        }
        Vector3d back = eye.sub(focus, new Vector3d());
        if (back.length() < 1) {
            back.set(way);
        }
        back.normalize();
        Vector3d right = new Vector3d(-Math.sin(yaw), 0, -Math.cos(yaw));
        right.sub(new Vector3d(back).mul(right.dot(back))).normalize();
        Vector3d up = back.cross(right, new Vector3d());
        return new MapView(eye, new Matrix3d(right, up, back).transpose(), Math.max(1, eye.distance(focus)), width,
                height);
    }

    /** Where {@code place} is seen, or null if it is behind who looks. */
    public Spot spot(Vector3d place) {
        Vector3d at = turn.transform(place.sub(eye, new Vector3d()));
        if (at.z > -1.0e-3 * unit) {
            return null;
        }
        double scale = FOCAL * height / 2.0 / -at.z;
        return new Spot(width / 2.0 + at.x * scale, height / 2.0 - at.y * scale, -at.z);
    }

    /** How many pixels wide something {@code metres} wide is, {@code away} metres away. */
    public double pixels(double metres, double away) {
        return metres * FOCAL * height / 2 / away;
    }

    /** Whether a ball round {@code centre} with {@code radius} is before {@code place}. */
    public boolean hides(Vector3d centre, double radius, Vector3d place) {
        Vector3d way = place.sub(eye, new Vector3d());
        double far = way.length();
        way.div(far);
        Vector3d to = centre.sub(eye, new Vector3d());
        double along = to.dot(way);
        double beside = to.lengthSquared() - along * along;
        // What lies on the ball isn't behind it.
        double inside = radius * radius * 0.9999 - beside;
        return inside > 0 && along > 0 && along - Math.sqrt(inside) < far;
    }

    /**
     * What turns and moves a ball of radius 1 with its own axes, turned by {@code turned} radians round the planets', to
     * where one round {@code centre} with {@code radius} is seen. It is as much smaller as it is nearer.
     */
    public Matrix4f ball(Vector3d centre, double radius, double turned) {
        Vector3d at = turn.transform(centre.sub(eye, new Vector3d())).div(unit);
        return new Matrix4f().translation((float) at.x, (float) at.y, (float) at.z)
                .rotate(new Quaternionf().setFromNormalized(turn)).rotateY((float) turned)
                .scale((float) (radius / unit));
    }
}
