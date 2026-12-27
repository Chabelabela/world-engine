package io.github.chabelabela.worldengine.ship.ride;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.chabelabela.worldengine.content.ControlSeatBlock;
import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.mixin.ServerLevelAccessor;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.Shipyard;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Those aboard one level's ships, on the server. Every tick, once the ships have moved, it carries and pushes the
 * entities near them ({@link ShipRides#follow}), and lists who is where in which ship, for the clients.
 *
 * <p>A player's own client works out where it goes. It tells its place in the ship ({@link ShipPayloads.Aboard}) just
 * before the vanilla move that goes with it; the server then takes that move to be to the same place in the ship where
 * the ship is by now, and vanilla's checks compare it with where the player was in the ship. Server thread only.
 */
public final class HostRiders {
    /** A player boards or leaves a ship at most this far from where the server has them, besides the ship's travel. */
    static final double JOIN_DISTANCE = 8;
    /** The seconds a client's ship may be behind the server's, for the distance above. */
    static final double JOIN_LAG = 1;
    /** Who comes back to the game sits down in their seat if they are this near to it by then. */
    private static final double BESIDE_SEAT = 3;
    /** A client that is this many jumps behind won't say so any more. */
    private static final int MOST_AHEAD = 8;

    /**
     * Where a player who logs out aboard a ship is in it: saved with the player. If they sit, that is beside their
     * {@code seat}, a block of the ship's plot, as someone else may sit there when they come back; else that is null.
     */
    public record Berth(int ship, Vec3 place, Direction up, BlockPos seat) {
        public static final Codec<Berth> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.INT.fieldOf("ship").forGetter(Berth::ship),
                Vec3.CODEC.fieldOf("place").forGetter(Berth::place),
                Direction.CODEC.fieldOf("up").forGetter(Berth::up),
                BlockPos.CODEC.optionalFieldOf("seat").forGetter(b -> Optional.ofNullable(b.seat())))
                .apply(i, (ship, place, up, seat) -> new Berth(ship, place, up, seat.orElse(null))));
    }

    /** What vanilla's packet listener does for the players aboard, by {@code ServerGamePacketListenerImplMixin}. */
    public interface Listener {
        /** The player was moved with a ship: a teleport their client hasn't confirmed yet is to where they are now. */
        void worldengine$movedAlong();
    }

    /** A player whose saved data says they were aboard a ship, by {@code ServerPlayerMixin}. */
    public interface Sleeper {
        Berth worldengine$takeBerth();
    }

    private final ServerLevel level;
    private final Set<Entity> aboard = Collections.newSetFromMap(new IdentityHashMap<>());
    /** Those aboard, and who rides them, that the level keeps although their chunks may not be there. */
    private Set<Entity> kept = Collections.newSetFromMap(new IdentityHashMap<>());
    private Int2ObjectMap<List<ShipPayloads.Rider>> places = new Int2ObjectOpenHashMap<>();
    private final List<SeatEntity> seats = new ArrayList<>();

    public HostRiders(ServerLevel level) {
        this.level = level;
    }

    /** Registers what players' clients tell, and those who come back aboard. Call once, from the mod initializer. */
    public static void register() {
        ServerPlayNetworking.registerGlobalReceiver(ShipPayloads.Aboard.TYPE,
                (payload, context) -> told(context.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(ShipPayloads.Jumped.TYPE,
                (payload, context) -> followed(context.player()));
        ServerPlayConnectionEvents.JOIN.register((listener, sender, server) -> comeBack(listener.player));
    }

    /** One server tick, once {@code ships} have moved: everything near them moves with them. */
    public void tick(Collection<? extends RideShip> ships) {
        Set<Entity> near = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Entity entity : aboard) {
            if (!entity.isRemoved() && entity.level() == level) {
                near.add(entity); // it may have been taken far from its ship
            }
        }
        for (SeatEntity seat : seats) {
            if (!seat.isRemoved()) {
                near.add(seat);
            }
        }
        for (RideShip ship : ships) {
            near.addAll(level.getEntities((Entity) null, ShipRides.swept(ship).inflate(ShipRides.reach(ship)),
                    entity -> !(entity instanceof Player)));
        }
        near.addAll(level.players());
        aboard.clear();
        places = new Int2ObjectOpenHashMap<>();
        seats.clear();
        for (Entity entity : near) {
            if (entity instanceof SeatEntity seat) {
                carrySeat(seat);
                seats.add(seat);
                continue;
            }
            if (SeatEntity.of(entity) != null) {
                continue; // carried with their seat, which clients keep in its place themselves
            }
            if (ShipRides.decides(entity)) {
                ShipRides.follow(entity);
            } else {
                carryTold(entity);
            }
            Riding riding = Riding.of(entity);
            RideShip ship = ShipRides.shipOf(entity);
            if (ship != null) {
                aboard.add(entity);
                places.computeIfAbsent(ship.id(), id -> new ArrayList<>()).add(new ShipPayloads.Rider(entity.getId(),
                        riding.told != null ? riding.told : ship.frame().toShip(entity.position()), riding.up,
                        riding.standing));
            }
        }
        keep(aboard);
        for (ServerPlayer player : List.copyOf(level.players())) {
            if (player.getX() >= Shipyard.ORIGIN_X) {
                bringHome(player);
            }
        }
    }

    /**
     * {@code player} is in the yard. If their ship in orbit is gone, there is nothing there but the void to fall into:
     * they go to where they would wake up after a death, alive and with all they have.
     */
    private void bringHome(ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator() || Plots.at(level, player.getX(), player.getZ()) != null
                || Shipyard.plotAt(player.getBlockX(), player.getBlockZ()) < 0 || !UniverseTime.isUniverse(level)) {
            return;
        }
        ShipRides.takeOff(player);
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        player.teleport(player.findRespawnPositionAndUseSpawnBlock(false, TeleportTransition.DO_NOTHING));
        player.sendSystemMessage(Component.translatable("ship.worldengine.gone"));
    }

    /** From now on the level keeps those who are {@code aboard}, and who rides them, and no others. */
    private void keep(Set<Entity> aboard) {
        EntityKeeper entities = (EntityKeeper) ((ServerLevelAccessor) level).worldengine$entities();
        Set<Entity> before = kept;
        kept = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Entity entity : aboard) {
            kept.add(entity);
            entity.getIndirectPassengers().forEach(kept::add);
        }
        for (Entity entity : before) {
            if (!kept.contains(entity)) {
                entities.worldengine$letGo(entity);
            }
        }
        kept.forEach(entities::worldengine$keep);
    }

    /**
     * The ships are about to stop: everyone is vanilla's again. Players are saved only after that, when a seat has no
     * ship any more, so whoever sits gets their place beside it now.
     */
    public void close() {
        for (SeatEntity seat : seats) {
            RideShip ship = seat.ship();
            for (Entity passenger : seat.getPassengers()) {
                Riding riding = Riding.of(passenger);
                if (ship != null && riding != null && passenger instanceof ServerPlayer player) {
                    riding.told = seat.beside(ship, player);
                    riding.up = ship.frame().up(Direction.UP);
                }
            }
        }
        keep(Set.of());
    }

    /** The seats someone sits in, as of the last tick. */
    public Collection<SeatEntity> seats() {
        return seats;
    }

    /** A seat, and whoever sits in it, are where the ship has it. */
    private static void carrySeat(SeatEntity seat) {
        seat.stay();
        for (Entity passenger : seat.getPassengers()) {
            seat.positionRider(passenger);
            movedAlong(passenger);
        }
    }

    /**
     * {@code ship} makes {@code jump}, and everyone aboard with it. The clients of those players who are {@code told}
     * have heard already: they move whom they show by themselves.
     */
    public void jump(RideShip ship, ShipJump jump, Predicate<ServerPlayer> told) {
        List<Entity> along = aboardNow(ship);
        for (Entity entity : along) {
            ShipRides.jump(entity, jump, jump);
        }
        // Only now, as whom a player sees depends on where the others are.
        for (Entity entity : along) {
            jumped(entity, jump, told);
            entity.getIndirectPassengers().forEach(passenger -> jumped(passenger, jump, told));
        }
    }

    /**
     * {@code ship} comes apart: everything aboard or hanging on it goes on with the piece that {@code pieces} tells for its
     * place in the ship and the block of the ship that it sits or stands on (or null), as a ship of its own. The clients
     * of those players who are {@code told} will hear, and move them by themselves. In orbit whatever floats about goes
     * along, too, with what is nearest. Returns who went to which piece.
     */
    public <S extends RideShip> Map<S, List<Entity>> part(S ship, BiFunction<Vec3, BlockPos, S> pieces,
            Predicate<ServerPlayer> told) {
        Map<S, List<Entity>> moved = new LinkedHashMap<>();
        BlockPos anchor = ship.anchor();
        List<Entity> along = aboardNow(ship);
        level.getEntities((Entity) null, plot(ship), any -> any instanceof BlockAttachedEntity
                || ship.berthed() && !any.isPassenger() && Riding.ship(any) == 0).forEach(along::add);
        for (Entity entity : along) {
            Riding riding = Riding.of(entity);
            boolean rides = riding != null && riding.ship == ship.id();
            BlockPos on = entity instanceof SeatEntity seat ? seat.seat()
                    : rides && riding.standing ? riding.support : null;
            Vec3 middle = !rides ? entity.getBoundingBox().getCenter().subtract(Vec3.atLowerCornerOf(anchor))
                    : (riding.told != null ? riding.told : ShipRides.frame(riding, ship).toShip(entity.position()))
                            .add(ShipRides.up(riding.up).scale(entity.getBbHeight() / 2));
            S to = pieces.apply(middle, on == null ? null : on.subtract(anchor));
            if (to == ship) {
                continue;
            }
            PlotShift shift = PlotShift.between(anchor, to.anchor());
            if (entity instanceof BlockAttachedEntity) {
                entity.setPos(shift.move(entity.position()));
                continue;
            }
            if (entity instanceof SeatEntity seat) {
                seat.part(shift);
            }
            ShipRides.part(entity, to, shift);
            entity.getSelfAndPassengers().forEach(one -> {
                if (one instanceof ServerPlayer player && player.connection != null && told.test(player)) {
                    Riding.make(player).partOf = ship.id();
                }
                jumped(one, shift, told);
            });
            moved.computeIfAbsent(to, key -> new ArrayList<>()).add(entity);
        }
        return moved;
    }

    private AABB plot(RideShip ship) {
        BlockPos anchor = ship.anchor();
        double half = Shipyard.PLOT_SIZE / 2.0;
        return new AABB(anchor.getX() - half, level.getMinY() - 64.0, anchor.getZ() - half, anchor.getX() + half,
                level.getMaxY() + 65.0, anchor.getZ() + half);
    }

    private static void jumped(Entity entity, ShipJump jump, Predicate<ServerPlayer> told) {
        if (entity instanceof ServerPlayer player && player.connection != null) {
            if (told.test(player)) {
                Riding riding = Riding.make(player);
                riding.ahead.add(jump);
                if (riding.ahead.size() > MOST_AHEAD) {
                    riding.ahead.remove();
                }
            }
            movedAlong(player);
        }
    }

    /** Everyone aboard {@code ship} as of this tick, with those who ride them or sit. */
    public List<Entity> on(RideShip ship) {
        Set<Entity> on = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Collection<? extends Entity> some : List.of(aboard, seats)) {
            for (Entity entity : some) {
                if (!entity.isRemoved() && Riding.ship(entity) == ship.id()) {
                    entity.getSelfAndPassengers().forEach(on::add);
                }
            }
        }
        return new ArrayList<>(on);
    }

    /** Everyone aboard {@code ship} but those who ride another, also who came since the last tick. */
    private List<Entity> aboardNow(RideShip ship) {
        Set<Entity> along = Collections.newSetFromMap(new IdentityHashMap<>());
        along.addAll(aboard);
        along.addAll(seats);
        along.addAll(level.players());
        along.addAll(level.getEntities((Entity) null, ShipRides.swept(ship).inflate(ShipRides.reach(ship))));
        along.removeIf(entity -> entity.isRemoved() || entity.isPassenger() || entity.level() != level
                || Riding.ship(entity) != ship.id());
        return new ArrayList<>(along);
    }

    /**
     * Everything in the plot of {@code ship}, which has been in orbit and is about to come down, is aboard from now on
     * or, if it can't be, is listed: it has gone along with the ship all the time.
     */
    public List<Entity> gather(RideShip ship) {
        List<Entity> others = new ArrayList<>();
        for (Entity entity : level.getEntities((Entity) null, plot(ship), any -> true)) { // also spectators
            if (entity.isPassenger() || entity instanceof SeatEntity || entity instanceof BlockAttachedEntity) {
                continue; // what hangs on the ship's blocks stays with them
            }
            if (Riding.ship(entity) == ship.id()) {
                aboard.add(entity);
            } else if (!(entity instanceof Player) && ShipRides.takesPart(entity)) {
                ShipRides.board(entity, ship);
                aboard.add(entity);
            } else {
                others.add(entity);
            }
        }
        return others;
    }

    /** Takes {@code entity}, which {@link #gather} listed, along by {@code jump}, with the speed {@code ship} has. */
    public void bring(Entity entity, RideShip ship, ShipJump jump) {
        if (entity instanceof ServerPlayer player) {
            Vec3 at = jump.move(player.position());
            ShipJump.Look look = jump.turn(new ShipJump.Look(player.getYRot(), player.getXRot()));
            player.connection.teleport(at.x, at.y, at.z, look.yaw(), look.pitch());
        } else {
            ShipRides.jump(entity, jump, jump);
            entity.setDeltaMovement(entity.getDeltaMovement().add(ship.velocityAt(entity.position())));
        }
    }

    /** {@code player}'s client has made a jump too: its looks are from after it now. */
    public static void followed(ServerPlayer player) {
        Riding riding = Riding.of(player);
        if (riding != null) {
            riding.ahead.poll();
            if (riding.ahead.isEmpty()) {
                riding.partOf = 0;
            }
        }
    }

    /** The look a player's client told, as it is where their ship has jumped to since. */
    public static ShipJump.Look look(ServerPlayer player, ShipJump.Look told) {
        Riding riding = Riding.of(player);
        ShipJump.Look look = told;
        if (riding != null) {
            for (ShipJump jump : riding.ahead) {
                look = jump.turn(look);
            }
        }
        return look;
    }

    /** {@code ship} is about to be gone: everyone aboard goes on with the speed it had. */
    public void leave(RideShip ship) {
        for (SeatEntity seat : seats) {
            if (seat.ship() == ship) {
                aboard.addAll(seat.getPassengers());
                seat.ejectPassengers();
            }
        }
        for (Entity entity : aboard) {
            if (Riding.ship(entity) == ship.id()) {
                ShipRides.leave(entity);
            }
        }
    }

    /** Where each entity aboard ship {@code id} is in it, as of the last tick. */
    public List<ShipPayloads.Rider> aboard(int id) {
        return places.getOrDefault(id, List.of());
    }

    /** Keeps a player at the place they told in their ship. */
    private static void carryTold(Entity entity) {
        Riding riding = Riding.of(entity);
        if (riding == null) {
            return;
        }
        if (riding.ship != 0) {
            Vec3 at = ShipRides.toldPosition(entity);
            if (at == null || !ShipRides.takesPart(entity)) {
                ShipRides.takeOff(entity);
            } else if (entity.position().distanceToSqr(at) > 0) {
                put(entity, at);
            }
        }
        ShipRides.lean(entity);
    }

    /** Puts a player at {@code at} without asking their client, whose own ship takes them there. */
    private static void put(Entity entity, Vec3 at) {
        entity.setPos(at);
        movedAlong(entity);
    }

    /** A player was moved with a ship, which isn't a move of theirs. */
    private static void movedAlong(Entity entity) {
        if (entity instanceof ServerPlayer player && player.connection != null) {
            player.connection.resetPosition();
            ((Listener) player.connection).worldengine$movedAlong();
            player.level().getChunkSource().move(player);
        }
    }

    /** {@code player}'s client told where they are aboard a ship, or that they are aboard none. */
    public static void told(ServerPlayer player, ShipPayloads.Aboard payload) {
        Riding riding = Riding.of(player);
        if (riding != null && riding.seated()) {
            return; // told before their client knew that they sat down
        }
        int now = riding == null ? 0 : riding.ship;
        BlockPos seat = riding == null ? null : riding.seat;
        // Told before their client knew that what they are aboard is a ship of its own: the place is the same in it.
        boolean ofWhole = now != 0 && riding.partOf != 0 && payload.ship() == riding.partOf;
        RideShip ship = RideShips.get(player.level(), ofWhole ? now : payload.ship());
        if (ship == null || !finite(payload.place()) || !ShipRides.inReach(ship, payload.place())
                || !ShipRides.takesPart(player)) {
            if (now != 0) {
                RideShip left = ShipRides.shipOf(player);
                ShipRides.takeOff(player);
                riding.landing = left == null ? JOIN_DISTANCE : joinDistance(left, player.position());
                riding.seat = seat; // a client that has just joined may say so before it hears that it is aboard
            }
            return;
        }
        if (now != ship.id()) {
            Vec3 at = ship.frame().toWorld(payload.place());
            if (at.distanceTo(player.position()) > joinDistance(ship, at)
                    || !ShipRides.fitsAt(player, ship, payload.place(), payload.up())) {
                return;
            }
            ShipRides.tell(player, ship, payload.place(), payload.up(), payload.standing());
            put(player, at);
            riding = Riding.of(player);
        }
        if (payload.up() != riding.up && ShipRides.canTurnOver(player, ship, payload.place(), payload.up())) {
            // No way leads there that could be checked. If they can't, the move from where they are will tell them so.
            ShipRides.tell(player, ship, payload.place(), payload.up(), payload.standing());
            put(player, ship.frame().toWorld(payload.place()));
        }
        riding.landing = 0;
        riding.asked = payload.place();
        riding.standing = payload.standing();
        riding.seat = null;
        if (seat != null && player.isAlive() && Plots.at(player.level(), seat) == ship
                && Vec3.atCenterOf(seat).closerThan(ship.toPlot(payload.place()), BESIDE_SEAT)
                && player.level().getBlockState(seat).getBlock() instanceof ControlSeatBlock) {
            SeatEntity.sit(player, ship, seat); // unless someone else does by now
        }
    }

    private static boolean finite(Vec3 v) {
        return Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }

    private static double joinDistance(RideShip ship, Vec3 at) {
        return JOIN_DISTANCE + 20 * JOIN_LAG * ship.velocityAt(at).length();
    }

    /** Takes a move to a world position. */
    @FunctionalInterface
    public interface Move {
        void to(double x, double y, double z);
    }

    /**
     * A vanilla move of {@code player} to (x, y, z), which {@code vanilla} checks and does: for one aboard a ship, to
     * the place in the ship they told instead.
     */
    public static void move(ServerPlayer player, double x, double y, double z, Move vanilla) {
        Riding riding = Riding.of(player);
        RideShip ship = ShipRides.shipOf(player);
        if (ship == null || riding.told == null) {
            if (riding != null && riding.landing > 0) {
                // They left a ship: where their client says, as long as that is about where the ship had them.
                Vec3 at = new Vec3(x, y, z);
                if (at.distanceTo(player.position()) <= riding.landing && player.level().noCollision(player,
                        player.getBoundingBox().move(at.subtract(player.position())).deflate(1.0E-5))) {
                    put(player, at);
                }
                riding.landing = 0;
            }
            Vec3 to = new Vec3(x, y, z);
            if (riding != null) {
                for (ShipJump jump : riding.ahead) {
                    to = jump.move(to); // where they went before their client knew
                }
            }
            vanilla.to(to.x, to.y, to.z);
            return;
        }
        Vec3 place = riding.asked == null ? riding.told : riding.asked;
        ShipFrame frame = ShipRides.frame(riding, ship);
        Vec3 target = frame.toWorld(place);
        player.connection.resetPosition();
        vanilla.to(target.x, target.y, target.z);
        if (riding.ship == ship.id()) {
            boolean there = player.position().distanceToSqr(target) < 1.0E-10;
            riding.told = there ? place : frame.toShip(player.position());
            riding.asked = null;
        }
    }

    /**
     * Vanilla teleported {@code player}: back to their place aboard a ship, to another ship, or somewhere else. Their
     * client is told of a ship, so that it holds them there until it has that ship, if it was far away.
     */
    public static void teleported(ServerPlayer player) {
        Riding riding = Riding.of(player);
        if (riding != null && riding.seated()) {
            return; // vanilla puts whoever sits down on their seat
        }
        RideShip ship = ShipRides.shipOf(player);
        Vec3 at = player.position();
        if (ship == null || riding.told == null
                || ShipRides.frame(riding, ship).toWorld(riding.told).distanceToSqr(at) > 1.0E-6) {
            ShipRides.takeOff(player);
            ship = !ShipRides.takesPart(player) || !ServerPlayNetworking.canSend(player, ShipPayloads.PlaceAboard.TYPE)
                    ? null : shipAt(player.level(), at);
            if (ship == null) {
                return;
            }
            ShipRides.tell(player, ship, ship.frame().toShip(at), ship.frame().up(null), false);
            riding = Riding.of(player);
        }
        riding.asked = null;
        if (ServerPlayNetworking.canSend(player, ShipPayloads.PlaceAboard.TYPE)) {
            ServerPlayNetworking.send(player, new ShipPayloads.PlaceAboard(riding.ship, riding.told, riding.up));
        }
    }

    /** The ship that has the place {@code at} in or just over the box around its blocks, or null. */
    private static RideShip shipAt(ServerLevel level, Vec3 at) {
        for (RideShip ship : RideShips.in(level)) {
            if (ship.box().inflate(ShipRides.SUNK).expandTowards(ship.frame().turnToShip(new Vec3(0, 1, 0)))
                    .contains(ship.frame().toShip(at))) {
                return ship;
            }
        }
        return null;
    }

    /** Where {@code player} is aboard a ship, to be saved with them; null if they are aboard none. */
    public static Berth berth(ServerPlayer player) {
        Riding riding = Riding.of(player);
        if (riding == null || riding.ship == 0 || riding.told == null) {
            return null;
        }
        SeatEntity seat = SeatEntity.of(player);
        RideShip ship = seat == null ? null : seat.ship();
        BlockPos in = seat == null ? riding.seat : seat.seat();
        return ship == null ? new Berth(riding.ship, riding.told, riding.up, in)
                : new Berth(riding.ship, seat.beside(ship, player), ship.frame().up(Direction.UP), in);
    }

    /**
     * {@code player} joined: back aboard the ship they left the game on, wherever it is now. If they sat, they are put
     * beside their seat first, and sit down once their client tells that it has the ship ({@link #told}).
     */
    private static void comeBack(ServerPlayer player) {
        Berth berth = ((Sleeper) player).worldengine$takeBerth();
        ShipHost host = berth == null ? null : ShipHost.of(player.level());
        RideShip ship = host == null ? null : host.ships().get(berth.ship());
        if (ship == null || !finite(berth.place()) || !ShipRides.inReach(ship, berth.place())
                || !ServerPlayNetworking.canSend(player, ShipPayloads.PlaceAboard.TYPE)) {
            return;
        }
        comeBack(player, ship, berth);
    }

    /** {@code player} is back aboard {@code ship}, where {@code berth} says. */
    public static void comeBack(ServerPlayer player, RideShip ship, Berth berth) {
        ShipRides.tell(player, ship, berth.place(), berth.up(), false);
        Vec3 at = ship.frame().toWorld(berth.place());
        player.connection.teleport(at.x, at.y, at.z, player.getYRot(), player.getXRot());
        Riding.of(player).seat = berth.seat();
    }
}
