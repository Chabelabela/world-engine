package io.github.chabelabela.worldengine.ship.ride;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.planet.SeamBand;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class SeamJumpTest {
    private static SeamBand band(int turns) {
        return new SeamBand(Planets.HOME, PlanetFace.E0, SeamBand.Side.WEST, PlanetFace.E3, turns, -128, 0, 0, 50,
                1000.5, -2000);
    }

    private static void near(Vec3 wanted, Vec3 is, String what) {
        assertEquals(0, wanted.distanceTo(is), 1e-9, what + ": " + is + ", wanted " + wanted);
    }

    /** A ship turned about all three axes. */
    private static ShipFrame tilted() {
        double n = Math.sqrt(0.3 * 0.3 + 0.5 * 0.5 + 0.2 * 0.2 + 0.7 * 0.7);
        return new ShipFrame(-70.25, 91, 12.5, 0.3 / n, 0.5 / n, -0.2 / n, 0.7 / n);
    }

    @Test
    void placesAndLooksGoWhereTheBandSays() {
        for (int turns = 0; turns < 4; turns++) {
            SeamBand band = band(turns);
            SeamJump jump = SeamJump.across(band);
            Vec3 at = new Vec3(-64.25, 80, 13.75);
            double[] twin = band.toTwin(at.x, at.z);
            near(new Vec3(twin[0], 80, twin[1]), jump.move(at), turns + " turns");
            // A look turned as a yaw is the look turned as a direction.
            near(Vec3.directionFromRotation(20, jump.turn(new ShipJump.Look(35, 20)).yaw()), jump.turn(Vec3.directionFromRotation(20, 35)),
                    turns + " turns, look");
        }
    }

    @Test
    void whateverIsAboardStaysInItsPlace() {
        for (int turns = 0; turns < 4; turns++) {
            SeamJump jump = SeamJump.across(band(turns));
            ShipFrame before = tilted();
            ShipFrame after = before.jump(jump);
            Vec3 place = new Vec3(3.5, -2, 7.25);
            near(jump.move(before.toWorld(place)), after.toWorld(place), turns + " turns");
            near(place, after.toShip(jump.move(before.toWorld(place))), turns + " turns, back");
        }
    }

    @Test
    void aShipGoesOnAsItDid() {
        for (int turns = 0; turns < 4; turns++) {
            SeamJump jump = SeamJump.across(band(turns));
            ShipMotion m = new ShipMotion(-64, 80, 13, 0, 0, 0, 1, -5, 2, 1, 0.1, 0.2, 0.3);
            ShipMotion now = jump.move(m);
            near(jump.turn(new Vec3(-5, 2, 1)), new Vec3(now.vx(), now.vy(), now.vz()), turns + " turns, speed");
            near(jump.turn(new Vec3(0.1, 0.2, 0.3)), new Vec3(now.wx(), now.wy(), now.wz()), turns + " turns, spin");
            // A tick of travel before the jump or after it: the same.
            Vec3 there = jump.move(new Vec3(-64 - 0.25, 80 + 0.1, 13 + 0.05));
            near(there, new Vec3(now.x() + now.vx() / 20, now.y() + now.vy() / 20, now.z() + now.vz() / 20),
                    turns + " turns, on");
        }
    }

    @Test
    void whereSomethingCrosses() {
        SeamBand band = band(0); // off E0's west edge
        double edge = Planets.HOME.layout().faceOriginX(PlanetFace.E0);
        // 36 blocks inside the face, it is 100 blocks from the band's middle.
        assertArrayEquals(new double[] {edge - 64, 60}, band.landing(edge + 36, 10, -2, 1), 1e-9);
        // Not on its way there: straight out.
        assertArrayEquals(new double[] {edge - 64, 10}, band.landing(edge + 36, 10, 3, 1), 1e-9);
        assertArrayEquals(new double[] {edge - 64, 10}, band.landing(edge + 36, 10, 0, 0), 1e-9);
        // Already past it.
        assertArrayEquals(new double[] {edge - 70, 10}, band.landing(edge - 70, 10, -2, 1), 1e-9);
    }
}
