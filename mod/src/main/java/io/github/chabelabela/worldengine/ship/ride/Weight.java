package io.github.chabelabela.worldengine.ship.ride;

import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.planet.GroundWeight;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * The weight of everything in the universe. On a planet's ground it is what the planet makes it (M5g, {@link
 * GroundWeight}): on the moon, a sixth of what it is at home. Aboard ships it is up to the ship. In orbit (M3c), it is as
 * much of its usual one as the ship's {@link Pull} makes it, and none while the ship coasts; on a planet's side, as much
 * as something holds the ship up ({@link RideShip#weight}), and none while it falls freely. Whoever has none floats. They
 * push themselves off and along what is near them, about as fast as they walk; away from everything they only have the
 * little jets of their suit, and drift on for ever.
 *
 * <p>This is asked for every entity that moves, so what has nothing to do with ships costs next to nothing.
 */
public final class Weight {
    /** Feet hold on to the floor from this much of the usual weight on. */
    private static final double HOLDS = 0.05;
    /** The weight of players and most creatures, in blocks per tick². */
    private static final double USUAL = 0.08;
    /** What is this near, in blocks, one can push off from. */
    private static final double ARM = 0.6;
    /** How one gets faster by one's arms, in times of one's walking speed, and what is left of the speed after a tick. */
    private static final double PUSH = 0.4;
    private static final double PUSHING = 0.82;
    private static final double HOLDING_ON = 0.91;
    /** How one gets faster by the suit's jets, in blocks per tick², up to which speed. */
    private static final double JETS = 0.01;
    private static final double JETS_UP_TO = 0.4;
    /** How far from the ship's blocks its line lets a player go. */
    static final double LINE = ShipRides.ORBIT_REACH - 4;

    private Weight() {
    }

    /** The ship that says what {@code entity} weighs: the one in orbit it is at, or the one it is aboard. Or null. */
    private static RideShip with(Entity entity) {
        RideShip ship = Plots.at(entity.level(), entity.getX(), entity.getZ());
        if (ship != null) {
            return ship.berthed() ? ship : null;
        }
        ship = ShipRides.shipOf(entity);
        return ship != null && ship.frame() != null && !ship.berthed() ? ship : null;
    }

    /** What pulls {@code entity} at {@code ship}, in times of its usual weight. */
    private static Vec3 pull(RideShip ship, Entity entity) {
        return ship.berthed() ? ship.pull().at(ship.box(), ship.frame().toShip(entity.position()))
                : new Vec3(0, -ship.weight(), 0);
    }

    /** What of its {@code usual} weight {@code entity} has downwards ({@code EntityMixin}). */
    public static double of(Entity entity, double usual) {
        if (usual == 0) {
            return usual;
        }
        RideShip ship = with(entity);
        return ship == null ? usual * onGround(entity) : usual * Math.max(0, -pull(ship, entity).y);
    }

    /** What {@code entity} weighs on the ground under it, in times of its usual weight. */
    private static double onGround(Entity entity) {
        double share = GroundWeight.share(entity.getX(), entity.getZ());
        return share == 1 || !UniverseTime.isUniverse(entity.level()) ? 1 : share;
    }

    /**
     * How far {@code entity} would have fallen at home to hit the ground as hard as after {@code distance} here
     * ({@code LivingEntityMixin}).
     */
    public static double fallen(Entity entity, double distance) {
        return distance * onGround(entity);
    }

    /**
     * How {@code entity}, which has just climbed off the top of a ladder with {@code movement}, goes on ({@code
     * LivingEntityMixin}). At home its weight stops it within a tick or two. With less it would fly on, up against what
     * is above, instead of stepping off: so no more of its way up is left to it than its weight stops at once.
     */
    public static Vec3 overTheTop(Entity entity, Vec3 movement) {
        double weight = of(entity, USUAL);
        return weight >= USUAL ? movement : new Vec3(movement.x, Math.min(movement.y, weight), movement.z);
    }

    /** What pulls {@code entity} any other way than down, in blocks per tick². */
    public static Vec3 aside(Entity entity, double usual) {
        RideShip ship = with(entity);
        if (ship == null || entity.isNoGravity()) {
            return Vec3.ZERO;
        }
        Vec3 pull = pull(ship, entity);
        return new Vec3(pull.x, Math.max(0, pull.y), pull.z).scale(usual);
    }

    /** Whether {@code entity} floats: it has next to no weight. */
    public static boolean floats(Entity entity) {
        RideShip ship = with(entity);
        return ship != null && -pull(ship, entity).y < HOLDS;
    }

    /**
     * {@code LivingEntity.travelInAir} for those who float; false for all others. {@code input} is where they want to
     * go: left, up and forwards; players who are {@code jumping} want to go up, and down if they sneak.
     */
    public static boolean travel(LivingEntity entity, Vec3 input, boolean jumping) {
        RideShip ship = with(entity);
        if (ship == null) {
            return false;
        }
        Player player = entity instanceof Player p ? p : null;
        if (player != null) {
            if (ship.berthed()) {
                holdLine(player, ship);
            }
            if (player.getAbilities().flying) {
                return false;
            }
        }
        if (entity.isNoGravity()) {
            return false; // it flies as ever
        }
        Vec3 pull = pull(ship, entity);
        Vec3 velocity = entity.getDeltaMovement().add(new Vec3(pull.x, Math.max(0, pull.y), pull.z).scale(USUAL));
        if (-pull.y >= HOLDS) {
            entity.setDeltaMovement(velocity);
            return false;
        }
        Vec3 way = way(entity, input, player != null && jumping);
        boolean wants = way.lengthSqr() > 1.0e-6;
        boolean near = ship.berthed()
                ? !entity.level().noBlockCollision(entity, entity.getBoundingBox().inflate(ARM))
                : ShipRides.near(entity, ship, ARM);
        if (wants) {
            Vec3 faster = velocity.add(way.scale(near ? PUSH * entity.getSpeed() : JETS));
            boolean most = !near && faster.length() > JETS_UP_TO && faster.length() > velocity.length();
            velocity = most ? faster.scale(Math.max(JETS_UP_TO, velocity.length()) / faster.length()) : faster;
        }
        entity.setDeltaMovement(velocity);
        ShipRides.floatOff(entity);
        entity.move(MoverType.SELF, velocity);
        ShipRides.floatOff(entity);
        entity.setDeltaMovement(entity.getDeltaMovement().scale(near ? wants ? PUSHING : HOLDING_ON : 1));
        entity.resetFallDistance();
        return true;
    }

    /** Where {@code entity} wants to go, at most 1 long: players where they look, all others along the floor. */
    private static Vec3 way(LivingEntity entity, Vec3 input, boolean jumping) {
        double yaw = Math.toRadians(entity.getYRot());
        Vec3 left = new Vec3(Math.cos(yaw), 0, Math.sin(yaw));
        Vec3 way;
        if (entity instanceof Player player) {
            way = player.getLookAngle().scale(input.z).add(left.scale(input.x))
                    .add(0, (jumping ? 1 : 0) - (player.isShiftKeyDown() ? 1 : 0), 0);
        } else {
            way = new Vec3(-Mth.sin(yaw), 0, Mth.cos(yaw)).scale(input.z).add(left.scale(input.x)).add(0, input.y, 0);
        }
        return way.lengthSqr() > 1 ? way.normalize() : way;
    }

    /** A line holds {@code player} at the ship, however they move: nobody drifts off into space for good. */
    private static void holdLine(Player player, RideShip ship) {
        Vec3 place = ship.frame().toShip(player.position());
        Vec3 nearest = new Vec3(Mth.clamp(place.x, ship.box().minX, ship.box().maxX),
                Mth.clamp(place.y, ship.box().minY, ship.box().maxY),
                Mth.clamp(place.z, ship.box().minZ, ship.box().maxZ));
        Vec3 out = place.subtract(nearest);
        double beyond = out.length() - LINE;
        if (beyond > 0) {
            Vec3 way = out.normalize();
            Vec3 velocity = player.getDeltaMovement();
            double leaving = velocity.dot(way) + Math.min(beyond * 0.1, 0.4);
            if (leaving > 0) {
                player.setDeltaMovement(velocity.subtract(way.scale(leaving)));
            }
        }
    }
}
