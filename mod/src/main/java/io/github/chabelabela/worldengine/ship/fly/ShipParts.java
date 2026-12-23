package io.github.chabelabela.worldengine.ship.fly;

import io.github.chabelabela.worldengine.content.ThrusterBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.nativebridge.ShipForce;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.TreeMap;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The blocks of a ship that make it fly, kept up to date block by block: its thrusters and its reaction wheels. The
 * server moves the ship by them; clients draw what burns.
 */
public final class ShipParts {
    /** A thruster's push at full power, in newtons: it lifts 100 t on the home planet. */
    public static final double THRUST = 1.0e6;
    /** A reaction wheel's torque about each axis, in N m: it holds a thruster that is a block off centre. */
    public static final double WHEEL_TORQUE = 1.0e6;

    /** A thruster at block ({@code x}, {@code y}, {@code z}) of the ship, whose nozzle points along {@code nozzle}. */
    public record Thruster(int x, int y, int z, Direction nozzle, int signal) {
        /** How hard it burns, 0 to 1: with the pilot's {@code throttle} or its redstone signal, whichever is more. */
        public double power(double throttle) {
            return Math.max(throttle, signal / 15.0);
        }
    }

    private final TreeMap<Long, Thruster> thrusters = new TreeMap<>();
    private final LongSet wheels = new LongOpenHashSet();
    private int version;

    /** Block (x, y, z) of the ship is {@code state} now. */
    public void set(int x, int y, int z, BlockState state) {
        long key = ShipCells.pack(x, y, z);
        Thruster thruster = state.is(WorldEngineBlocks.thruster()) ? new Thruster(x, y, z,
                state.getValue(ThrusterBlock.FACING), state.getValue(ThrusterBlock.POWER)) : null;
        Thruster before = thruster == null ? thrusters.remove(key) : thrusters.put(key, thruster);
        boolean wheel = state.is(WorldEngineBlocks.reactionWheel());
        boolean changed = wheel ? wheels.add(key) : wheels.remove(key);
        if (changed || !java.util.Objects.equals(before, thruster)) {
            version++;
        }
    }

    public void clear() {
        thrusters.clear();
        wheels.clear();
        version++;
    }

    /** Counts up whenever a part comes, goes or gets another signal. */
    public int version() {
        return version;
    }

    public Collection<Thruster> thrusters() {
        return Collections.unmodifiableCollection(thrusters.values());
    }

    public int wheels() {
        return wheels.size();
    }

    /** The most torque the wheels give together about each axis, in N m. */
    public double torque() {
        return wheels.size() * WHEEL_TORQUE;
    }

    /**
     * What the thrusters do at {@code throttle}, in the ship's frame. Those that push the same way make up one force at
     * their weighted middle, which moves the ship just as they do, so there are at most six.
     */
    public List<ShipForce> forces(double throttle) {
        List<ShipForce> forces = new ArrayList<>(6);
        for (Direction nozzle : Direction.values()) {
            double power = 0;
            double x = 0;
            double y = 0;
            double z = 0;
            for (Thruster thruster : thrusters.values()) {
                double p = thruster.nozzle == nozzle ? thruster.power(throttle) : 0;
                power += p;
                x += p * (thruster.x + 0.5);
                y += p * (thruster.y + 0.5);
                z += p * (thruster.z + 0.5);
            }
            if (power > 0) {
                double push = -power * THRUST;
                forces.add(new ShipForce(push * nozzle.getStepX(), push * nozzle.getStepY(), push * nozzle.getStepZ(),
                        x / power, y / power, z / power));
            }
        }
        return forces;
    }
}
