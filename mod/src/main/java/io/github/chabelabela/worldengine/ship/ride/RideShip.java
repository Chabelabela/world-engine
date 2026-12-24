package io.github.chabelabela.worldengine.ship.ride;

import io.github.chabelabela.worldengine.nativebridge.ShipHolds;
import io.github.chabelabela.worldengine.ship.Shipyard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A ship as those aboard need it, on the server and on a client: where it is, and where its blocks are kept. */
public interface RideShip {
    int id();

    /** The plot block that is the ship's (0, 0, 0). */
    BlockPos anchor();

    /** The box around the ship's blocks, in its frame. */
    AABB box();

    /** Where the ship is this tick. */
    ShipFrame frame();

    /** Where the ship was the tick before. */
    ShipFrame before();

    /**
     * True while the ship is in orbit: it is then where its blocks are kept, and stays there, however it moves in space
     * (ADR 0001).
     */
    default boolean berthed() {
        ShipFrame frame = frame();
        return frame != null && frame.origin().x >= Shipyard.ORIGIN_X;
    }

    /** What pulls on those aboard while the ship is in orbit. */
    default Pull pull() {
        return Pull.NONE;
    }

    /**
     * How much of their usual weight those aboard feel while the ship is on a planet's side: all of it at rest and in
     * steady flight, none while the ship falls freely with them.
     */
    default double weight() {
        return 1;
    }

    /** How much of the sun the ship sees while it is in orbit: 1 in full sunlight, 0 in its planet's shadow. */
    default double daylight() {
        return 1;
    }

    /** Where the ship is for whoever looks at it now: on a client, where it is drawn. */
    default ShipFrame aimFrame() {
        return frame();
    }

    /** The spaces inside its hull and the water in them, as of this tick. */
    ShipHolds holds();

    /** False while its blocks aren't known yet: on a client that is still being sent them. */
    boolean known();

    /** The world box around the ship's blocks this tick. */
    default AABB worldBox() {
        return frame().worldBox(box());
    }

    /** How far the ship moves the world place {@code at} of it in a tick. */
    default Vec3 velocityAt(Vec3 at) {
        Vec3 ship = frame().toShip(at);
        return at.subtract(before().toWorld(ship));
    }

    /** The plot place of a place in the ship. */
    default Vec3 toPlot(Vec3 ship) {
        BlockPos anchor = anchor();
        return new Vec3(anchor.getX() + ship.x, anchor.getY() + ship.y, anchor.getZ() + ship.z);
    }
}
