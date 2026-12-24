package io.github.chabelabela.worldengine.ship.fly;

import io.github.chabelabela.worldengine.content.ArtificialGravityBlock;
import io.github.chabelabela.worldengine.content.PropellerBlock;
import io.github.chabelabela.worldengine.content.RudderBlock;
import io.github.chabelabela.worldengine.content.ThrusterBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.nativebridge.ShipFittings;
import io.github.chabelabela.worldengine.nativebridge.ShipForce;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * The blocks of a ship that move and steer it, kept up to date block by block: thrusters and reaction wheels, and in the
 * water propellers, rudders, ballast tanks and pumps; and what gives those aboard their weight in orbit. The server
 * moves the ship by them; clients draw what burns and turns.
 */
public final class ShipParts {
    /** A thruster's push at full power, in newtons: it lifts 100 t on the home planet. */
    public static final double THRUST = 1.0e6;
    /** A reaction wheel's torque about each axis, in N m: it holds a thruster that is a block off centre. */
    public static final double WHEEL_TORQUE = 1.0e6;

    /** A propeller's push at full power and at a standstill, in newtons. */
    public static final double PROPULSION = 2.0e5;
    /** How far a rudder turns, in radians, and what the core takes its area for, in m². */
    public static final double RUDDER_ANGLE = Math.toRadians(35);
    private static final double RUDDER_AREA = 1;
    /** The water a ballast tank holds, in kg. */
    public static final double TANK = 900;
    /** What a pump moves, in m³/s: into and out of the tanks, and out of the space it stands in. */
    public static final double PUMPING = 0.5;
    /** Parts of each kind that count, at most: together no more than the core takes. */
    private static final int MOST = ShipFittings.MOST / 4;

    /** A thruster at block ({@code x}, {@code y}, {@code z}) of the ship, whose nozzle points along {@code nozzle}. */
    public record Thruster(int x, int y, int z, Direction nozzle, int signal) {
        /** How hard it burns, 0 to 1: with the pilot's {@code throttle} or its redstone signal, whichever is more. */
        public double power(double throttle) {
            return Math.max(throttle, signal / 15.0);
        }
    }

    /** A propeller at block ({@code x}, {@code y}, {@code z}) of the ship, whose blades are at its {@code blades}. */
    public record Propeller(int x, int y, int z, Direction blades, int signal) {
        /**
         * How hard it drives the ship away from its blades, -1 to 1: with the pilot's {@code throttle} or its redstone
         * signal, whichever is more.
         */
        public double power(double throttle) {
            return Math.abs(throttle) >= signal / 15.0 ? throttle : signal / 15.0;
        }
    }

    /** A rudder at block ({@code x}, {@code y}, {@code z}) of the ship: a plate across {@code axis}. */
    public record Rudder(int x, int y, int z, Direction.Axis axis) {
        /**
         * How far it is turned, in radians, from its own axis towards the way the pilot looks: so that the water flowing
         * aft past it turns the ship as {@code helm} says. That depends on whether it is before or behind the
         * {@code middle} of the ship.
         */
        public double angle(Helm helm, Vec3 middle) {
            if (axis == helm.forward().getAxis()) {
                return 0;
            }
            Vec3 forward = Vec3.atLowerCornerOf(helm.forward().getUnitVec3i());
            Vec3 up = new Vec3(0, 1, 0);
            boolean flat = axis == Direction.Axis.Y;
            Vec3 about = flat ? forward.cross(up) : up;
            double lever = new Vec3(x + 0.5, y + 0.5, z + 0.5).subtract(middle).cross(across()).dot(about);
            return Math.abs(lever) < 0.5 ? 0 : -(flat ? helm.lean() : helm.turn()) * Math.signum(lever) * RUDDER_ANGLE;
        }

        /** Across the plate when it isn't turned. */
        public Vec3 across() {
            return Vec3.atLowerCornerOf(Direction.get(Direction.AxisDirection.POSITIVE, axis).getUnitVec3i());
        }
    }

    private final TreeMap<Long, Thruster> thrusters = new TreeMap<>();
    private final TreeMap<Long, Propeller> propellers = new TreeMap<>();
    private final TreeMap<Long, Rudder> rudders = new TreeMap<>();
    private final LongSet wheels = new LongOpenHashSet();
    private final LongSet tanks = new LongOpenHashSet();
    private final LongSet pumps = new LongOpenHashSet();
    /** Artificial-gravity blocks that have a signal. */
    private final LongSet gravity = new LongOpenHashSet();
    private int version;

