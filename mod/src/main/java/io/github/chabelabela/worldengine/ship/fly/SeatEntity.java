package io.github.chabelabela.worldengine.ship.fly;

import io.github.chabelabela.worldengine.content.ControlSeatBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.ship.ride.PlotShift;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.ShipRides;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

/**
 * What someone sits on in a ship's Control Seat: there while they sit, and never saved ({@code HostRiders} has those who
 * come back to the game sit down anew). It knows the seat's block in the ship's plot, and on the server and on every
 * client it is wherever the ship has that block, with whoever sits on it.
 */
public final class SeatEntity extends Entity {
    private static final EntityDataAccessor<BlockPos> SEAT = SynchedEntityData.defineId(SeatEntity.class,
            EntityDataSerializers.BLOCK_POS);

    /** The keys the pilot holds, on the server. */
    private int held;
    /** What they did since that was last taken: however short a tap was, it counts. */
    private int tapped;
    private Hold wish;

    public SeatEntity(EntityType<? extends SeatEntity> type, Level level) {
        super(type, level);
        noPhysics = true;
    }

    /** {@code player} sits down in the seat at {@code pos} of {@code ship}'s plot; false if they can't. */
    public static boolean sit(ServerPlayer player, RideShip ship, BlockPos pos) {
        ServerLevel level = player.level();
        if (at(ship, level, pos) != null) {
            return false;
        }
        SeatEntity seat = new SeatEntity(WorldEngineBlocks.seat(), level);
        seat.entityData.set(SEAT, pos.immutable());
        seat.stay();
        seat.setOldPosAndRot();
        if (!level.addFreshEntity(seat)) {
            return false;
        }
        if (!player.startRiding(seat)) {
            seat.discard();
            return false;
        }
        return true;
    }

    /** What someone sits on in the seat at {@code pos} of {@code ship}'s plot, or null if it is free. */
    public static SeatEntity at(RideShip ship, Level level, BlockPos pos) {
        for (SeatEntity seat : level.getEntitiesOfClass(SeatEntity.class, ship.worldBox().inflate(ShipRides.REACH),
                other -> other.seat().equals(pos) && !other.isRemoved())) {
            return seat;
        }
        return null;
    }

    /** The seat {@code entity} sits in, or null. */
    public static SeatEntity of(Entity entity) {
        return entity.getVehicle() instanceof SeatEntity seat ? seat : null;
    }

    /** The seat's block, in its ship's plot. */
    public BlockPos seat() {
        return entityData.get(SEAT);
    }

    /** The seat's block is in another plot from now on, with the piece of the ship that it is in. */
    public void part(PlotShift shift) {
        entityData.set(SEAT, shift.move(seat()));
    }

    /** The ship the seat is in, or null if it isn't here (yet, or any more). */
    public RideShip ship() {
        return Plots.at(level(), seat());
    }

    /** The way the seat faces, in the ship. */
    public Direction facing() {
        BlockState state = level().getBlockState(seat());
        return state.getBlock() instanceof ControlSeatBlock ? state.getValue(ControlSeatBlock.FACING)
                : Direction.NORTH;
    }

    // ------------------------------------------------------------------------------------------------ the pilot

    /**
     * The pilot's keys are {@code now}: what is held replaces what was, and what was pressed waits to be done. Several
     * of these may come between two ticks, as the network and the server's ticks are uneven.
     */
    public void press(PilotKeys now) {
        held = now.bits() & PilotKeys.HELD;
        // Pressed twice, assist is as it was.
        tapped = (tapped | now.bits()) & ~PilotKeys.ASSIST | (tapped ^ now.bits()) & PilotKeys.ASSIST;
        if ((now.bits() & PilotKeys.GET_UP) != 0) {
            ejectPassengers();
        }
    }

    /** The pilot would like the ship to hold {@code wish}. */
    public void hold(Hold wish) {
        this.wish = wish;
    }

    /** What the pilot would like the ship to hold, once, or null if they didn't say. */
    Hold takeHold() {
        Hold taken = wish;
        wish = null;
        return taken;
    }

    /** What the pilot does; what they tapped or pressed counts once. */
    PilotKeys takeKeys() {
        PilotKeys taken = new PilotKeys(held | tapped);
        tapped = 0;
        return taken;
    }

