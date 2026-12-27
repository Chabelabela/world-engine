package io.github.chabelabela.worldengine.ship.ride;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Moves an entity's box among a ship's blocks, in the ship's frame. The box is turned with the ship and stands along
 * the ship's axis that is nearest to up, so it fits the ship's corridors and doorways however the ship is tilted; from
 * there on this is vanilla's own collision: one axis at a time, the one it stands along first, with a step up.
 */
public final class ShipCollider {
    /** Two shapes this little into each other only touch, as in vanilla. */
    static final double EPSILON = 1.0E-7;
    /** A box stuck in blocks is moved at most this far to free it. */
    static final double MAX_FREEING = 1.25;

    /** A ship's blocks' collision shapes, in the ship's frame. */
    @FunctionalInterface
    public interface Blocks {
        /** The shapes that may touch {@code area}. */
        List<VoxelShape> in(AABB area);
    }

    /**
     * What a movement came to: {@code movement}, in the ship's frame, and what stopped it: something to the
     * {@code side}, {@code above} or {@code below}.
     */
    public record Moved(Vec3 movement, boolean side, boolean above, boolean below) {
        public boolean blocked() {
            return side || above || below;
        }
    }

    private ShipCollider() {
    }

    /** The box of an entity {@code width} wide and {@code height} high standing at {@code feet} along {@code up}. */
    public static AABB box(Vec3 feet, Direction up, double width, double height) {
        double r = width / 2;
        Vec3 head = feet.add(up.getStepX() * height, up.getStepY() * height, up.getStepZ() * height);
        double rx = up.getAxis() == Direction.Axis.X ? 0 : r;
        double ry = up.getAxis() == Direction.Axis.Y ? 0 : r;
        double rz = up.getAxis() == Direction.Axis.Z ? 0 : r;
        return new AABB(Math.min(feet.x, head.x) - rx, Math.min(feet.y, head.y) - ry, Math.min(feet.z, head.z) - rz,
                Math.max(feet.x, head.x) + rx, Math.max(feet.y, head.y) + ry, Math.max(feet.z, head.z) + rz);
    }

    /**
     * Moves {@code box} by {@code movement} as far as {@code blocks} let it. With {@code step} above 0, a box that
     * stands on something (it is {@code grounded}, or lands in this movement) and is stopped to the side climbs up to
     * {@code step} onto what stops it, as vanilla does.
     */
    public static Moved move(AABB box, Direction up, Vec3 movement, double step, boolean grounded, Blocks blocks) {
        if (movement.lengthSqr() == 0) {
            return new Moved(movement, false, false, false);
        }
        List<VoxelShape> shapes = blocks.in(box.expandTowards(movement).inflate(EPSILON));
        Vec3 moved = slide(box, up, movement, shapes);
        Direction.Axis upAxis = up.getAxis();
        int sign = up.getAxisDirection().getStep();
        double wantedUp = movement.get(upAxis) * sign;
        double movedUp = moved.get(upAxis) * sign;
        boolean stopped = Math.abs(wantedUp - movedUp) > EPSILON;
        boolean below = stopped && wantedUp < 0;
        boolean above = stopped && wantedUp > 0;
        boolean side = sideways(movement, moved, upAxis);
        if (step > 0 && side && (below || grounded)) {
            Vec3 stepped = step(box, up, movement, moved, below, step, blocks);
            if (stepped != null) {
                return new Moved(stepped, sideways(movement, stepped, upAxis), false, wantedUp < 0);
            }
        }
        return new Moved(moved, side, above, below);
    }

    private static Vec3 step(AABB box, Direction up, Vec3 movement, Vec3 moved, boolean below, double step,
            Blocks blocks) {
        Direction.Axis axis = up.getAxis();
        int sign = up.getAxisDirection().getStep();
        AABB from = below ? box.move(only(moved, axis)) : box;
        Vec3 sideways = movement.with(axis, 0);
        List<VoxelShape> shapes = blocks.in(from.expandTowards(sideways.with(axis, sign * step)).inflate(EPSILON));
        double feet = sign > 0 ? from.min(axis) : from.max(axis);
        double best = moved.with(axis, 0).lengthSqr() + EPSILON;
        double[] heights = shapes.stream().flatMapToDouble(s -> s.getCoords(axis).doubleStream())
                .map(c -> (c - feet) * sign).filter(h -> h >= 0 && h <= step).distinct().sorted().toArray();
        for (double height : heights) {
            Vec3 stepped = slide(from, up, sideways.with(axis, sign * height), shapes);
            if (stepped.with(axis, 0).lengthSqr() > best) {
                return stepped.with(axis, stepped.get(axis) + (below ? moved.get(axis) : 0));
            }
        }
        return null;
    }