    /** Block (x, y, z) of the ship is {@code state} now. */
    public void set(int x, int y, int z, BlockState state) {
        long key = ShipCells.pack(x, y, z);
        boolean changed = put(thrusters, key, state.is(WorldEngineBlocks.thruster())
                ? new Thruster(x, y, z, state.getValue(ThrusterBlock.FACING), state.getValue(ThrusterBlock.POWER)) : null);
        changed |= put(propellers, key, state.is(WorldEngineBlocks.propeller()) ? new Propeller(x, y, z,
                state.getValue(PropellerBlock.FACING), state.getValue(PropellerBlock.POWER)) : null);
        changed |= put(rudders, key, state.is(WorldEngineBlocks.rudder())
                ? new Rudder(x, y, z, state.getValue(RudderBlock.AXIS)) : null);
        changed |= put(wheels, key, state.is(WorldEngineBlocks.reactionWheel()));
        changed |= put(tanks, key, state.is(WorldEngineBlocks.ballastTank()));
        changed |= put(pumps, key, state.is(WorldEngineBlocks.pump()));
        changed |= put(gravity, key, state.is(WorldEngineBlocks.artificialGravity())
                && state.getValue(ArtificialGravityBlock.POWERED));
        if (changed) {
            version++;
        }
    }

    private static <T> boolean put(TreeMap<Long, T> parts, long key, T part) {
        return !Objects.equals(part == null ? parts.remove(key) : parts.put(key, part), part);
    }

    private static boolean put(LongSet parts, long key, boolean there) {
        return there ? parts.add(key) : parts.remove(key);
    }

    public void clear() {
        thrusters.clear();
        propellers.clear();
        rudders.clear();
        wheels.clear();
        tanks.clear();
        pumps.clear();
        gravity.clear();
        version++;
    }

    /** Counts up whenever a part comes, goes or gets another signal. */
    public int version() {
        return version;
    }

    public Collection<Thruster> thrusters() {
        return Collections.unmodifiableCollection(thrusters.values());
    }

    public Collection<Propeller> propellers() {
        return Collections.unmodifiableCollection(propellers.values());
    }

    public Collection<Rudder> rudders() {
        return Collections.unmodifiableCollection(rudders.values());
    }

    public int tanks() {
        return tanks.size();
    }

    public int pumps() {
        return pumps.size();
    }

    /** Whether everything aboard has its weight in orbit too. */
    public boolean gravity() {
        return !gravity.isEmpty();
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

    /**
     * What the ship has to work with in the water, its {@code middle} being there: at {@code throttle}, with its rudders
     * at {@code helm} and {@code ballast} kg of water shared out among its tanks. Tanks that are close to each other
     * count as one.
     */
    public ShipFittings fittings(double throttle, Helm helm, Vec3 middle, double ballast) {
        ShipFittings fittings = new ShipFittings();
        propellers.values().stream().limit(MOST).forEach(p -> {
            double push = -PROPULSION * p.power(throttle);
            if (push != 0) {
                fittings.propeller(p.x + 0.5, p.y + 0.5, p.z + 0.5, push * p.blades.getStepX(),
                        push * p.blades.getStepY(), push * p.blades.getStepZ());
            }
        });
        rudders.values().stream().limit(MOST).forEach(r -> {
            double angle = r.angle(helm, middle);
            Vec3 across = r.across().scale(Math.cos(angle)).add(Vec3.atLowerCornerOf(helm.forward().getUnitVec3i())
                    .scale(Math.sin(angle)));
            fittings.rudder(r.x + 0.5, r.y + 0.5, r.z + 0.5, across.x, across.y, across.z, RUDDER_AREA);
        });
        if (ballast > 0) {
            // How many there are in each cube of 4 blocks, and the sum of their places.
            Map<Long, double[]> groups = new TreeMap<>();
            for (long key : tanks) {
                int x = ShipCells.x(key);
                int y = ShipCells.y(key);
                int z = ShipCells.z(key);
                double[] group = groups.computeIfAbsent(ShipCells.pack(x >> 2, y >> 2, z >> 2), k -> new double[4]);
                group[0] += x + 0.5;
                group[1] += y + 0.5;
                group[2] += z + 0.5;
                group[3]++;
            }
            double each = ballast / tanks.size();
            groups.values().stream().limit(MOST).forEach(g ->
                    fittings.ballast(g[0] / g[3], g[1] / g[3], g[2] / g[3], each * g[3]));
        }
        pumps.longStream().sorted().limit(MOST).forEach(key -> fittings.pump(ShipCells.x(key) + 0.5,
                ShipCells.y(key) + 0.5, ShipCells.z(key) + 0.5, PUMPING));
        return fittings;
    }
}
