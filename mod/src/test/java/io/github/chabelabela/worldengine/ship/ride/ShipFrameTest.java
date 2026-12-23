package io.github.chabelabela.worldengine.ship.ride;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class ShipFrameTest {
    static ShipFrame frame(double x, double y, double z, Quaterniond q) {
        return new ShipFrame(x, y, z, q.x, q.y, q.z, q.w);
    }

    static void assertClose(Vec3 expected, Vec3 actual, double tolerance) {
        assertTrue(expected.distanceTo(actual) <= tolerance, "expected " + expected + ", got " + actual);
    }

    private static final Quaterniond TURNED = new Quaterniond().rotateY(0.7).rotateX(0.4).rotateZ(-1.1);

    @Test
    void placesTurnAsJomlTurnsThem() {
        ShipFrame frame = frame(100, 64, -30, TURNED);
        Vec3 ship = new Vec3(3, -2, 7.5);
        Vector3d world = TURNED.transform(new Vector3d(3, -2, 7.5)).add(100, 64, -30);
        assertClose(new Vec3(world.x, world.y, world.z), frame.toWorld(ship), 1e-12);
        assertClose(ship, frame.toShip(frame.toWorld(ship)), 1e-12);
        assertClose(ship, frame.turnToShip(frame.turnToWorld(ship)), 1e-12);
    }

    @Test
    void theAxisNearestToUpIsUp() {
        assertEquals(Direction.UP, frame(0, 0, 0, new Quaterniond()).up(null));
        // On its side: a quarter turn about z takes the ship's x up; upside down, its y is down.
        assertEquals(Direction.EAST, frame(0, 0, 0, new Quaterniond().rotateZ(Math.PI / 2)).up(null));
        assertEquals(Direction.WEST, frame(0, 0, 0, new Quaterniond().rotateZ(-Math.PI / 2)).up(null));
        assertEquals(Direction.NORTH, frame(0, 0, 0, new Quaterniond().rotateX(Math.PI / 2)).up(null));
        assertEquals(Direction.DOWN, frame(0, 0, 0, new Quaterniond().rotateX(Math.PI)).up(Direction.UP));
    }

    @Test
    void theUpAxisHoldsOnNear45Degrees() {
        assertEquals(Direction.UP, frame(0, 0, 0, new Quaterniond().rotateZ(Math.toRadians(47))).up(Direction.UP));
        assertEquals(Direction.EAST, frame(0, 0, 0, new Quaterniond().rotateZ(Math.toRadians(47))).up(null));
        assertEquals(Direction.EAST, frame(0, 0, 0, new Quaterniond().rotateZ(Math.toRadians(51))).up(Direction.UP));
        assertEquals(Direction.EAST, frame(0, 0, 0, new Quaterniond().rotateZ(Math.toRadians(43))).up(Direction.EAST));
    }

    @Test
    void walkingRunsAlongTheDeck() {
        ShipFrame frame = frame(5, 6, 7, new Quaterniond().rotateY(0.3).rotateX(0.5));
        Direction up = frame.up(null);
        assertEquals(Direction.UP, up);
        Vec3 walk = new Vec3(0.2, 0, -0.1);
        Vec3 onDeck = frame.walkToShip(walk, up);
        assertEquals(0, onDeck.y, 1e-12, "along the deck");
        assertEquals(walk.length(), onDeck.length(), 1e-12, "as far as on level ground");
        assertTrue(frame.turnToWorld(onDeck).with(Direction.Axis.Y, 0).normalize().dot(walk.normalize()) > 0.98,
                "the way it looks");
        assertClose(new Vec3(0, -0.08, 0), frame.walkToShip(new Vec3(0, -0.08, 0), up), 1e-12);
        assertClose(walk, frame.walkToWorld(onDeck, up), 1e-12);
    }

    @Test
    void anUprightShipWalksAsTheWorldDoes() {
        ShipFrame frame = frame(5, 6, 7, new Quaterniond());
        Vec3 v = new Vec3(0.2, -0.08, -0.1);
        assertClose(v, frame.walkToShip(v, Direction.UP), 0);
    }

    @Test
    void headingsTurnClockwiseAsYawDoes() {
        ShipFrame before = frame(0, 0, 0, new Quaterniond().rotateY(0.2).rotateX(0.1));
        ShipFrame after = frame(0, 0, 0,
                new Quaterniond().rotateY(0.1).mul(new Quaterniond().rotateY(0.2).rotateX(0.1)));
        // Turning about +y takes south (yaw 0) towards east (yaw -90).
        assertEquals(-Math.toDegrees(0.1), before.yawTo(after), 1e-4);
        assertEquals(Math.toDegrees(0.1), after.yawTo(before), 1e-4);
        // The same rotation with the other sign of its quaternion is no turn at all.
        ShipFrame negated = new ShipFrame(0, 0, 0, 0, -Math.sin(0.1), 0, -Math.cos(0.1));
        assertEquals(0, frame(0, 0, 0, new Quaterniond().rotateY(0.2)).yawTo(negated), 1e-4);
    }

    @Test
    void aBoxTurnsIntoTheBoxAroundItsCorners() {
        ShipFrame frame = frame(10, 20, 30, TURNED);
        AABB box = new AABB(-1, 0, 2, 4, 3, 5);
        AABB world = frame.worldBox(box);
        double maxX = -Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        for (double x : new double[] {-1, 4}) {
            for (double y : new double[] {0, 3}) {
                for (double z : new double[] {2, 5}) {
                    Vec3 corner = frame.toWorld(new Vec3(x, y, z));
                    maxX = Math.max(maxX, corner.x);
                    minY = Math.min(minY, corner.y);
                }
            }
        }
        assertEquals(maxX, world.maxX, 1e-12);
        assertEquals(minY, world.minY, 1e-12);
    }
}