    /** {@code movement}, one axis at a time, as far as {@code shapes} let it. */
    private static Vec3 slide(AABB box, Direction up, Vec3 movement, List<VoxelShape> shapes) {
        if (shapes.isEmpty()) {
            return movement;
        }
        Vec3 moved = Vec3.ZERO;
        for (Direction.Axis axis : order(up.getAxis(), movement)) {
            double wanted = movement.get(axis);
            if (wanted != 0) {
                moved = moved.with(axis, Shapes.collide(axis, box.move(moved), shapes, wanted));
            }
        }
        return moved;
    }

    /** The axis stood along first, then the one with the longer way to go. */
    private static Direction.Axis[] order(Direction.Axis up, Vec3 movement) {
        Direction.Axis a = up == Direction.Axis.X ? Direction.Axis.Y : Direction.Axis.X;
        Direction.Axis b = up == Direction.Axis.Z ? Direction.Axis.Y : Direction.Axis.Z;
        return Math.abs(movement.get(a)) < Math.abs(movement.get(b))
                ? new Direction.Axis[] {up, b, a} : new Direction.Axis[] {up, a, b};
    }

    private static boolean sideways(Vec3 wanted, Vec3 moved, Direction.Axis up) {
        for (Direction.Axis axis : Direction.Axis.VALUES) {
            if (axis != up && Math.abs(wanted.get(axis) - moved.get(axis)) > EPSILON) {
                return true;
            }
        }
        return false;
    }

    private static Vec3 only(Vec3 v, Direction.Axis axis) {
        return Vec3.ZERO.with(axis, v.get(axis));
    }

    /** True if {@code box} is clear of {@code blocks}, touching them at most. */
    public static boolean fits(AABB box, Blocks blocks) {
        AABB inside = box.deflate(EPSILON * 10);
        for (VoxelShape shape : blocks.in(inside)) {
            for (AABB b : shape.toAabbs()) {
                if (b.intersects(inside)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * The shortest way along one of the ship's axes that frees {@code box} from {@code blocks} it is inside, along
     * {@code up} if that is not much longer; zero if it is free, null if nothing within {@link #MAX_FREEING} frees it.
     */
    public static Vec3 free(AABB box, Direction up, Blocks blocks) {
        return free(box, up, blocks, null);
    }

    /**
     * {@link #free(AABB, Direction, Blocks)}, but only to where a straight line leads from {@code from}, where whoever is
     * freed was: a wall or a floor is no thicker than the way out of it. Null: from wherever it was.
     */
    public static Vec3 free(AABB box, Direction up, Blocks blocks, Vec3 from) {
        if (fits(box, blocks)) {
            return Vec3.ZERO;
        }
        List<AABB> near = new ArrayList<>();
        for (VoxelShape shape : blocks.in(box.inflate(MAX_FREEING))) {
            near.addAll(shape.toAabbs());
        }
        Vec3 best = null;
        double least = Double.MAX_VALUE;
        for (Direction direction : Direction.values()) {
            Direction.Axis axis = direction.getAxis();
            boolean positive = direction.getAxisDirection() == Direction.AxisDirection.POSITIVE;
            double push = 0;
            boolean free = false;
            // Each round leaves the blocks the box is in now; the next ones may be met on the way.
            while (!free && push <= MAX_FREEING) {
                AABB now = box.move(only(new Vec3(1, 1, 1), axis).scale(positive ? push : -push))
                        .deflate(EPSILON * 10);
                double further = push;
                free = true;
                for (AABB b : near) {
                    if (b.intersects(now)) {
                        free = false;
                        further = Math.max(further,
                                positive ? b.max(axis) - box.min(axis) : box.max(axis) - b.min(axis));
                    }
                }
                push = further;
            }
            double cost = direction == up ? push * 0.5 : push;
            Vec3 way = only(new Vec3(1, 1, 1), axis).scale(positive ? push : -push);
            if (free && push <= MAX_FREEING && cost < least
                    && (from == null || leads(from, box.getCenter().add(way), blocks))) {
                least = cost;
                best = way;
            }
        }
        return best;
    }

    /** Whether nothing is between {@code from} and {@code to}. What {@code from} is inside itself doesn't count. */
    static boolean leads(Vec3 from, Vec3 to, Blocks blocks) {
        for (VoxelShape shape : blocks.in(new AABB(from, to))) {
            for (AABB b : shape.toAabbs()) {
                if (!b.contains(from) && (b.contains(to) || b.clip(from, to).isPresent())) {
                    return false;
                }
            }
        }
        return true;
    }
}
