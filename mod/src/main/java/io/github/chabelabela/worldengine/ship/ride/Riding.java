package io.github.chabelabela.worldengine.ship.ride;

import java.util.ArrayDeque;
import java.util.Deque;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * What an entity has to do with ships: the one it is aboard, if any, and how it leans with it. Kept on the entity
 * itself; an entity that was never aboard a ship has none. {@link ShipRides} is what changes it.
 */
public final class Riding {
    /** An entity that keeps a {@link Riding}: every entity, by {@code EntityMixin}. */
    public interface Holder {
        /** Null if the entity was never aboard a ship. */
        Riding worldengine$riding();

        void worldengine$setRiding(Riding riding);
    }

    static final Vec3 UPRIGHT = new Vec3(0, 1, 0);

    /** The ship it is aboard; 0 for none. */
    int ship;
    /** Where the ship was when the entity was last put or moved with it. */
    ShipFrame frame;
    /** The axis of the ship it stands along. */
    Direction up = Direction.UP;
    /** It stands on the ship, rather than jumping or falling aboard it. */
    boolean standing;
    /** It has just come aboard, and may be inside the ship's blocks: a client may hear of a ship late. */
    boolean boarded;
    /** It is an arrow that sticks in one of the ship's blocks. */
    boolean stuck;
    /** It sits in one of the ship's seats, which says where it is ({@link ShipRides#sit}). */
    boolean seated;
    /** The plot block it stands on, or null. */
    BlockPos support;
    /** The ship stopped it to the side in its last move. */
    boolean stoppedAside;
    /** How far the ship carried it this tick. */
    Vec3 carried = Vec3.ZERO;
    /** How far the ship's heading turned it this tick, in degrees of yaw. */
    float turned;
    /** The world direction it stands along, eased from tick to tick, and the one of the tick before. */
    Vec3 lean = UPRIGHT;
    Vec3 leanBefore = UPRIGHT;
    /** What is up for it changed at once: until its lean has followed, it is seen to turn about its middle. */
    boolean turnsOver;
    /**
     * Where it is in the ship, for one whose place is told rather than worked out here: a player, on the server, and
     * whatever a client is shown. Null otherwise.
     */
    Vec3 told;
    /** On the server: where a player's client has asked to be, checked with the move that follows. */
    Vec3 asked;
    /**
     * On the server: a player left a ship, and its next move starts from wherever it says, if that is at most this far
     * from where the ship had it. 0 for one who didn't.
     */
    double landing;
    /**
     * On the server: the plot block of the seat a player who has come back to the game sat in when they left it, and sits
     * down in again once their client has the ship; else null.
     */
    BlockPos seat;
    /** On the server: it is shown and ticks whether or not its chunk is ready, as players do ({@link EntityKeeper}). */
    boolean kept;
    /**
     * On the server: the jumps a player's ship has made that their client hasn't said it made too. Its looks are from
     * before them.
     */
    final Deque<ShipJump> ahead = new ArrayDeque<>(0);
    /**
     * On the server: the ship that a player's own is a piece of, for as long as their client may not have heard that it
     * is a ship of its own; else 0.
     */
    int partOf;
    /** On a client: its player is held still until the ship it was put aboard is here. */
    boolean held;

    /** {@code entity}'s, or null if it was never aboard a ship. */
    public static Riding of(Entity entity) {
        return ((Holder) entity).worldengine$riding();
    }

    static Riding make(Entity entity) {
        Riding riding = of(entity);
        if (riding == null) {
            riding = new Riding();
            ((Holder) entity).worldengine$setRiding(riding);
        }
        return riding;
    }

    /** The id of the ship {@code entity} is aboard, or 0. */
    public static int ship(Entity entity) {
        Riding riding = of(entity);
        return riding == null ? 0 : riding.ship;
    }

    /** The axis of the ship it stands along. */
    public Direction up() {
        return up;
    }

    /** True if it stands on the ship, rather than jumping or falling aboard it. */
    public boolean standing() {
        return ship != 0 && standing;
    }

    /** True if it sits in one of the ship's seats. */
    public boolean seated() {
        return ship != 0 && seated;
    }

    /** Its feet's place in its ship, if it sits in one of the ship's seats. */
    public Vec3 place() {
        return told;
    }

    /** True if its place in its ship is told rather than worked out here. */
    public boolean isTold() {
        return ship != 0 && told != null;
    }

    /** True if a ship stopped it to the side in its last move. */
    public boolean stoppedAside() {
        return stoppedAside;
    }

    /** How far the ship carried it this tick. */
    public Vec3 carried() {
        return carried;
    }

    /** How far the ship turned it this tick, in degrees of yaw. */
    public float turned() {
        return turned;
    }

    /** The world direction it stands along, {@code partialTick} of the way through this tick; not quite unit length. */
    public Vec3 lean(float partialTick) {
        return partialTick >= 1 ? lean : leanBefore.lerp(lean, partialTick);
    }

    /**
     * How far from {@code entity}'s feet what leans from there is seen, {@code partialTick} of the way through this
     * tick: while it turns over, its middle stays where it is rather than its feet.
     */
    public Vec3 aside(Entity entity, float partialTick) {
        if (!turnsOver) {
            return Vec3.ZERO;
        }
        Vec3 towards = frame == null ? UPRIGHT : frame.axis(up); // who has left the ship meanwhile goes on turning
        return towards.subtract(lean(partialTick)).scale(entity.getBbHeight() / 2);
    }

    /** True if it stands upright, now and the tick before. */
    public boolean upright() {
        return lean == UPRIGHT && leanBefore == UPRIGHT;
    }
}
