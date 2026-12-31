package io.github.chabelabela.worldengine.ship.fly;

import io.github.chabelabela.worldengine.content.DecouplerBlock;
import io.github.chabelabela.worldengine.content.LandingLegBlock;
import io.github.chabelabela.worldengine.content.ParachuteBlock;
import io.github.chabelabela.worldengine.content.ParachuteBlock.Canopy;
import io.github.chabelabela.worldengine.nativebridge.Afloat;
import io.github.chabelabela.worldengine.nativebridge.FlightParts;
import io.github.chabelabela.worldengine.nativebridge.Heading;
import io.github.chabelabela.worldengine.nativebridge.ShipFittings;
import io.github.chabelabela.worldengine.nativebridge.ShipTank;
import io.github.chabelabela.worldengine.physics.PhysicsThread;
import io.github.chabelabela.worldengine.ship.ShipJoints;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Flies and steers a host's ships: works their throttles, rudders, legs and ballast tanks as their pilots do, and gives
 * the physics world what their parts do whenever that changes. A ship nobody sits in keeps its throttle, its reaction
 * wheels go on holding it, its pumps its depth, and its brakes are on.
 */
public final class ShipFlight {
    /** The throttle goes from nothing to full in this many ticks. */
    static final int THROTTLE_TICKS = 20;
    /** A parachute opens once its ship is no faster than this through the air, in m/s, which presses so hard, in Pa. */
    public static final double OPENS_AT = 250;
    private static final double OPENS_IN = 20;

    /** All that decides what a ship has at work to fly; {@code parts} is its {@link ShipParts#version}. */
    private record Working(int parts, float throttle, boolean braked, double pull) {
    }

    /** All that decides how it is steered. */
    private record Steered(int parts, boolean assist, Vec3 command, Vec3 push) {
    }

    /** All that decides where it is held. */
    private record Aimed(Hold hold, Vec3 nose) {
    }

    /** All that decides what its parts in the water do. */
    private record Fitted(int parts, float throttle, Helm helm, double ballast) {
    }

    /** What is remembered of a ship from tick to tick. */
    private static final class Memory {
        Working working;
        Steered steered;
        Aimed aimed;
        Fitted fitted;
        /** The {@link ShipParts#tankVersion} that the physics world has the tanks of. */
        Integer tanks;
        /** 1 or -1 while the throttle stays at zero because it came there that way and is still pushed on, or 0. */
        int stopped;
        final DepthHold depth = new DepthHold();
        /**
         * Whether it was made to dive, by its tanks or its rudders, and hasn't emptied its tanks since. One that floats
         * may bob under for a moment, and isn't to be held there.
         */
        boolean dives;

        Memory(ShipRecord ship) {
            dives = ship.ballast() > 0;
        }
    }

    private final ServerLevel level;
    private final PhysicsThread physics;
    private final Map<Integer, Memory> memories = new HashMap<>();

    /** Flies ships whose plots are in {@code level}. */
    public ShipFlight(ServerLevel level, PhysicsThread physics) {
        this.level = level;
        this.physics = physics;
    }

    /** Ship {@code id} is gone. */
    public void forget(int id) {
        memories.remove(id);
    }

