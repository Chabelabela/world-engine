package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.client.SeamView;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.PlotShift;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.RideShips;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipJump;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Those aboard ships, on a client. Its own player it carries itself ({@link ShipRides#follow}), and tells the server
 * where they are in the ship. Everyone else it shows where the server says they are in the ship, in the ship as it is
 * drawn here, so they stand still on its deck however fast it goes. Render thread only.
 */
public final class ClientRiders {
    /** Places may wait this many ticks to be shown, as ships' poses do ({@link PoseTrack}). */
    private static final int MAX_QUEUED = PoseTrack.MAX_QUEUED;
    /** A player aboard tells their place this often even if it stays the same. */
    static final int REPEAT_TICKS = 20;
    /** A player put aboard a ship that isn't here yet is held still at most this long. */
    static final int HOLD_TICKS = 200;
    /** A change of place smaller than this isn't told. */
    private static final double SAME_PLACE = 1.0E-5;

    /** Where one entity is shown: in {@code ship}, at {@code shown}, and next where {@code queued} says. */
    private static final class Track {
        final int ship;
        final ArrayDeque<ShipPayloads.Rider> queued = new ArrayDeque<>();
        ShipPayloads.Rider shown;

        Track(int ship) {
            this.ship = ship;
        }
    }

    private static final Int2ObjectMap<Track> TRACKS = new Int2ObjectOpenHashMap<>();
    private static ShipPayloads.Aboard told = ShipPayloads.Aboard.NONE;
    private static int sinceTold;
    private static ShipPayloads.PlaceAboard placing;
    private static int heldTicks;

    private ClientRiders() {
    }

    static void clear() {
        TRACKS.clear();
        told = ShipPayloads.Aboard.NONE;
        placing = null;
        CameraRoll.clear();
    }

    static void riders(ShipPayloads.Riders riders, ClientLevel level) {
        for (ShipPayloads.Rider rider : riders.riders()) {
            Track track = TRACKS.get(rider.entity());
            if (track == null || track.ship != riders.ship()) {
                track = new Track(riders.ship());
                TRACKS.put(rider.entity(), track);
            }
            track.queued.add(rider);
        }
        for (int id : riders.gone()) {
            Track track = TRACKS.get(id);
            if (track != null && track.ship == riders.ship()) {
                TRACKS.remove(id);
                takeOff(level, id);
            }
        }
    }

    /** Ship {@code id} is gone from this client, and with it everyone's place in it. */
    static void forget(int id, ClientLevel level) {
        TRACKS.int2ObjectEntrySet().removeIf(entry -> {
            if (entry.getValue().ship != id) {
                return false;
            }
            takeOff(level, entry.getIntKey());
            return true;
        });
    }

    /** Everyone aboard {@code ship} jumps with it, and so does what they did a tick {@code before}. */
    static void jump(RideShip ship, ShipJump jump, ShipJump before, ClientLevel level) {
        List<Entity> along = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (!entity.isPassenger() && Riding.ship(entity) == ship.id()) {
                along.add(entity);
            }
        }
        LocalPlayer player = Minecraft.getInstance().player;
        float yaw = player == null ? 0 : player.getYRot();
        for (Entity entity : along) {
            ShipRides.jump(entity, jump, before);
        }
        if (player != null && along.contains(player.getRootVehicle())) {
            ShipJump.Look hands = jump.turn(new ShipJump.Look(player.yBob, player.xBob));
            ShipJump.Look handsBefore = before.turn(new ShipJump.Look(player.yBobO, player.xBobO));
            player.yBob = player.getYRot() + Mth.wrapDegrees(hands.yaw() - player.getYRot());
            player.xBob = hands.pitch();
            player.yBobO = player.yBob + Mth.wrapDegrees(handsBefore.yaw() - player.yBob);
            player.xBobO = handsBefore.pitch();
            PilotSeat.jump(jump);
            CameraRoll.jump(player, yaw, jump);
            SeamView.crossed();
        }
    }

    /**
     * {@code riders}, by id, are aboard {@code piece} from now on, which was a piece of {@code whole} until now; either is
     * null if it isn't here. True if this client's player is one of them, or sits on one.
     */
    static boolean part(ClientShip whole, ClientShip piece, int[] riders, ClientLevel level) {
        LocalPlayer player = Minecraft.getInstance().player;
        boolean own = false;
        for (int id : riders) {
            Entity entity = level == null ? null : level.getEntity(id);
            boolean mine = entity != null && player != null && entity.getSelfAndPassengers().anyMatch(player::equals);
            own |= mine;
            if (whole == null || piece == null || !piece.placed()) {
                continue;
            }
            Track track = TRACKS.get(id);
            if (track != null && track.ship == whole.id()) {
                Track there = new Track(piece.id());
                there.queued.addAll(track.queued);
                there.shown = track.shown;
                TRACKS.put(id, there);
            }
            if (entity != null) {
                PlotShift shift = PlotShift.between(whole.anchor(), piece.anchor());
                if (entity instanceof SeatEntity seat) {
                    seat.part(shift);
                }
                ShipRides.part(entity, piece, shift);
            }
            if (mine) {
                told = null; // the server is told anew where they are
                if (piece.berthed()) {
                    SeamView.crossed();
                }
            }
        }
        return own;
    }

    /**
     * After all entities have ticked: whoever is aboard a ship but not in a chunk this client has, as just after a seam,
     * isn't ticked by vanilla, and is kept in their place here.
     */
    public static void placeStrays(ClientLevel level) {
        for (int id : TRACKS.keySet()) {
            Entity entity = level.getEntity(id);
            if (entity != null && !entity.isPassenger() && !level.isTickingEntity(entity)) {
                entity.setOldPosAndRot();
                beforeTick(entity);
                afterTick(entity);
            }
        }
    }

    private static void takeOff(ClientLevel level, int id) {
        Entity entity = level == null ? null : level.getEntity(id);
        if (entity != null && !ShipRides.decides(entity)) {
            ShipRides.takeOff(entity);
        }
    }

    // ------------------------------------------------------------------------------------------------ every tick

    /** An entity's tick begins; its old position has been saved ({@code ClientLevelMixin}). */
    public static void beforeTick(Entity entity) {
        if (entity instanceof SeatEntity seat) {
            seat.stay();
            return;
        }
        if (entity instanceof LocalPlayer player && placing != null) {
            place(player);
        }
        if (ShipRides.decides(entity)) {
            ShipRides.follow(entity);
            return;
        }
        Track track = TRACKS.get(entity.getId());
        RideShip ship = track == null ? null : RideShips.get(entity.level(), track.ship);
        if (ship == null) {
            ShipRides.standUpright(entity);
            return;
        }
        ShipPayloads.Rider before = track.shown;
        while (track.queued.size() > MAX_QUEUED) {
            track.queued.poll();
        }
        ShipPayloads.Rider next = track.queued.poll();
        if (next != null) {
            track.shown = next;
        }
        ShipPayloads.Rider now = track.shown;
        ShipRides.show(entity, ship, before == null ? null : before.place(), now.place(), now.up(), now.standing());
    }

    /** An entity's tick is over: whatever it moved by itself, it is where the server says. */
    public static void afterTick(Entity entity) {
        Riding riding = Riding.of(entity);
        if (riding != null && riding.turned() != 0 && entity instanceof LivingEntity living) {
            // Vanilla saved the body and head of the tick before once the ship had already turned them.
            living.yBodyRotO -= riding.turned();
            living.yHeadRotO -= riding.turned();
        }
        if (TRACKS.containsKey(entity.getId()) && !ShipRides.decides(entity)) {
            Vec3 at = ShipRides.toldPosition(entity);
            if (at != null && !entity.isPassenger()) {
                entity.setPos(at);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ this player

    /** The server puts this client's player somewhere aboard a ship. */
    static void placeAboard(ShipPayloads.PlaceAboard payload) {
        placing = payload;
        heldTicks = 0;
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            place(player);
        }
    }

    /** Puts {@code player} where the server said, or holds them still while that ship isn't here yet. */
    private static void place(LocalPlayer player) {
        RideShip ship = RideShips.get(player.level(), placing.ship());
        if (ship != null && ship.known()) {
            ShipRides.putAboard(player, ship, placing.place(), placing.up());
            placing = null;
        } else if (++heldTicks > HOLD_TICKS) {
            ShipRides.hold(player, false);
            placing = null;
        } else {
            ShipRides.hold(player, true);
        }
    }

    /** The server put {@code player} somewhere in the world ({@code ClientPacketListenerMixin}). */
    public static void teleported(LocalPlayer player) {
        ShipRides.takeOff(player);
        told = null;
    }

    /**
     * Before {@code player}'s move is sent ({@code LocalPlayerMixin}): tells the server where in which ship they are,
     * if that has changed. True if the move must be sent whether or not the player moved in the world: the server
     * takes the place told with it.
     */
    public static boolean tell(LocalPlayer player) {
        if (placing != null || !ClientPlayNetworking.canSend(ShipPayloads.Aboard.TYPE)) {
            return false;
        }
        Riding riding = Riding.of(player);
        RideShip ship = ShipRides.shipOf(player);
        ShipPayloads.Aboard now = ship == null ? ShipPayloads.Aboard.NONE : new ShipPayloads.Aboard(ship.id(),
                ship.frame().toShip(player.position()), riding.up(), riding.standing());
        boolean moved = told == null || now.ship() != told.ship()
                || now.place().distanceToSqr(told.place()) > SAME_PLACE * SAME_PLACE;
        boolean changed = moved || now.up() != told.up() || now.standing() != told.standing();
        sinceTold++;
        if (!changed && (now.ship() == 0 || sinceTold < REPEAT_TICKS)) {
            return false;
        }
        told = now;
        sinceTold = 0;
        ClientPlayNetworking.send(now);
        return moved;
    }
}
