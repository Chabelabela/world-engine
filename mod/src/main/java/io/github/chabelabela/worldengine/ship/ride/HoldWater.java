package io.github.chabelabela.worldengine.ship.ride;

import io.github.chabelabela.worldengine.nativebridge.ShipHolds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;

/**
 * The water inside a ship's hull (M2f). Whoever is there is in that water, if there is any, and not in the sea the hull
 * keeps out, whose blocks are in the same place.
 */
public final class HoldWater {
    /** Feet that stand on something are looked for this much higher: they may be a little inside of it. */
    private static final double RAISED = 0.05;
    /** Water is followed up through at most this many spaces, one full one after another. */
    private static final int MOST_SPACES = 8;

    /** What an entity's fluids are kept in, by {@code EntityFluidInteractionMixin}. */
    public interface Feeling {
        /** The entity is inside a ship's hull: only the ship's water counts for it. */
        boolean worldengine$inHold();
    }

    /** An entity that has a {@link Feeling}: every one, by {@code EntityMixin}. */
    public interface Feels {
        Feeling worldengine$feeling();
    }

    /** A space inside {@code ship}, which is at {@code frame}. */
    public record Place(RideShip ship, ShipFrame frame, int space) {
        /** How high the ship's water stands over {@code at}, a world place in this space; -infinity if it is dry. */
        public double surface(Vec3 at) {
            ShipHolds holds = ship.holds();
            Vec3 up = frame.turnToShip(new Vec3(0, 1, 0));
            Vec3 place = frame.toShip(at);
            double y = at.y;
            double top = Double.NEGATIVE_INFINITY;
            int in = space;
            for (int i = 0; i < MOST_SPACES && in >= 0; i++) {
                double level = holds.level(in);
                if (level != Double.POSITIVE_INFINITY) {
                    return Math.max(top, middle(holds, in).y + level);
                }
                // It is full up to its ceiling, and the water may go on above that.
                double way = up(holds, in, place, up) + 1.0E-3;
                place = place.add(up.scale(way));
                y += way;
                top = y;
                in = holds.at(place.x, place.y, place.z);
            }
            return top;
        }

        private Vec3 middle(ShipHolds holds, int i) {
            return frame.toWorld(new Vec3((holds.box(i, 0) + holds.box(i, 3)) / 2,
                    (holds.box(i, 1) + holds.box(i, 4)) / 2, (holds.box(i, 2) + holds.box(i, 5)) / 2));
        }

        /** How far it is from {@code from} to where {@code up} leaves space {@code i}. */
        private static double up(ShipHolds holds, int i, Vec3 from, Vec3 up) {
            double way = Double.POSITIVE_INFINITY;
            double[] at = {from.x, from.y, from.z};
            double[] to = {up.x, up.y, up.z};
            for (int k = 0; k < 3; k++) {
                if (Math.abs(to[k]) > 1.0E-9) {
                    way = Math.min(way, (holds.box(i, to[k] > 0 ? k + 3 : k) - at[k]) / to[k]);
                }
            }
            return Math.max(way, 0);
        }
    }

    /** What an entity in a hull feels: how high the water stands above its feet, and whether its eyes are in it. */
    public record Felt(double height, boolean eyes) {
    }

    private HoldWater() {
    }

    /** The space inside {@code ship}, being at {@code frame}, that the world place {@code at} is in, or null. */
    public static Place find(RideShip ship, ShipFrame frame, Vec3 at) {
        ShipHolds holds = ship.holds();
        if (holds.size() == 0) {
            return null;
        }
        Vec3 place = frame.toShip(at);
        int space = ship.box().contains(place) ? holds.at(place.x, place.y, place.z) : -1;
        return space < 0 ? null : new Place(ship, frame, space);
    }

    /** The space inside a ship that {@code at}, a place of {@code entity}, is in, or null. */
    private static Place find(Entity entity, Vec3 at) {
        Riding riding = Riding.of(entity);
        for (RideShip ship : RideShips.in(entity.level())) {
            Place place = find(ship, ShipRides.frame(riding, ship), at);
            if (place != null) {
                return place;
            }
        }
        return null;
    }

    /** What {@code entity} feels of a ship's water, or null if it isn't inside a ship's hull. */
    public static Felt feel(Entity entity) {
        if (RideShips.in(entity.level()).isEmpty()) {
            return null;
        }
        Vec3 feet = entity.position().add(0, RAISED, 0);
        Place in = find(entity, feet);
        if (in == null) {
            // Its feet may be in a block that has room in it, such as stairs.
            feet = entity.position().add(0, entity.getBbHeight() / 2, 0);
            in = find(entity, feet);
            if (in == null) {
                return null;
            }
        }
        double height = Math.max(0, in.surface(feet) - entity.getY());
        Vec3 eyes = new Vec3(entity.getX(), entity.getEyeY(), entity.getZ());
        Place seen = find(in.ship, in.frame, eyes);
        double above = seen != null ? seen.surface(eyes) : sea(entity.level(), eyes);
        return new Felt(height, eyes.y <= above);
    }

    /** How high the world's water stands in the block that {@code at} is in; -infinity if there is none. */
    private static double sea(Level level, Vec3 at) {
        BlockPos pos = BlockPos.containing(at);
        FluidState fluid = level.getFluidState(pos);
        return isWater(fluid) ? pos.getY() + fluid.getHeight(level, pos) : Double.NEGATIVE_INFINITY;
    }

    public static boolean isWater(FluidState fluid) {
        return fluid.is(FluidTags.WATER);
    }

    /** True if {@code fluid} is what a ship's water is. */
    public static boolean isWater(TagKey<Fluid> fluid) {
        Holder<Fluid> water = Fluids.WATER.builtInRegistryHolder();
        return water.is(fluid);
    }

    /** True if {@code entity} was inside a ship's hull when it last looked what fluid it is in. */
    public static boolean inHold(Entity entity) {
        return ((Feels) entity).worldengine$feeling().worldengine$inHold();
    }

    /** The ship whose hull {@code entity} is inside of, or null. */
    static RideShip shipAround(Entity entity) {
        Place place = inHold(entity) ? find(entity, entity.position().add(0, RAISED, 0)) : null;
        return place == null ? null : place.ship;
    }
}
