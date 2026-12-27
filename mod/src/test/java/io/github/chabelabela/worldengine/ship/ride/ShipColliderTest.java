package io.github.chabelabela.worldengine.ship.ride;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.stream.Stream;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.jupiter.api.Test;

class ShipColliderTest {
    private static final double WIDTH = 0.6;
    private static final double HEIGHT = 1.8;
    private static final double STEP = 0.6;

    private static ShipCollider.Blocks blocks(AABB... boxes) {
        List<VoxelShape> shapes = Stream.of(boxes).map(Shapes::create).toList();
        return area -> shapes.stream().filter(s -> s.bounds().inflate(0.01).intersects(area)).toList();
    }

    private static AABB cell(int x, int y, int z) {
        return new AABB(x, y, z, x + 1, y + 1, z + 1);
    }

    private static final AABB DECK = new AABB(-5, -1, -5, 5, 0, 5);

    private static ShipCollider.Moved move(Vec3 feet, Direction up, Vec3 movement, boolean grounded,
            ShipCollider.Blocks blocks) {
        return ShipCollider.move(ShipCollider.box(feet, up, WIDTH, HEIGHT), up, movement, STEP, grounded, blocks);
    }

    @Test
    void theDeckStopsAFall() {
        ShipCollider.Moved moved = move(new Vec3(0, 0.5, 0), Direction.UP, new Vec3(0.1, -1, 0), false, blocks(DECK));
        assertEquals(new Vec3(0.1, -0.5, 0), moved.movement());
        assertTrue(moved.below());
        assertFalse(moved.side());
        assertFalse(moved.above());
    }

    @Test
    void aSlabIsSteppedOntoAndAWallIsNot() {
        AABB slab = new AABB(1, 0, -5, 2, 0.5, 5);
        Vec3 walk = new Vec3(0.5, -0.08, 0);
        ShipCollider.Moved up = move(new Vec3(0.5, 0, 0), Direction.UP, walk, true, blocks(DECK, slab));
        assertEquals(new Vec3(0.5, 0.5, 0), up.movement());
        assertTrue(up.below(), "it stands on the slab");
        assertFalse(up.side());
        ShipCollider.Moved stopped = move(new Vec3(0.5, 0, 0), Direction.UP, walk, true, blocks(DECK, cell(1, 0, 0)));
        assertEquals(0.2, stopped.movement().x, 1e-12);
        assertEquals(0, stopped.movement().y, 1e-12);
        assertTrue(stopped.side());
        // In the air it can't.
        ShipCollider.Moved falling = move(new Vec3(0.5, 0.2, 0), Direction.UP, new Vec3(0.5, -0.1, 0), false,
                blocks(DECK, slab));
        assertEquals(0.2, falling.movement().x, 1e-12);
    }

    /** Every way a ship can lie: the same walk onto a slab and against a wall, whichever axis is up. */
    @Test
    void anyAxisCanBeUp() {
        for (Direction up : Direction.values()) {
            Vec3 u = new Vec3(up.getStepX(), up.getStepY(), up.getStepZ());
            Vec3 along = up.getAxis() == Direction.Axis.X ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
            Vec3 across = u.cross(along);
            AABB deck = spanned(u.scale(-1).add(along.scale(-5)).add(across.scale(-5)),
                    along.scale(5).add(across.scale(5)));
            AABB slab = spanned(along.add(across.scale(-5)), along.scale(2).add(u.scale(0.5)).add(across.scale(5)));
            Vec3 feet = along.scale(0.5);
            ShipCollider.Moved moved = move(feet, up, along.scale(0.5).add(u.scale(-0.08)), true, blocks(deck, slab));
            ShipFrameTest.assertClose(along.scale(0.5).add(u.scale(0.5)), moved.movement(), 1e-9);
            assertTrue(moved.below(), up + ": stands on the slab");
            ShipCollider.Moved fall = move(u.scale(0.5), up, u.scale(-2), false, blocks(deck));
            ShipFrameTest.assertClose(u.scale(-0.5), fall.movement(), 1e-9);
            assertTrue(fall.below());
            ShipCollider.Moved head = move(u.scale(0), up, u.scale(0.5), false,
                    blocks(deck, spanned(u.scale(2).add(along.scale(-3)).add(across.scale(-3)),
                            u.scale(3).add(along.scale(3)).add(across.scale(3)))));
            ShipFrameTest.assertClose(u.scale(0.2), head.movement(), 1e-9);
            assertTrue(head.above());
        }
    }

    private static AABB spanned(Vec3 a, Vec3 b) {
        return new AABB(a, b);
    }

    @Test
    void boxesThatOverlapAreFreed() {
        ShipCollider.Blocks deck = blocks(DECK);
        assertEquals(Vec3.ZERO, ShipCollider.free(ShipCollider.box(new Vec3(0, 0, 0), Direction.UP, WIDTH, HEIGHT),
                Direction.UP, deck));
        Vec3 up = ShipCollider.free(ShipCollider.box(new Vec3(0, -0.3, 0), Direction.UP, WIDTH, HEIGHT), Direction.UP,
                deck);
        ShipFrameTest.assertClose(new Vec3(0, 0.3, 0), up, 1e-9);
        // Lying in the corner of floor and wall, the wall becomes the floor: out of the old floor.
        ShipCollider.Blocks corner = blocks(DECK, new AABB(-1, 0, -5, 0, 5, 5));
        Vec3 out = ShipCollider.free(ShipCollider.box(new Vec3(0, 0.1, 0), Direction.EAST, WIDTH, HEIGHT),
                Direction.EAST, corner);
        ShipFrameTest.assertClose(new Vec3(0, 0.2, 0), out, 1e-9);
        // The nearest way out of a thin floor may lead through it, but not for who comes from above.
        ShipCollider.Blocks plate = blocks(new AABB(-5, -0.5, -5, 5, 0, 5));
        AABB sunk = ShipCollider.box(new Vec3(0, -0.4, 0), Direction.EAST, WIDTH, HEIGHT);
        assertTrue(ShipCollider.free(sunk, Direction.EAST, plate).y < 0);
        assertTrue(ShipCollider.free(sunk, Direction.EAST, plate, new Vec3(0, 1, 0)).y > 0);
        assertNull(ShipCollider.free(sunk, Direction.EAST, blocks(new AABB(-5, -0.5, -5, 5, 0, 5),
                new AABB(-5, 0.3, -5, 5, 5, 5)), new Vec3(0, 0.15, 0)), "no room above it");
        // Walled in on every side.
        assertNull(ShipCollider.free(ShipCollider.box(new Vec3(0, 0, 0), Direction.UP, WIDTH, HEIGHT), Direction.UP,
                blocks(new AABB(-5, -5, -5, 5, 5, 5))));
    }

    @Test
    void touchingIsNotOverlapping() {
        AABB box = ShipCollider.box(new Vec3(0.3, 0, 0), Direction.UP, WIDTH, HEIGHT);
        assertTrue(ShipCollider.fits(box, blocks(DECK, new AABB(-1, 0, -5, 0, 5, 5))));
        assertFalse(ShipCollider.fits(box.move(-0.01, 0, 0), blocks(DECK, new AABB(-1, 0, -5, 0, 5, 5))));
    }
}