    /** One server tick of {@code ship}, with everyone's {@code seats}; true if something changed that is saved. */
    public boolean tick(ShipRecord ship, Collection<SeatEntity> seats) {
        Memory memory = memories.computeIfAbsent(ship.id(), id -> new Memory(ship));
        ShipParts parts = ship.parts();
        boolean assist = ship.assist();
        boolean cut = false;
        boolean gear = false;
        SeatEntity stage = null;
        boolean piloted = false;
        Vec3 command = Vec3.ZERO;
        Vec3 push = Vec3.ZERO;
        int lever = 0;
        int turn = 0;
        int lean = 0;
        int tanks = 0;
        Direction forward = ship.helm().forward();
        for (SeatEntity seat : seats) {
            if (seat.ship() == ship) {
                PilotKeys keys = seat.takeKeys();
                forward = seat.facing();
                piloted = true;
                command = command.add(keys.command(forward));
                push = push.add(keys.push(forward));
                gear ^= (keys.bits() & PilotKeys.GEAR) != 0;
                stage = (keys.bits() & PilotKeys.STAGE) != 0 ? seat : stage;
                lever += keys.lever();
                turn += keys.turn();
                lean += keys.lean();
                tanks += keys.tanks();
                cut |= (keys.bits() & PilotKeys.CUT) != 0;
                Hold wish = seat.takeHold();
                if (wish != null) {
                    ship.setHold(wish);
                    assist |= !wish.steady(); // which is what holds it
                }
                if ((keys.bits() & PilotKeys.ASSIST) != 0) {
                    assist = !assist;
                }
            }
        }
        float throttle = cut ? 0 : throttle(memory, ship.throttle(), lever, !parts.propellers().isEmpty());
        boolean changed = throttle != ship.throttle() || assist != ship.assist();
        ship.setControls(throttle, assist);
        if (!assist) {
            ship.setHold(Hold.STEADY);
        }
        Vec3 nose = parts.nose();
        if (nose != null) {
            ship.setNose(nose);
        } else if (ship.nose() == null && piloted) {
            // One without engines: a glider looks ahead with its pilot, a capsule stands.
            ship.setNose(parts.wings() > 0 ? Vec3.atLowerCornerOf(forward.getUnitVec3i()) : new Vec3(0, 1, 0));
        }
        if (!parts.rudders().isEmpty()) {
            ship.setHelm(ship.helm().towards(Mth.clamp(turn, -1, 1), Mth.clamp(lean, -1, 1), forward));
        }
        double ballast = ballast(memory, ship, Mth.clamp(tanks, -1, 1));
        changed |= ballast != ship.ballast();
        ship.setBallast(ballast);

        if (gear) {
            fold(ship);
        }
        if (stage != null && !fire(level, ship, parts.stages().next()) && !setParachutes(ship, Canopy.PACKED,
                Canopy.READY) && stage.getFirstPassenger() instanceof ServerPlayer pilot) {
            pilot.sendOverlayMessage(Component.translatable("hud.worldengine.no_stage"));
        }
        if (ship.air().speed() <= OPENS_AT && ship.air().press() >= OPENS_IN) {
            setParachutes(ship, Canopy.READY, Canopy.OPEN);
        }
        giveTanks(memory, ship);

        int id = ship.id();
        Working working = new Working(parts.version(), Math.max(throttle, 0),
                !piloted || throttle == 0 && lever < 0, pull(ship));
        if (!working.equals(memory.working)) {
            memory.working = working;
            FlightParts flight = parts.flight(working.throttle, working.braked ? 1 : 0, working.pull);
            physics.submit(world -> world.setShipParts(id, flight));
        }
        Steered steered = new Steered(parts.version(), assist, unit(command), unit(push));
        if (!steered.equals(memory.steered)) {
            memory.steered = steered;
            ship.setCommand(steered.command, steered.push);
            double torque = parts.torque();
            physics.submit(world -> world.setShipSteering(id, torque, steered.command.x, steered.command.y,
                    steered.command.z, steered.assist, steered.push.x, steered.push.y, steered.push.z));
        }
        Aimed aimed = new Aimed(ship.hold(), ship.nose());
        if (!aimed.equals(memory.aimed)) {
            boolean none = aimed.nose == null || aimed.hold.steady();
            if (!none || memory.aimed != null) {
                Vec3 n = none ? new Vec3(0, 1, 0) : aimed.nose;
                Vec3 way = aimed.hold.way();
                physics.submit(world -> world.setShipHeading(id, none ? Heading.NONE : aimed.hold.heading(), n.x, n.y, n.z,
                        way.x, way.y, way.z));
            }
            memory.aimed = aimed;
        }
        Fitted fitted = new Fitted(parts.version(), throttle, ship.helm(), ballast);
        if (!fitted.equals(memory.fitted)) {
            memory.fitted = fitted;
            ShipFittings fittings = parts.fittings(throttle, ship.helm(), ship.box().getCenter(), ballast);
            physics.submit(world -> world.setShipFittings(id, fittings));
        }
        return changed;
    }

    private static Vec3 unit(Vec3 v) {
        return new Vec3(Mth.clamp(v.x, -1, 1), Mth.clamp(v.y, -1, 1), Mth.clamp(v.z, -1, 1));
    }

    /** Folds all legs of {@code ship} out, or in if they are. */
    private void fold(ShipRecord ship) {
        List<ShipParts.Leg> legs = List.copyOf(ship.parts().legs());
        boolean out = legs.stream().anyMatch(leg -> !leg.out());
        for (ShipParts.Leg leg : legs) {
            BlockPos pos = ship.anchor().offset(leg.x(), leg.y(), leg.z());
            BlockState state = level.getBlockState(pos);
            if (leg.out() != out && state.getBlock() instanceof LandingLegBlock) {
                LandingLegBlock.fold(level, pos, state, out);
            }
        }
    }

    /** What the parachutes of {@code ship} pull with at most, in newtons; it changes in steps as the ship gets lighter. */
    private static double pull(ShipRecord ship) {
        if (ship.mass() == null || ship.parts().parachutes(Canopy.OPEN) == 0) {
            return 0;
        }
        return ShipParts.PARACHUTES_BRAKE * Math.exp(Math.round(20 * Math.log(ship.mass().mass())) / 20.0);
    }

    /** All parachutes of {@code ship} that are {@code from} are {@code to} from now on; false if there are none. */
    private boolean setParachutes(ShipRecord ship, Canopy from, Canopy to) {
        if (ship.parts().parachutes(from) == 0) {
            return false;
        }
        for (var parachute : List.copyOf(ship.parts().parachutes().entrySet())) {
            long cell = parachute.getKey();
            BlockPos pos = ship.anchor().offset(ShipCells.x(cell), ShipCells.y(cell), ShipCells.z(cell));
            BlockState state = level.getBlockState(pos);
            if (parachute.getValue() == from && state.getBlock() instanceof ParachuteBlock) {
                ParachuteBlock.set(level, pos, state, to);
            }
        }
        return true;
    }

