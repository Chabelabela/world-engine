package io.github.chabelabela.worldengine.ship.ride;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class FrameJumpTest {
    private static final ShipFrame GROUND = frame(-70.25, 1563, 12.5, 0.3, 0.5, -0.2, 0.7);
    private static final ShipFrame BERTH = frame(20_000_256, 200, 256, 0, 0, 0, 1);

    private static ShipFrame frame(double x, double y, double z, double qx, double qy, double qz, double qw) {
        double n = Math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw);
        return new ShipFrame(x, y, z, qx / n, qy / n, qz / n, qw / n);
    }

    private static void near(Vec3 wanted, Vec3 is, double tolerance, String what) {
        assertEquals(0, wanted.distanceTo(is), tolerance, what + ": " + is + ", wanted " + wanted);
    }

    @Test
    void whateverIsAboardStaysInItsPlace() {
        for (ShipFrame[] way : new ShipFrame[][] {{GROUND, BERTH}, {BERTH, GROUND}}) {
            FrameJump jump = way[0].jumpTo(way[1]);
            Vec3 place = new Vec3(3.5, -2, 7.25);
            near(way[1].toWorld(place), jump.move(way[0].toWorld(place)), 1e-8, "place");
            near(way[1].turnToWorld(place), jump.turn(way[0].turnToWorld(place)), 1e-12, "direction");
            near(way[1].toWorld(place), way[0].jump(jump).toWorld(place), 1e-8, "frame");
        }
    }

    @Test
    void itsMotionIsTurned() {
        FrameJump jump = GROUND.jumpTo(BERTH);
        ShipMotion m = jump.move(ShipMotion.at(GROUND.origin().x, GROUND.origin().y, GROUND.origin().z));
        near(BERTH.origin(), new Vec3(m.x(), m.y(), m.z()), 1e-12, "origin");
        Vec3 v = new Vec3(5, -3, 2);
        ShipMotion moving = jump.move(new ShipMotion(0, 0, 0, 0, 0, 0, 1, v.x, v.y, v.z, 0, 0, 0));
        near(jump.turn(v), new Vec3(moving.vx(), moving.vy(), moving.vz()), 1e-12, "velocity");
    }

    @Test
    void looksPointTheSameWayAboard() {
        FrameJump jump = GROUND.jumpTo(BERTH);
        for (float yaw = -170; yaw <= 180; yaw += 35) {
            for (float pitch = -80; pitch <= 80; pitch += 20) {
                ShipJump.Look look = jump.turn(new ShipJump.Look(yaw, pitch));
                near(jump.turn(Vec3.directionFromRotation(pitch, yaw)),
                        Vec3.directionFromRotation(look.pitch(), look.yaw()), 1e-3, yaw + ", " + pitch);
            }
        }
    }

    @Test
    void someoneLookingStraightUpOrDownKeepsTheirHeading() {
        // A turn about the vertical alone: a look along it must turn as any other.
        ShipFrame turned = frame(0, 0, 0, 0, Math.sin(Math.toRadians(25)), 0, Math.cos(Math.toRadians(25)));
        FrameJump jump = frame(0, 0, 0, 0, 0, 0, 1).jumpTo(turned);
        for (float pitch : new float[] {-90, 0, 90}) {
            ShipJump.Look look = jump.turn(new ShipJump.Look(40, pitch));
            assertEquals(pitch, look.pitch(), 1e-2);
            assertEquals(40 - 50, look.yaw(), 1e-2, "at " + pitch);
        }
    }

    @Test
    void seamJumpsKeepLooksExactly() {
        ShipJump.Look look = new SeamJump(3, 0, 0).turn(new ShipJump.Look(725.5F, -12.25F));
        assertTrue(look.yaw() == 725.5F + 270 && look.pitch() == -12.25F, "not wrapped: " + look);
    }
}
