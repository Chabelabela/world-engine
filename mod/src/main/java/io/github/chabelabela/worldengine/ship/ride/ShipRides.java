package io.github.chabelabela.worldengine.ship.ride;

import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Entities aboard ships (M2d): how a ship stops, carries and pushes them.
 *
 * <p>An entity that lands on a ship is <em>aboard</em> it ({@link Riding}). From then on it keeps its place in the
 * ship: each tick, before it moves itself, it is carried along with the ship and turned with its heading, and its own
 * velocity is what it does relative to the ship. It stays aboard while it jumps, falls or flies about near the ship,
 * and leaves when it stands on something else, gets into the world's water, or gets {@link #REACH} blocks away from
 * the ship's blocks ({@link #ORBIT_REACH} in orbit); it then flies on with the speed the ship had there. The ship pushes
 * whatever else it runs into.
 *
 * <p>Collision is done in the ship's frame ({@link ShipCollider}), with a box that stands along the ship's axis that
 * is nearest to up. Walking runs along the deck as if it were level, so nobody slides about on a tilted ship; falling
 * runs down in the world.
 *
 * <p>This runs where an entity's movement is worked out: on a client for its own player, on the server for everything
 * else. For the others, on both sides, the place in the ship is told ({@link Riding#told}).
 */
public final class ShipRides {
    /** An entity this far from the box around the ship's blocks isn't aboard any more. */
    public static final double REACH = 4;
    /** The same for a ship in orbit, which whoever floats beside it keeps going along with. */
    public static final double ORBIT_REACH = 64;
    /** Leaning follows the ship's tilt by at most this much a tick (radians): a second for a quarter turn. */
    static final double LEAN_STEP = Math.PI / 40;
    /**
     * An entity whose feet are this little inside a ship's block still stands on it. A client's ship is up to a few
     * millimetres off the server's ({@code PoseCodec}), so whoever is put exactly on a deck may be a little in it, and
     * vanilla doesn't make movements as small as the one that would get it out.
     */
    static final double SUNK = 1.0 / 32;
    private static final double EPSILON = ShipCollider.EPSILON;

    private ShipRides() {
    }

    // ------------------------------------------------------------------------------------------------ who takes part

    /**
     * True if ships stop and carry {@code entity}: not ghosts, passengers (their vehicle is) or markers, nor arrows
     * unless they stick in one.
     */
    public static boolean takesPart(Entity entity) {
        return !entity.noPhysics && !entity.isSpectator() && !entity.isPassenger() && !entity.isRemoved()
                && entity.getPistonPushReaction() != PushReaction.IGNORE_ENTITY
                && !(entity instanceof BlockAttachedEntity) && !(entity instanceof SeatEntity)
                && (!(entity instanceof Projectile) || Riding.of(entity) != null && Riding.of(entity).stuck);
    }

    /** True if this side works out where {@code entity} goes, rather than being told. */
    public static boolean decides(Entity entity) {
        return entity.level().isClientSide() ? entity.isLocalInstanceAuthoritative()
                : !(entity instanceof ServerPlayer) && !(entity.getControllingPassenger() instanceof Player);
    }

    /** The ship {@code entity} is aboard, or null. */
    public static RideShip shipOf(Entity entity) {
        Riding riding = Riding.of(entity);
        return riding == null || riding.ship == 0 ? null : RideShips.get(entity.level(), riding.ship);
    }

    /**
     * Where {@code ship} is for an entity: for those aboard, where it was when it last carried them, as they are still
     * where it put them then.
     */
    static ShipFrame frame(Riding riding, RideShip ship) {
        return riding != null && riding.ship == ship.id() && riding.frame != null ? riding.frame : ship.frame();
    }

    /** As {@link #frame}, but where a ship {@code entity} isn't aboard is drawn: what it aims at. */
    static ShipFrame aimFrame(Entity entity, RideShip ship) {
        Riding riding = Riding.of(entity);
        return riding != null && riding.ship == ship.id() && riding.frame != null ? riding.frame : ship.aimFrame();
    }

    // ------------------------------------------------------------------------------------------------ moving

    /**
     * {@code Entity.collide} with ships: how far {@code entity} gets of the movement it {@code wanted}, {@code world}
     * being vanilla's own collision. Vanilla then compares the result with what was wanted to see what stopped the
     * entity; a ship turns movements as well as stopping them, so {@code setWanted} replaces what it compares with.
     */
    public static Vec3 collide(Entity entity, Vec3 wanted, UnaryOperator<Vec3> world, Consumer<Vec3> setWanted) {
        Riding riding = Riding.of(entity);
        if (riding != null) {
            riding.stoppedAside = false;
            if (riding.held) {
                setWanted.accept(new Vec3(0, -1, 0));
                return Vec3.ZERO;
            }
        }
        if (wanted.lengthSqr() == 0 || !takesPart(entity)) {
            return world.apply(wanted);
        }
        boolean decides = decides(entity);
        if (!decides && !entity.level().isClientSide()) {
            RideShip ship = shipOf(entity);
            return ship == null ? world.apply(wanted) : check(entity, riding, ship, wanted, setWanted);
        }
        List<RideShip> ships = near(entity, wanted, riding);
        for (RideShip ship : ships) {
            if (!ship.known()) {
                setWanted.accept(new Vec3(0, -1, 0)); // held up until its blocks are here
                return Vec3.ZERO;
            }
        }
        Vec3 movement = wanted;
        RideShip on = null;
        boolean above = false;
        boolean aside = false;
        for (RideShip ship : ships) {
            Through through = through(entity, riding, ship, movement);
            if (through != null) {
                movement = through.movement;
                above |= through.above;
                aside |= through.aside;
                if (through.below) {
                    on = ship;
                }
            }
        }
        Vec3 moved = world.apply(movement);
        boolean onWorld = movement.y < 0 && moved.y > movement.y + EPSILON;
        if (moved.distanceToSqr(movement) > EPSILON * EPSILON) {
            for (RideShip ship : ships) {
                moved = clip(entity, riding, ship, moved);
            }
        }
        if (decides) {
            // Whoever has hold of a ladder needn't stand on the ship. On the ground, one takes hold by walking into it.
            RideShip ladder = on == null && (aside || !onWorld) ? ladderOf(entity, riding, ships) : null;
            if (on != null) {
                stand(entity, on);
            } else if (ladder != null) {
                aboard(entity, ladder);
                Riding.of(entity).standing = false;
            } else if (riding != null && riding.ship != 0) {
                if (onWorld) {
                    leave(entity);
                } else {
                    riding.standing = false;
                }
            }
        }
        if (on != null || above || aside) {
            double y = moved.y;
            if (on != null || onWorld) {
                y = Math.min(y, 0) - 1;
            } else if (above || moved.y < movement.y - EPSILON) {
                y = Math.max(y, 0) + 1;
            }
            setWanted.accept(new Vec3(movement.x, y, movement.z));
            if (aside) {
                Riding.make(entity).stoppedAside = true;
            }
        }
        return moved;
    }

    /** Which of {@code ships} has a ladder, or anything else to climb, where {@code entity}'s feet are; or null. */
    private static RideShip ladderOf(Entity entity, Riding riding, List<RideShip> ships) {
        if (entity instanceof LivingEntity && !(entity instanceof Player player && player.getAbilities().flying)) {
            for (RideShip ship : ships) {
                BlockPos at = BlockPos.containing(ship.toPlot(frame(riding, ship).toShip(entity.position())));
                if (entity.level().getBlockState(at).is(BlockTags.CLIMBABLE)) {
                    return ship;
                }
            }
        }
        return null;
    }

    /** What a ship made of a movement: the {@code movement}, in the world, and what stopped it. */
    private record Through(Vec3 movement, boolean below, boolean above, boolean aside) {
    }

    /** {@code movement} as {@code ship} lets it; null if the ship has nothing to do with it. */
    private static Through through(Entity entity, Riding riding, RideShip ship, Vec3 movement) {
        ShipFrame frame = frame(riding, ship);
        boolean aboard = riding != null && riding.ship == ship.id();
        Direction up = aboard ? riding.up : frame.up(null);
        Vec3 feet = frame.toShip(entity.position());
        AABB box = ShipCollider.box(feet, up, entity.getBbWidth(), entity.getBbHeight());
        PlotBlocks blocks = PlotBlocks.of(ship, entity, ship.toPlot(feet).y);
        boolean walking = aboard && riding.standing && entity.onGround() && movement.y <= 0;
        double step = entity.maxUpStep();
        Vec3 wanted = walking ? frame.walkToShip(movement, up) : frame.turnToShip(movement);
        ShipCollider.Moved moved = move(box, up, wanted, step, entity.onGround(), blocks);
        if (!walking) {
            if (!moved.blocked()) {
                return null;
            }
            if (moved.below()) {
                // Falling runs down in the world, which is partly sideways in a tilted ship, but only until it lands.
                Direction.Axis axis = up.getAxis();
                Vec3 slide = frame.turnToShip(new Vec3(0, movement.y, 0)).with(axis, 0);
                if (slide.lengthSqr() > EPSILON * EPSILON) {
                    double fallen = Mth.clamp(moved.movement().get(axis) / wanted.get(axis), 0, 1);
                    wanted = wanted.subtract(slide.scale(1 - fallen));
                    moved = move(box, up, wanted, step, entity.onGround(), blocks);
                }
            }
        }
        if (moved.side()) {
            Vec3 velocity = entity.getDeltaMovement();
            Vec3 inShip = walking ? frame.walkToShip(velocity, up) : frame.turnToShip(velocity);
            for (Direction.Axis axis : Direction.Axis.VALUES) {
                if (axis != up.getAxis() && Math.abs(wanted.get(axis) - moved.movement().get(axis)) > EPSILON) {
                    inShip = inShip.with(axis, 0);
                }
            }
            entity.setDeltaMovement(walking ? frame.walkToWorld(inShip, up) : frame.turnToWorld(inShip));
        }
        return new Through(frame.turnToWorld(moved.movement()), moved.below(), moved.above(), moved.side());
    }

    /** {@link ShipCollider#move} for an entity, whose feet may be a little inside what it stands on ({@link #SUNK}). */
    private static ShipCollider.Moved move(AABB box, Direction up, Vec3 wanted, double step, boolean grounded,
            ShipCollider.Blocks blocks) {
        Vec3 lift = up(up).scale(SUNK);
        if (wanted.dot(lift) > 0) {
            return ShipCollider.move(box, up, wanted, step, grounded, blocks);
        }
        ShipCollider.Moved moved = ShipCollider.move(box.move(lift), up, wanted.subtract(lift), step, grounded,
                blocks);
        return moved.blocked() ? new ShipCollider.Moved(moved.movement().add(lift), moved.side(), moved.above(),
                moved.below()) : new ShipCollider.Moved(wanted, false, false, false);
    }

    /** The box of an entity standing at {@code feet}, but for the little its feet may be inside what it stands on. */
    static AABB aboveFeet(Vec3 feet, Direction up, double width, double height) {
        return ShipCollider.box(feet.add(up(up).scale(SUNK)), up, width, height - SUNK);
    }

    static Vec3 up(Direction up) {
        return new Vec3(up.getStepX(), up.getStepY(), up.getStepZ());
    }

    /** {@code movement} no further than {@code ship}'s blocks let it. */
    private static Vec3 clip(Entity entity, Riding riding, RideShip ship, Vec3 movement) {
        ShipFrame frame = frame(riding, ship);
        Direction up = riding != null && riding.ship == ship.id() ? riding.up : frame.up(null);
        Vec3 feet = frame.toShip(entity.position());
        ShipCollider.Moved moved = move(ShipCollider.box(feet, up, entity.getBbWidth(), entity.getBbHeight()), up,
                frame.turnToShip(movement), 0, false, PlotBlocks.of(ship, entity, ship.toPlot(feet).y));
        return moved.blocked() ? frame.turnToWorld(moved.movement()) : movement;
    }

    /**
     * On the server, a move of a player aboard, as its client worked it out: only the ship's blocks count. The client
     * saw the ship somewhere else in the world than the server has it by now, so the world around it would be another.
     */
    private static Vec3 check(Entity entity, Riding riding, RideShip ship, Vec3 wanted, Consumer<Vec3> setWanted) {
        ShipFrame frame = frame(riding, ship);
        Vec3 feet = frame.toShip(entity.position());
        ShipCollider.Moved moved = move(ShipCollider.box(feet, riding.up, entity.getBbWidth(), entity.getBbHeight()),
                riding.up, frame.turnToShip(wanted), entity.maxUpStep(), true,
                PlotBlocks.of(ship, entity, ship.toPlot(feet).y));
        Vec3 movement = moved.blocked() ? frame.turnToWorld(moved.movement()) : wanted;
        setWanted.accept(moved.below() ? movement.with(Direction.Axis.Y, Math.min(movement.y, 0) - 1) : movement);
        return movement;
    }

    /** The ships {@code entity} may touch while it moves by {@code movement}, the one it is aboard first. */
    private static List<RideShip> near(Entity entity, Vec3 movement, Riding riding) {
        List<RideShip> near = List.of();
        AABB area = null;
        for (RideShip ship : RideShips.in(entity.level())) {
            if (area == null) {
                // Its box stands along the ship rather than upright, so it reaches as far sideways as it is high.
                area = entity.getBoundingBox().expandTowards(movement).inflate(entity.getBbHeight() + 1);
                near = new ArrayList<>(2);
            }
            if (riding != null && riding.ship == ship.id()) {
                near.addFirst(ship); // even if it has just been put elsewhere: it takes the entity along in its tick
            } else if (ship.worldBox().intersects(area)) {
                near.add(ship);
            }
        }
        return near;
    }

    // ------------------------------------------------------------------------------------------------ coming and going

    /** {@code entity} stands on {@code ship}: it is aboard from now on, if it wasn't yet. */
    private static void stand(Entity entity, RideShip ship) {
        aboard(entity, ship);
        Riding.of(entity).standing = true;
    }

    private static void aboard(Entity entity, RideShip ship) {
        Riding riding = Riding.make(entity);
        if (riding.ship != ship.id()) {
            leave(entity);
            riding.ship = ship.id();
            riding.frame = ship.frame();
            riding.up = ship.frame().up(null);
            riding.told = null;
            riding.boarded = true;
            entity.setDeltaMovement(entity.getDeltaMovement().subtract(ship.velocityAt(entity.position())));
        }
    }

    /** {@code entity}, whose velocity is relative to {@code ship}, is aboard it from now on, though not standing. */
    static void board(Entity entity, RideShip ship) {
        Riding riding = Riding.make(entity);
        forget(riding);
        riding.ship = ship.id();
        riding.frame = ship.frame();
        riding.up = ship.frame().up(null);
    }

    /** {@code arrow} sticks in {@code ship} where it is, and stays there until it {@link #leave leaves}. */
    public static void stick(Entity arrow, RideShip ship) {
        board(arrow, ship);
        Riding.of(arrow).stuck = true;
    }

    /** {@code entity} isn't aboard any ship any more: it goes on with the speed the ship had there. */
    public static void leave(Entity entity) {
        Riding riding = Riding.of(entity);
        if (riding == null || riding.ship == 0) {
            return;
        }
        RideShip ship = RideShips.get(entity.level(), riding.ship);
        if (ship != null && decides(entity)) {
            entity.setDeltaMovement(entity.getDeltaMovement().add(ship.velocityAt(entity.position())));
        }
        forget(riding);
    }

    private static void forget(Riding riding) {
        riding.ship = 0;
        riding.frame = null;
        riding.boarded = false;
        riding.standing = false;
        riding.stuck = false;
        riding.seated = false;
        riding.support = null;
        riding.told = null;
        riding.asked = null;
        riding.seat = null;
    }

    /** {@code entity} isn't aboard any ship any more, having been put somewhere else. */
    public static void takeOff(Entity entity) {
        Riding riding = Riding.of(entity);
        if (riding != null) {
            forget(riding);
        }
    }

    /** How far from the box around {@code ship}'s blocks those aboard may be. */
    static double reach(RideShip ship) {
        return ship.berthed() ? ORBIT_REACH : REACH;
    }

    /** True if an entity aboard at {@code place} of {@code ship}, standing along {@code up}, is near enough to stay. */
    static boolean inReach(RideShip ship, Vec3 place) {
        return ship.box().inflate(reach(ship)).contains(place);
    }

    // ------------------------------------------------------------------------------------------------ being carried

    /**
     * A ship that goes further than this in a tick takes those aboard along through whatever is in the world: it was put
     * elsewhere, or flies over 640 m/s, and looking at all there is on the way would take too long.
     */
    static final double MAX_FLOWN = 32;

    /**
     * One tick of ships moving, for an entity whose movement is worked out here, before it moves itself: it is carried
     * by the ship it is aboard and pushed by the others.
     */
    public static void follow(Entity entity) {
        Riding riding = Riding.of(entity);
        if (riding != null) {
            riding.carried = Vec3.ZERO;
            riding.turned = 0;
        }
        if (takesPart(entity)) {
            if (riding != null && riding.ship != 0) {
                RideShip ship = RideShips.get(entity.level(), riding.ship);
                if (ship == null) {
                    forget(riding);
                } else {
                    carry(entity, riding, ship);
                    if (!inReach(ship, ship.frame().toShip(entity.position()))
                            || !riding.standing && entity.isInWater() && !HoldWater.inHold(entity)) {
                        if (entity.level().isClientSide()) {
                            // Here it moves only after this, in this tick already with the speed the ship has.
                            entity.setPos(entity.position().subtract(riding.carried));
                            riding.carried = Vec3.ZERO;
                        }
                        leave(entity);
                    }
                }
            }
            if ((riding == null || riding.ship == 0) && entity.isInWater()) {
                RideShip ship = HoldWater.shipAround(entity);
                if (ship != null) { // it swims in the ship's hold
                    aboard(entity, ship);
                    Riding.of(entity).standing = false;
                }
            }
            push(entity);
        } else if (riding != null) {
            forget(riding);
        }
        lean(entity);
    }

    /** Moves {@code entity} with the ship it is aboard, from where the ship last had it to where it is now. */
    private static void carry(Entity entity, Riding riding, RideShip ship) {
        ShipFrame from = riding.frame;
        ShipFrame to = ship.frame();
        boolean boarded = riding.boarded;
        riding.boarded = false;
        if (from.samePlace(to) && to.up(riding.up) == riding.up) {
            if (boarded) {
                getOut(entity, riding, ship, turnedInside(entity, riding));
            }
            return;
        }
        Vec3 at = entity.position();
        Vec3 way = to.toWorld(from.toShip(at)).subtract(at);
        Vec3 carried = throughWorld(entity, way);
        entity.setPos(at.add(carried));
        riding.carried = carried;
        riding.frame = to;
        turn(entity, riding, from.yawTo(to));
        Direction up = to.up(riding.up);
        Vec3 middle = middle(entity, riding.frame.toShip(entity.position()), riding.up);
        if (riding.stuck) {
            riding.up = up;
        } else if (up == riding.up.getOpposite()) {
            turnOver(entity, riding, up);
            riding.boarded = false;
            getOut(entity, riding, ship, middle);
        } else if (up != riding.up) {
            Direction before = riding.up;
            riding.up = up;
            if (!getOut(entity, riding, ship, middle)) {
                // Its feet would stay where they are, but beside a wall there is no room to lie down that way.
                boolean turning = riding.turnsOver;
                riding.up = before;
                turnOver(entity, riding, up);
                riding.boarded = false;
                if (!getOut(entity, riding, ship, middle)) {
                    // No room that way either: as before, until there is some.
                    turnOver(entity, riding, before);
                    riding.boarded = false;
                    riding.turnsOver = turning;
                }
            }
        } else if (boarded || carried.distanceToSqr(way) > EPSILON * EPSILON) {
            getOut(entity, riding, ship, turnedInside(entity, riding));
        }
    }

    /** Where {@code entity}'s middle is, if it only just turned over about it in its ship; null if it came otherwise. */
    private static Vec3 turnedInside(Entity entity, Riding riding) {
        return riding.turnsOver ? middle(entity, riding.frame.toShip(entity.position()), riding.up) : null;
    }

    /** The middle of {@code entity} that stands along {@code up} at {@code feet}. */
    private static Vec3 middle(Entity entity, Vec3 feet, Direction up) {
        return feet.add(up(up).scale(entity.getBbHeight() / 2));
    }

    /** How far, in a ship, one's feet are moved when they turn about their middle to stand along {@code to}. */
    private static Vec3 turnedOver(Entity entity, Direction from, Direction to) {
        return up(from).subtract(up(to)).scale(entity.getBbHeight() / 2);
    }

    /**
     * What is up aboard has changed for {@code entity} at once, and not as a ship slowly rolls over: it turns to stand
     * along {@code up}, about its middle, as then it needs the least room. If its feet stayed where they are instead, all
     * of it would be in the deck of a ship that is upside down now, and come out on the other side.
     */
    private static void turnOver(Entity entity, Riding riding, Direction up) {
        Vec3 feet = turnedOver(entity, riding.up, up);
        Vec3 way = riding.frame.turnToWorld(feet);
        entity.setPos(entity.position().add(way));
        entity.xo += way.x;
        entity.yo += way.y;
        entity.zo += way.z;
        entity.xOld += way.x;
        entity.yOld += way.y;
        entity.zOld += way.z;
        riding.told = riding.told == null ? null : riding.told.add(feet);
        riding.asked = riding.asked == null ? null : riding.asked.add(feet);
        riding.up = up;
        riding.boarded = true;
        riding.turnsOver = true;
    }

    /**
     * Whether {@code entity}, whose place in {@code ship} is told, can have turned over to stand along {@code up} at
     * {@code place}: about its feet or its middle, and then out of the blocks it would have been in.
     */
    static boolean canTurnOver(Entity entity, RideShip ship, Vec3 place, Direction up) {
        Riding riding = Riding.of(entity);
        Vec3 over = riding.told.add(turnedOver(entity, riding.up, up));
        double far = ShipCollider.MAX_FREEING + 0.5; // it may have been moving, too
        return (place.closerThan(riding.told, far) || place.closerThan(over, far)) && ship.frame().axis(up).y > 0
                && fitsAt(entity, ship, place, up) && ShipCollider.leads(middle(entity, riding.told, riding.up),
                middle(entity, place, up), PlotBlocks.of(ship, entity, ship.toPlot(place).y));
    }

    /**
     * Moves {@code entity}, aboard {@code ship}, out of the ship's blocks it is inside, if any and if not too deep, and
     * unless that leads through others from {@code middle}, where its middle was (null: wherever that was). False if it
     * is still inside them.
     */
    private static boolean getOut(Entity entity, Riding riding, RideShip ship, Vec3 middle) {
        Vec3 feet = riding.frame.toShip(entity.position());
        if (fitsAt(entity, ship, feet, riding.up)) {
            return true;
        }
        Vec3 out = ShipCollider.free(ShipCollider.box(feet, riding.up, entity.getBbWidth(), entity.getBbHeight()),
                riding.up, PlotBlocks.of(ship, entity, ship.toPlot(feet).y), middle);
        if (out != null) {
            entity.setPos(riding.frame.toWorld(feet.add(out)));
        }
        return out != null;
    }

    /** As much of {@code way} as the world's blocks let {@code entity} go. */
    private static Vec3 throughWorld(Entity entity, Vec3 way) {
        if (way.lengthSqr() > MAX_FLOWN * MAX_FLOWN) {
            return way;
        }
        return Entity.collideBoundingBox(entity, way, entity.getBoundingBox(), entity.level(), List.of());
    }

    private static void turn(Entity entity, Riding riding, float degrees) {
        if (degrees == 0) {
            return;
        }
        riding.turned = degrees;
        entity.setYRot(entity.getYRot() + degrees);
        if (entity instanceof LivingEntity living) {
            living.yBodyRot += degrees;
            living.yHeadRot += degrees;
        }
    }

    /** Ships that moved this tick push {@code entity} out of their way, unless it is aboard them. */
    private static void push(Entity entity) {
        for (RideShip ship : RideShips.in(entity.level())) {
            ShipFrame before = ship.before();
            ShipFrame now = ship.frame();
            if (before.samePlace(now) || Riding.ship(entity) == ship.id() || !ship.known()
                    || !swept(ship).intersects(entity.getBoundingBox().inflate(entity.getBbHeight()))) {
                continue;
            }
            // The entity stays where it is in the world, so in the ship it moves the other way.
            Vec3 at = entity.position();
            Vec3 from = before.toShip(at);
            Vec3 way = now.toShip(at).subtract(from);
            Direction up = now.up(null);
            AABB box = ShipCollider.box(from, up, entity.getBbWidth(), entity.getBbHeight());
            PlotBlocks blocks = PlotBlocks.of(ship, entity, ship.toPlot(from).y);
            ShipCollider.Moved moved = ShipCollider.move(box, up, way, 0, false, blocks);
            if (!moved.blocked()) {
                continue;
            }
            Vec3 pushed = throughWorld(entity, now.toWorld(from.add(moved.movement())).subtract(at));
            entity.setPos(at.add(pushed));
            if (moved.below() && decides(entity)) {
                // The deck came up under it.
                stand(entity, ship);
                entity.setDeltaMovement(entity.getDeltaMovement().with(Direction.Axis.Y, 0));
                entity.setOnGround(true);
            }
        }
    }

    /** The world box around everywhere {@code ship}'s blocks were this tick. */
    public static AABB swept(RideShip ship) {
        return ship.worldBox().minmax(ship.before().worldBox(ship.box()));
    }

    /** Eases {@code entity}'s lean towards the way it stands: along its ship, or upright. */
    static void lean(Entity entity) {
        Riding riding = Riding.of(entity);
        if (riding == null) {
            return;
        }
        RideShip ship = riding.ship == 0 ? null : RideShips.get(entity.level(), riding.ship);
        Vec3 towards = ship == null ? Riding.UPRIGHT : ship.frame().axis(riding.up);
        riding.leanBefore = riding.lean;
        double angle = Math.acos(Mth.clamp(riding.lean.dot(towards), -1, 1));
        riding.turnsOver &= angle > LEAN_STEP / 2;
        riding.lean = angle <= LEAN_STEP ? towards : lean(riding.lean, towards, entity.getLookAngle());
    }

    /** {@code from} a step nearer to {@code towards}; if that is just the opposite, to the side of who {@code looks}. */
    private static Vec3 lean(Vec3 from, Vec3 towards, Vec3 looks) {
        Vec3 way = towards.subtract(from.scale(from.dot(towards)));
        if (way.lengthSqr() < 1.0E-6) {
            way = looks.cross(from);
        }
        if (way.lengthSqr() < 1.0E-6) {
            way = from.cross(Math.abs(from.x) < 0.5 ? new Vec3(1, 0, 0) : new Vec3(0, 0, 1));
        }
        return from.scale(Math.cos(LEAN_STEP)).add(way.normalize().scale(Math.sin(LEAN_STEP))).normalize();
    }

    // ------------------------------------------------------------------------------------------------ jumping

    /**
     * {@code entity}, aboard a ship that jumps, goes with it, and so does whoever rides it: all of what they do in the
     * world is where the ship goes, and what they did a tick ago too, by the jump {@code before} takes that along by.
     */
    public static void jump(Entity entity, ShipJump jump, ShipJump before) {
        jumpAlone(entity, jump, before);
        entity.getIndirectPassengers().forEach(passenger -> jumpAlone(passenger, jump, before));
    }

    private static void jumpAlone(Entity entity, ShipJump jump, ShipJump before) {
        Vec3 last = before.move(new Vec3(entity.xo, entity.yo, entity.zo));
        Vec3 old = before.move(new Vec3(entity.xOld, entity.yOld, entity.zOld));
        entity.setPos(jump.move(entity.position()));
        entity.xo = last.x;
        entity.yo = last.y;
        entity.zo = last.z;
        entity.xOld = old.x;
        entity.yOld = old.y;
        entity.zOld = old.z;
        // What stands is always about to fall; that stays straight down, or it would slip across the deck.
        Vec3 falling = entity.onGround() ? new Vec3(0, entity.getDeltaMovement().y, 0) : Vec3.ZERO;
        entity.setDeltaMovement(jump.turn(entity.getDeltaMovement().subtract(falling)).add(falling));
        ShipJump.Look faces = jump.turn(new ShipJump.Look(entity.getYRot(), entity.getXRot()));
        ShipJump.Look faced = before.turn(new ShipJump.Look(entity.yRotO, entity.xRotO));
        boolean turned = faces.yaw() != entity.getYRot();
        entity.setYRot(faces.yaw());
        entity.setXRot(faces.pitch());
        entity.yRotO = near(faced.yaw(), faces.yaw());
        entity.xRotO = faced.pitch();
        if (entity instanceof LivingEntity living) {
            living.yBodyRot = yaw(jump, living.yBodyRot);
            living.yBodyRotO = near(yaw(before, living.yBodyRotO), living.yBodyRot);
            living.yHeadRot = yaw(jump, living.yHeadRot);
            living.yHeadRotO = near(yaw(before, living.yHeadRotO), living.yHeadRot);
            if (turned && entity.level().isClientSide()) {
                living.lerpHeadTo(living.yHeadRot, 1); // it was turning to a look from before; the next is on its way
            }
        }
        if (entity instanceof Mob mob && !entity.level().isClientSide()) {
            LookControl look = mob.getLookControl();
            if (look.isLookingAtTarget()) {
                look.setLookAt(jump.move(new Vec3(look.getWantedX(), look.getWantedY(), look.getWantedZ())));
            }
            mob.getNavigation().stop(); // its path is on the other side
        }
        entity.getInterpolation().cancel(); // it led to where the entity would have been
        Riding riding = Riding.of(entity);
        if (riding != null) {
            riding.frame = riding.frame == null ? null : riding.frame.jump(jump);
            riding.lean = jump.turn(riding.lean);
            riding.leanBefore = before.turn(riding.leanBefore);
            riding.carried = jump.turn(riding.carried);
            if (riding.ship != 0 && riding.frame != null && !riding.seated && !riding.stuck) {
                // On its side on the ground, a ship is upright in orbit, or the other way round.
                Direction up = riding.frame.up(riding.up);
                if (up != riding.up) {
                    turnOver(entity, riding, up);
                }
            }
        }
    }

    /**
     * {@code entity}, aboard a ship that comes apart, stays with the piece that is the ship {@code to} from now on, whose
     * plot is {@code shift} away: it has the same place there. In orbit, where a ship is at its plot, it goes there.
     */
    public static void part(Entity entity, RideShip to, PlotShift shift) {
        if (to.berthed()) {
            jump(entity, shift, shift);
        }
        partAlone(entity, to, shift);
        entity.getIndirectPassengers().forEach(passenger -> partAlone(passenger, to, shift));
    }

    private static void partAlone(Entity entity, RideShip to, PlotShift shift) {
        Riding riding = Riding.of(entity);
        if (riding == null || riding.ship == 0) {
            return;
        }
        riding.ship = to.id();
        riding.frame = to.berthed() ? to.frame() : riding.frame; // else that of the whole, which it was a piece of
        riding.support = riding.support == null ? null : shift.move(riding.support);
        riding.seat = riding.seat == null ? null : shift.move(riding.seat);
    }

    /** A body's or a head's yaw after {@code jump}. */
    private static float yaw(ShipJump jump, float yaw) {
        return jump.turn(new ShipJump.Look(yaw, 0)).yaw();
    }

    /** {@code yaw} as the angle that is nearest to {@code to}, so that nothing turns the long way round. */
    private static float near(float yaw, float to) {
        return to + Mth.wrapDegrees(yaw - to);
    }

    // ------------------------------------------------------------------------------------------------ being told

    /**
     * Puts {@code entity} at its {@code place} in {@code ship}, standing along {@code up}, as its client (a player on
     * the server) or the server (anything on a client) told. Each tick it must then be put at {@link #toldPosition}.
     */
    public static void tell(Entity entity, RideShip ship, Vec3 place, Direction up, boolean standing) {
        Riding riding = Riding.make(entity);
        if (riding.ship != ship.id()) {
            forget(riding);
            riding.ship = ship.id();
        }
        riding.frame = ship.frame();
        riding.told = place;
        riding.up = up;
        riding.standing = standing;
    }

    /**
     * {@code entity} sits in a seat of {@code ship}, its feet at {@code place}: upright in the ship, and turned with it
     * at once, unlike one who stands on it.
     */
    public static void sit(Entity entity, RideShip ship, Vec3 place) {
        tell(entity, ship, place, Direction.UP, false);
        Riding riding = Riding.of(entity);
        riding.seated = true;
        riding.asked = null;
        riding.landing = 0;
        riding.held = false;
        riding.carried = Vec3.ZERO;
        riding.turned = 0;
        riding.leanBefore = ship.before().axis(Direction.UP);
        riding.lean = ship.frame().axis(Direction.UP);
    }

    /**
     * Where {@code entity} is in the world by the place it was told to have in its ship, where the ship is by now; null
     * if it wasn't told any. It must be put there.
     */
    public static Vec3 toldPosition(Entity entity) {
        Riding riding = Riding.of(entity);
        if (riding == null || riding.ship == 0 || riding.told == null) {
            return null;
        }
        RideShip ship = RideShips.get(entity.level(), riding.ship);
        if (ship == null) {
            return null;
        }
        riding.frame = ship.frame();
        return riding.frame.toWorld(riding.told);
    }

    /**
     * On a client, shows {@code entity} at {@code place} of {@code ship}, come from {@code before} (null: from wherever
     * it was) a tick ago, each where the ship was then.
     */
    public static void show(Entity entity, RideShip ship, Vec3 before, Vec3 place, Direction up, boolean standing) {
        Riding riding = Riding.of(entity);
        if (before != null && riding != null && riding.ship == ship.id() && riding.up != up) {
            Vec3 turned = before.add(turnedOver(entity, riding.up, up));
            if (turned.distanceToSqr(place) < before.distanceToSqr(place)) {
                before = turned; // it turned over there
                riding.turnsOver = true;
            }
        }
        tell(entity, ship, place, up, standing);
        if (!entity.isPassenger()) {
            Vec3 now = ship.frame().toWorld(place);
            Vec3 old = before == null ? entity.oldPosition() : ship.before().toWorld(before);
            entity.setOldPosAndRot(old, entity.yRotO, entity.xRotO);
            entity.setPos(now);
            Riding.of(entity).carried = before == null ? now.subtract(old)
                    : now.subtract(old).subtract(ship.frame().turnToWorld(place.subtract(before)));
        }
        lean(entity);
    }

    /** One tick of an entity that is aboard no ship, but may still lean from one it was aboard. */
    public static void standUpright(Entity entity) {
        Riding riding = Riding.of(entity);
        if (riding != null) {
            forget(riding);
            riding.carried = Vec3.ZERO;
            lean(entity);
        }
    }

    /** On a client, puts its player at {@code place} of {@code ship}, standing still along {@code up}. */
    public static void putAboard(Entity entity, RideShip ship, Vec3 place, Direction up) {
        Riding riding = Riding.make(entity);
        forget(riding);
        riding.held = false;
        riding.ship = ship.id();
        riding.frame = ship.frame();
        riding.up = up;
        entity.setPos(ship.frame().toWorld(place));
        Direction now = ship.frame().up(up);
        if (now != up) { // since they were there last, the ship has come to lie another way
            turnOver(entity, riding, now);
        }
        entity.setOldPosAndRot();
        entity.setDeltaMovement(Vec3.ZERO);
    }

    /** On a client, holds its player still, or lets them go. */
    public static void hold(Entity entity, boolean held) {
        Riding.make(entity).held = held;
        if (held) {
            entity.setDeltaMovement(Vec3.ZERO);
        }
    }

    // ------------------------------------------------------------------------------------------------ standing on

    /** {@code Entity.checkSupportingBlock} for an entity aboard: finds the plot block it stands on. */
    public static BlockPos findSupport(Entity entity) {
        Riding riding = Riding.of(entity);
        RideShip ship = shipOf(entity);
        if (ship == null || !riding.standing) {
            return null;
        }
        Vec3 feet = frame(riding, ship).toShip(entity.position());
        AABB box = ShipCollider.box(feet, riding.up, entity.getBbWidth(), 1.0E-5);
        Vec3 down = up(riding.up).reverse();
        AABB under = box.move(down.scale(1.0E-5));
        class Nearest {
            BlockPos pos;
            double distance = Double.MAX_VALUE;
        }
        Nearest nearest = new Nearest();
        Vec3 plot = ship.toPlot(feet);
        PlotBlocks.of(ship, entity, plot.y).forEach(under, (pos, shape) -> {
            double distance = pos.distToCenterSqr(plot);
            if (distance < nearest.distance && shape.toAabbs().stream().anyMatch(under::intersects)) {
                nearest.pos = pos.immutable();
                nearest.distance = distance;
            }
        });
        riding.support = nearest.pos;
        return nearest.pos;
    }

    /**
     * {@code Entity.getOnPos} for an entity aboard: the plot block {@code offset} below its feet, as vanilla finds the
     * world's; null if it is aboard none.
     */
    public static BlockPos onPos(Entity entity, float offset) {
        RideShip ship = shipOf(entity);
        if (ship == null) {
            return null;
        }
        Riding riding = Riding.of(entity);
        Vec3 up = up(riding.up);
        BlockPos below = BlockPos.containing(ship.toPlot(frame(riding, ship).toShip(entity.position())
                .subtract(up.scale(offset))));
        BlockPos support = riding.support;
        if (!riding.standing || support == null) {
            return below;
        }
        if (offset <= 1.0E-5F) {
            return support;
        }
        BlockState state = entity.level().getBlockState(support);
        if (offset <= 0.5F && state.is(BlockTags.FENCES) || state.is(BlockTags.WALLS)
                || state.getBlock() instanceof FenceGateBlock) {
            return support;
        }
        // The support's column, at the height below the feet.
        Direction.Axis axis = riding.up.getAxis();
        return support.relative(axis, below.get(axis) - support.get(axis));
    }

    /** The plot block {@code entity}'s feet are in, if it is aboard a ship and that isn't air; null otherwise. */
    public static BlockPos inPos(Entity entity) {
        RideShip ship = shipOf(entity);
        if (ship == null) {
            return null;
        }
        BlockPos pos = BlockPos.containing(ship.toPlot(frame(Riding.of(entity), ship).toShip(entity.position())));
        return entity.level().getBlockState(pos).isAir() ? null : pos;
    }

    /**
     * Whether {@code entity}, aboard a ship, has nothing of it under its feet for {@code depth} blocks once it has
     * walked by {@code movement}: how vanilla's sneaking finds edges. True if it is aboard none.
     */
    public static boolean canFall(Entity entity, Vec3 movement, double depth) {
        RideShip ship = shipOf(entity);
        if (ship == null) {
            return true;
        }
        Riding riding = Riding.of(entity);
        ShipFrame frame = frame(riding, ship);
        Vec3 feet = frame.toShip(entity.position()).add(frame.walkToShip(movement, riding.up));
        Vec3 down = up(riding.up).reverse();
        AABB under = ShipCollider.box(feet.add(down.scale(depth + EPSILON)), riding.up,
                entity.getBbWidth() - 2 * EPSILON, depth);
        return ShipCollider.fits(under, PlotBlocks.of(ship, entity, ship.toPlot(feet).y));
    }

    /** Whether a block of {@code ship}, aboard which {@code entity} is, is at most {@code distance} away from it. */
    static boolean near(Entity entity, RideShip ship, double distance) {
        Riding riding = Riding.of(entity);
        Vec3 feet = frame(riding, ship).toShip(entity.position());
        return !ShipCollider.fits(ShipCollider.box(feet, riding.up, entity.getBbWidth(), entity.getBbHeight())
                .inflate(distance), PlotBlocks.of(ship, entity, ship.toPlot(feet).y));
    }

    /** {@code entity} doesn't stand on its ship, even if it touches it: it goes any way rather than along the deck. */
    static void floatOff(Entity entity) {
        Riding riding = Riding.of(entity);
        if (riding != null && decides(entity)) {
            riding.standing = false;
        }
    }

    /** Whether {@code entity} is clear of {@code ship}'s blocks at {@code place} of it, standing along {@code up}. */
    static boolean fitsAt(Entity entity, RideShip ship, Vec3 place, Direction up) {
        return ShipCollider.fits(aboveFeet(place, up, entity.getBbWidth(), entity.getBbHeight()),
                PlotBlocks.of(ship, entity, ship.toPlot(place).y));
    }

    /** Whether {@code entity} fits at {@code place} of {@code ship}, standing along {@code up} on one of its blocks. */
    public static boolean standsAt(Entity entity, RideShip ship, Vec3 place, Direction up) {
        return fitsAt(entity, ship, place, up) && !ShipCollider.fits(ShipCollider.box(
                place.subtract(up(up).scale(SUNK)), up, entity.getBbWidth(), 2 * SUNK), PlotBlocks.of(ship, entity,
                ship.toPlot(place).y));
    }

    /** Whether a box {@code width} by {@code height} at {@code entity}'s feet is clear of the blocks of ships. */
    public static boolean fits(Entity entity, double width, double height) {
        Riding riding = Riding.of(entity);
        for (RideShip ship : near(entity, new Vec3(0, height, 0), riding)) {
            ShipFrame frame = frame(riding, ship);
            Direction up = riding != null && riding.ship == ship.id() ? riding.up : frame.up(null);
            Vec3 feet = frame.toShip(entity.position());
            if (!ShipCollider.fits(aboveFeet(feet, up, width, height), PlotBlocks.of(ship, entity,
                    ship.toPlot(feet).y))) {
                return false;
            }
        }
        return true;
    }
}