    /**
     * Fires the decouplers {@code shots} of {@code ship}, whose plot is in {@code level}: what they hold comes apart when
     * the ship's host next looks at it. False if there are none.
     */
    public static boolean fire(ServerLevel level, ShipRecord ship, List<ShipStages.Shot> shots) {
        for (ShipStages.Shot shot : shots) {
            BlockPos pos = ship.anchor().offset(ShipCells.x(shot.cell()), ShipCells.y(shot.cell()),
                    ShipCells.z(shot.cell()));
            BlockState state = level.getBlockState(pos);
            if (ShipJoints.isSet(state)) {
                level.setBlock(pos, state.setValue(DecouplerBlock.FACING, shot.side())
                        .setValue(DecouplerBlock.FIRED, true), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
        }
        if (!shots.isEmpty()) {
            ShipStages.Shot first = shots.getFirst();
            level.playSound(null, ship.anchor().offset(ShipCells.x(first.cell()), ShipCells.y(first.cell()),
                    ShipCells.z(first.cell())), SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, SoundSource.BLOCKS, 2, 0.6F);
        }
        return !shots.isEmpty();
    }

    /** {@code ship} is a piece of one that comes apart: the physics world is told at once which of the tanks it has. */
    public void shareTanks(ShipRecord ship) {
        Memory memory = memories.computeIfAbsent(ship.id(), id -> new Memory(ship));
        memory.tanks = ship.parts().tankVersion() - 1; // it has those of the whole, not none
        giveTanks(memory, ship);
    }

    /** Tells the physics world of {@code ship}'s tanks if they have changed. It knows best what is in those it had. */
    private void giveTanks(Memory memory, ShipRecord ship) {
        ShipParts parts = ship.parts();
        LongSet filled = ship.propellant().filled();
        if (memory.tanks != null && memory.tanks == parts.tankVersion() && filled.isEmpty()) {
            return;
        }
        boolean first = memory.tanks == null;
        memory.tanks = parts.tankVersion();
        if (first && parts.tanks().isEmpty()) {
            return;
        }
        List<ShipTank> tanks = new ArrayList<>(parts.tanks().size());
        List<ShipTank> had = new ArrayList<>();
        for (ShipParts.Tank tank : parts.tanks()) {
            if (!filled.isEmpty() && !filled.contains(tank.key())) {
                had.add(new ShipTank(tank.x(), tank.y(), tank.z(), tank.oxidizer(), 0, tank.capacity(),
                        ship.propellant().in(tank)));
            }
            tanks.add(new ShipTank(tank.x(), tank.y(), tank.z(), tank.oxidizer(), parts.stages().number(tank.key()),
                    tank.capacity(), ship.propellant().in(tank)));
        }
        int id = ship.id();
        if (!filled.isEmpty()) {
            physics.submit(world -> world.setShipTanks(id, had)); // it forgets those that were filled
        }
        physics.submit(world -> world.setShipTanks(id, tanks));
        ship.propellant().told(parts, physics.queuedTicks());
    }

    /**
     * Where the throttle is a tick later. It goes below zero only with propellers, which can drive a ship astern, and
     * stops at zero until the key is let go.
     */
    private static float throttle(Memory memory, float throttle, int lever, boolean astern) {
        int way = Mth.clamp(lever, -1, 1);
        if (way != memory.stopped) {
            memory.stopped = 0;
        }
        if (way == 0 || memory.stopped != 0) {
            return throttle;
        }
        // To whole thousandths, so that going up and down again ends at exactly nothing.
        float now = Math.round(Mth.clamp(throttle + (float) way / THROTTLE_TICKS, astern ? -1 : 0, 1) * 1000) / 1000F;
        if (throttle != 0 && now * throttle <= 0) {
            memory.stopped = way;
            return 0;
        }
        return now;
    }

    /**
     * The water in {@code ship}'s tanks a tick later, in kg: the pumps fill them while {@code way} is 1 and empty them
     * while it is -1; else, with assist on, they hold the ship at its depth.
     */
    private static double ballast(Memory memory, ShipRecord ship, int way) {
        ShipParts parts = ship.parts();
        double most = parts.ballastTanks() * ShipParts.TANK;
        double now = Math.min(ship.ballast(), most);
        double rate = parts.pumps() * ShipParts.PUMPING * 1000 / 20;
        Afloat afloat = ship.afloat();
        memory.dives |= way > 0 || ship.helm().lean() < 0;
        if (way == 0 && memory.dives && ship.assist() && ship.helm().lean() == 0 && ship.mass() != null && most > 0) {
            double wanted = memory.depth.ballast(ship.frame().toWorld(ship.box().getCenter()).y, ship.motion().vy(),
                    ship.mass().mass(), now, 20 * rate, afloat, ship.gravity());
            return Mth.clamp(now + Mth.clamp(wanted - now, -rate, rate), 0, most);
        }
        memory.depth.letGo();
        // There is nothing to fill them with out of the water.
        double then = way > 0 && !afloat.inWater() ? now : Mth.clamp(now + way * rate, 0, most);
        memory.dives &= way >= 0 || then > 0;
        return then;
    }
}
