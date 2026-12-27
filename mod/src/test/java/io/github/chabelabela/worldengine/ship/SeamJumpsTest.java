package io.github.chabelabela.worldengine.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.ride.SeamJump;
import org.junit.jupiter.api.Test;

class SeamJumpsTest {
    private static ShipMotion at(double x) {
        return ShipMotion.at(x, 0, 0);
    }

    @Test
    void whatIsFromBeforeAJumpIsTakenAlong() {
        SeamJumps jumps = new SeamJumps();
        assertEquals(5, jumps.catchUp(1, at(5)).x());
        jumps.add(10, new SeamJump(0, 1000, 0)::move);
        assertEquals(1005, jumps.catchUp(9, at(5)).x(), "from before");
        assertEquals(1006, jumps.catchUp(10, at(6)).x(), "the last tick before it");
        assertEquals(1006, jumps.catchUp(10, at(6)).x(), "which may be asked for again");
        assertEquals(1007, jumps.catchUp(11, at(1007)).x(), "the first tick after it is over there already");
    }

    @Test
    void twoJumpsInARowAreMadeInOrder() {
        SeamJumps jumps = new SeamJumps();
        jumps.add(10, new SeamJump(2, 0, 0)::move);
        jumps.add(11, new SeamJump(0, 100, 0)::move);
        assertEquals(95, jumps.catchUp(10, at(5)).x(), 1e-12, "turned round, then moved");
        assertEquals(105, jumps.catchUp(11, at(5)).x(), 1e-12, "only moved");
        assertEquals(5, jumps.catchUp(12, at(5)).x(), 1e-12);
    }
}