    // ------------------------------------------------------------------------------------------------ in its place

    /** Goes where the ship has the seat, if it is here. */
    public void stay() {
        RideShip ship = ship();
        if (ship == null || ship.frame() == null) {
            return;
        }
        Vec3 place = place(ship);
        ShipRides.tell(this, ship, place, Direction.UP, false);
        setPos(ship.frame().toWorld(place));
    }

    /** The server puts it where its own ship is by now; a client's ship is still on its way there. */
    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> data) {
        super.onSyncedDataUpdated(data);
        if (SEAT.equals(data) && level().isClientSide()) {
            stay();
            setOldPosAndRot();
        }
    }

    @Override
    protected void addPassenger(Entity passenger) {
        super.addPassenger(passenger);
        if (level().isClientSide()) {
            positionRider(passenger); // aboard at once, not only from the next tick on
        }
    }

    /** The middle of the seat's cushion, in the ship. */
    private Vec3 place(RideShip ship) {
        BlockPos pos = seat();
        return Plots.toShip(ship, new Vec3(pos.getX() + 0.5, pos.getY() + ControlSeatBlock.CUSHION, pos.getZ() + 0.5));
    }

    /** Whoever sits is on the cushion along the ship's own up, however it is turned. */
    @Override
    protected void positionRider(Entity passenger, MoveFunction move) {
        RideShip ship = ship();
        if (ship == null || ship.frame() == null) {
            super.positionRider(passenger, move);
            return;
        }
        Vec3 place = place(ship).subtract(0, passenger.getVehicleAttachmentPoint(this).y, 0);
        Vec3 at = ship.frame().toWorld(place);
        ShipRides.sit(passenger, ship, place);
        move.accept(passenger, at.x, at.y, at.z);
    }

    @Override
    protected void removePassenger(Entity passenger) {
        super.removePassenger(passenger);
        held = 0;
        tapped = 0;
        ShipRides.takeOff(passenger);
    }

    /** Where {@code passenger} gets up to: beside the seat, where they fit and have something to stand on. */
    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        RideShip ship = ship();
        return ship == null ? super.getDismountLocationForPassenger(passenger)
                : ship.frame().toWorld(beside(ship, passenger));
    }

    /** As {@link #getDismountLocationForPassenger}, in the ship. */
    public Vec3 beside(RideShip ship, LivingEntity passenger) {
        BlockPos pos = seat();
        Vec3 middle = Plots.toShip(ship, Vec3.atCenterOf(pos));
        // Which way is up for one who walks, however the ship lies.
        Direction up = ship.frame().up(Direction.UP);
        Direction facing = facing();
        Direction[] sides = {facing.getClockWise(), facing.getCounterClockWise(), facing, facing.getOpposite(),
            Direction.UP, Direction.DOWN};
        for (int height : new int[] {0, 1, -1}) {
            for (Direction side : sides) {
                if (side.getAxis() != up.getAxis()) {
                    Vec3 feet = middle.relative(side, 1).relative(up, height - 0.5);
                    if (ShipRides.standsAt(passenger, ship, feet, up)) {
                        return feet;
                    }
                }
            }
        }
        return middle.relative(up, 0.5);
    }

    @Override
    public void tick() {
        if (level().isClientSide()) {
            return;
        }
        if (getPassengers().isEmpty() || ship() == null
                || !(level().getBlockState(seat()).getBlock() instanceof ControlSeatBlock)) {
            ejectPassengers(); // while it is still there, so that they get up beside it
            discard();
        }
    }

    // ------------------------------------------------------------------------------------------------ as an entity

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder data) {
        data.define(SEAT, BlockPos.ZERO);
    }

    /** Its type can be saved only because vanilla lets nobody ride one that can't. */
    @Override
    public boolean shouldBeSaved() {
        return false;
    }

    /** A client whose ship has crossed a seam may not have the chunk around it yet; its pilot goes on flying. */
    @Override
    public boolean isAlwaysTicking() {
        return true;
    }

    @Override
    protected boolean canAddPassenger(Entity passenger) {
        return getPassengers().isEmpty();
    }

    @Override
    public PushReaction getPistonPushReaction() {
        return PushReaction.IGNORE_ENTITY;
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float damage) {
        return false;
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
    }
}
