package io.github.chabelabela.worldengine.ship.fly;

import io.github.chabelabela.worldengine.content.ArtificialGravityBlock;
import io.github.chabelabela.worldengine.content.GasJetsBlock;
import io.github.chabelabela.worldengine.content.LandingLegBlock;
import io.github.chabelabela.worldengine.content.LandingWheelBlock;
import io.github.chabelabela.worldengine.content.ParachuteBlock;
import io.github.chabelabela.worldengine.content.PropellerBlock;
import io.github.chabelabela.worldengine.content.RudderBlock;
import io.github.chabelabela.worldengine.content.ThrusterBlock;
import io.github.chabelabela.worldengine.content.WingBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.nativebridge.FlightParts;
import io.github.chabelabela.worldengine.nativebridge.ShipFittings;
import io.github.chabelabela.worldengine.ship.ShipJoints;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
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
 * The blocks of a ship that move and steer it, kept up to date block by block: thrusters with the tanks they burn from,
 * gas jets and reaction wheels; wings, legs and wheels; in the water propellers, rudders, ballast tanks and pumps; and
 * what gives those aboard their weight in orbit. The server moves the ship by them; clients draw what burns and turns.
 */
public final class ShipParts {
    /** A reaction wheel's torque about each axis, in N m: it holds a thruster that is a block off centre. */
    public static final double WHEEL_TORQUE = 1.0e6;

    /** A propeller's push at full power and at a standstill, in newtons. */
    public static final double PROPULSION = 2.0e5;
    /** How far a rudder turns, in radians, in water and in air, and what the core takes its area for, in m². */
    public static final double RUDDER_ANGLE = Math.toRadians(35);
    private static final double FLAP_ANGLE = 0.35;
    private static final double RUDDER_AREA = 1;
    /** The area of a wing block, in m². */
    private static final double WING_AREA = 1;
    /** The water a ballast tank holds, in kg. */
    public static final double TANK = 900;
    /** What a pump moves, in m³/s: into and out of the tanks, and out of the space it stands in. */
    public static final double PUMPING = 0.5;
    /** Parts of each kind that count, at most: together no more than the core takes. */
    private static final int MOST = ShipFittings.MOST / 4;
    private static final int MOST_ENGINES = FlightParts.MOST / 4;
    private static final int MOST_WINGS = FlightParts.MOST / 4;
    /** Of each other kind that flies. */
    private static final int MOST_OTHERS = FlightParts.MOST / 8;

    /** What a block of propellant weighs, in kg: liquid methane, and the liquid oxygen that burns it. */
    public static final double FUEL = 423;
    public static final double OXIDIZER = 1_141;
    /** The air's pressure at the home planet's sea, in Pa, which thrusters' {@link Engine#dense} is for. */
    public static final double SEA_PRESSURE = 304_000;

    /**
     * What thrusters there are: how hard one pushes at full power in a vacuum, in newtons, which share of that is left at
     * the home planet's sea, and how fast its gas leaves it in a vacuum, in m/s.
     */
    public enum Engine {
        /** Lifts 100 t on the home planet. */
        THRUSTER(1.25e6, 0.8, 2_850),
        /** For space: weaker, but it gets more out of what it burns. */
        VACUUM(4.0e5, 0.2, 3_380);

        /** How far a nozzle can swivel to steer, in radians. */
        private static final double SWIVEL = 0.1;

        public final double push;
        public final double dense;
        public final double gas;

        Engine(double push, double dense, double gas) {
            this.push = push;
            this.dense = dense;
            this.gas = gas;
        }

        /** What it pushes with in air of {@code pressure} Pa, in newtons. */
        public double push(double pressure) {
            return push * Math.max(0, 1 - (1 - dense) * pressure / SEA_PRESSURE);
        }

        /** What it burns at full power, in kg/s. */
        public double flow() {
            return push / gas;
        }
    }

    /** What gas jets push with, in newtons, and what they take for that, in kg/s. */
    private static final double JET = 2.0e4;
    private static final double JET_FLOW = JET / 2_400;

    /**
     * How a leg folds out: from its hinge, so far behind the middle of its block and above the block's bottom, its foot
     * is a leg's length away, and comes to rest at such an angle from straight down.
     */
    public static final double HINGE_BACK = 0.35;
    public static final double HINGE_UP = 0.15;
    public static final double LEG = 1.85;
    public static final double LEG_ANGLE = Math.toRadians(30);
    /** How far the ship can sink onto a leg and a wheel, in metres, and the most each holds, in newtons. */
    public static final double LEG_GIVES = 0.7;
    private static final double LEG_HOLDS = 1.0e6;
    public static final double WHEEL_GIVES = 0.35;
    private static final double WHEEL_HOLDS = 5.0e5;

    /** A parachute's area, in m²: it lets 10 t down at 7 m/s. */
    public static final double PARACHUTE = 1_000;
    /** While they are fast, parachutes open only so far that together they brake the ship by this much, in m/s². */
    public static final double PARACHUTES_BRAKE = 150;
    /** Nor does any of them pull harder than this, in newtons, which a block of wood stands from any side. */
    private static final double PARACHUTE_HOLDS = 1.5e6;

    /** A thruster at block ({@code x}, {@code y}, {@code z}) of the ship, whose nozzle points along {@code nozzle}. */
    public record Thruster(int x, int y, int z, Direction nozzle, int signal, Engine engine) {
        public long key() {
            return ShipCells.pack(x, y, z);
        }
    }

    /** What {@link #power} and others are told of the tanks when there is something in all of them. */
    public static final int ALL_FED = -1;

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

    /** A tank at block ({@code x}, {@code y}, {@code z}) of the ship, for oxidizer or for fuel. */
    public record Tank(int x, int y, int z, boolean oxidizer) {
        public long key() {
            return ShipCells.pack(x, y, z);
        }

        /** What fits in, in kg. */
        public double capacity() {
            return oxidizer ? OXIDIZER : FUEL;
        }
    }

    /** Gas jets at block ({@code x}, {@code y}, {@code z}) of the ship, on the side of what is behind {@code facing}. */
    public record Jets(int x, int y, int z, Direction facing) {
    }

    /** A leg at block ({@code x}, {@code y}, {@code z}) of the ship, on a wall that faces {@code facing}. */
    public record Leg(int x, int y, int z, Direction facing, boolean out) {
        /** Where its hinge is, in the ship's frame. */
        public Vec3 hinge() {
            return new Vec3(x + 0.5 - HINGE_BACK * facing.getStepX(), y + HINGE_UP,
                    z + 0.5 - HINGE_BACK * facing.getStepZ());
        }

        /** Right above where its foot comes to rest, as high as its hinge. */
        public Vec3 overFoot() {
            return hinge().add(Vec3.atLowerCornerOf(facing.getUnitVec3i()).scale(LEG * Math.sin(LEG_ANGLE)));
        }

        /** How far its foot is below its hinge. */
        public static double reach() {
            return LEG * Math.cos(LEG_ANGLE);
        }
    }

    /** A wheel at block ({@code x}, {@code y}, {@code z}) of the ship, which rolls along {@code axis}. */
    public record LandingWheel(int x, int y, int z, Direction.Axis axis) {
        /** How far the ground is below the middle of its block while nothing rests on it. */
        public static final double REACH = 0.5;
    }

    private final TreeMap<Long, Thruster> thrusters = new TreeMap<>();
    private final TreeMap<Long, Tank> tanks = new TreeMap<>();
    private final LongSet endless = new LongOpenHashSet();
    private final TreeMap<Long, Jets> jets = new TreeMap<>();
    private final TreeMap<Long, Direction.Axis> wings = new TreeMap<>();
    private final TreeMap<Long, Leg> legs = new TreeMap<>();
    private final TreeMap<Long, LandingWheel> landingWheels = new TreeMap<>();
    private final TreeMap<Long, Propeller> propellers = new TreeMap<>();
    private final TreeMap<Long, Rudder> rudders = new TreeMap<>();
    private final LongSet wheels = new LongOpenHashSet();
    private final LongSet ballastTanks = new LongOpenHashSet();
    private final LongSet pumps = new LongOpenHashSet();
    /** Artificial-gravity blocks that have a signal. */
    private final LongSet gravity = new LongOpenHashSet();
    private final TreeMap<Long, ParachuteBlock.Canopy> parachutes = new TreeMap<>();
    /** Decouplers that are still to be fired. */
    private final LongSet decouplers = new LongOpenHashSet();
    private ShipStages stages = ShipStages.WHOLE;
    private int version;
    private int tankVersion;

    /** Block (x, y, z) of the ship is {@code state} now. */
    public void set(int x, int y, int z, BlockState state) {
        long key = ShipCells.pack(x, y, z);
        boolean tank = state.is(WorldEngineBlocks.oxidizerTank()) || state.is(WorldEngineBlocks.fuelTank());
        boolean changed = put(tanks, key, tank ? new Tank(x, y, z, state.is(WorldEngineBlocks.oxidizerTank())) : null);
        if (changed) {
            tankVersion++;
        }
        changed |= put(endless, key, state.is(WorldEngineBlocks.endlessTank()));
        Engine engine = state.is(WorldEngineBlocks.thruster()) ? Engine.THRUSTER
                : state.is(WorldEngineBlocks.vacuumEngine()) ? Engine.VACUUM : null;
        changed |= put(thrusters, key, engine == null ? null : new Thruster(x, y, z,
                state.getValue(ThrusterBlock.FACING), state.getValue(ThrusterBlock.POWER), engine));
        changed |= put(jets, key, state.is(WorldEngineBlocks.gasJets())
                ? new Jets(x, y, z, state.getValue(GasJetsBlock.FACING)) : null);
        changed |= put(wings, key, state.is(WorldEngineBlocks.wing()) ? state.getValue(WingBlock.AXIS) : null);
        changed |= put(legs, key, state.is(WorldEngineBlocks.landingLeg()) ? new Leg(x, y, z,
                state.getValue(LandingLegBlock.FACING), state.getValue(LandingLegBlock.OPEN)) : null);
        changed |= put(landingWheels, key, state.is(WorldEngineBlocks.landingWheel())
                ? new LandingWheel(x, y, z, state.getValue(LandingWheelBlock.AXIS)) : null);
        changed |= put(propellers, key, state.is(WorldEngineBlocks.propeller()) ? new Propeller(x, y, z,
                state.getValue(PropellerBlock.FACING), state.getValue(PropellerBlock.POWER)) : null);
        changed |= put(rudders, key, state.is(WorldEngineBlocks.rudder())
                ? new Rudder(x, y, z, state.getValue(RudderBlock.AXIS)) : null);
        changed |= put(wheels, key, state.is(WorldEngineBlocks.reactionWheel()));
        changed |= put(ballastTanks, key, state.is(WorldEngineBlocks.ballastTank()));
        changed |= put(pumps, key, state.is(WorldEngineBlocks.pump()));
        changed |= put(gravity, key, state.is(WorldEngineBlocks.artificialGravity())
                && state.getValue(ArtificialGravityBlock.POWERED));
        changed |= put(parachutes, key, state.is(WorldEngineBlocks.parachute()) ? state.getValue(ParachuteBlock.CANOPY)
                : null);
        put(decouplers, key, ShipJoints.isSet(state)); // what follows from them is in the stages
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
        tanks.clear();
        endless.clear();
        jets.clear();
        wings.clear();
        legs.clear();
        landingWheels.clear();
        propellers.clear();
        rudders.clear();
        wheels.clear();
        ballastTanks.clear();
        pumps.clear();
        gravity.clear();
        parachutes.clear();
        decouplers.clear();
        stages = ShipStages.WHOLE;
        version++;
        tankVersion++;
    }

    /** Whether any decoupler is still to be fired: if not, the ship is {@link ShipStages#WHOLE}. */
    public boolean staged() {
        return !decouplers.isEmpty();
    }

    /** The ship's blocks are held together like this from now on. */
    public void setStages(ShipStages stages) {
        if (!stages.equals(this.stages)) {
            version++;
            tankVersion += stages.sameTanks(this.stages) ? 0 : 1;
        }
        this.stages = stages;
    }

    /** The parts that decouplers hold together, as of the last {@link #setStages}. */
    public ShipStages stages() {
        return stages;
    }

    /** The bit of the tanks with a {@code number} in {@link #power}'s {@code fed}. */
    public static int bit(int number) {
        return 1 << Math.min(number, 31);
    }

    /**
     * How hard {@code thruster} burns, 0 to 1: with the pilot's {@code throttle}, unless it waits for its stage, or its
     * redstone signal, whichever is more; not at all with nothing in its tanks. {@code fed} has a bit for each
     * {@link ShipStages#number} of tanks that have something in them.
     */
    public double power(Thruster thruster, double throttle, int fed) {
        long at = thruster.key();
        if ((fed & bit(stages.number(at))) == 0) {
            return 0;
        }
        return Math.max(stages.waits(at) ? 0 : throttle, thruster.signal / 15.0);
    }

    /**
     * The tanks that what flies the ship now draws from, a bit for each number as in {@link #power}: those of the
     * thrusters that don't wait for their stage, or without any of the gas jets, or else all.
     */
    public int drawnFrom() {
        int from = 0;
        for (Thruster t : lit()) {
            from |= bit(stages.number(t.key()));
        }
        if (from == 0) {
            for (long at : jets.keySet()) {
                from |= bit(stages.number(at));
            }
        }
        return from == 0 ? ALL_FED : from;
    }

    /** Counts up whenever a part comes, goes or gets another signal. */
    public int version() {
        return version;
    }

    /** Counts up whenever a tank for propellant comes or goes, or feeds other engines. */
    public int tankVersion() {
        return tankVersion;
    }

    public Collection<Thruster> thrusters() {
        return Collections.unmodifiableCollection(thrusters.values());
    }

    /** Those thrusters that burn with the throttle now: the others wait for their stage. */
    public List<Thruster> lit() {
        return thrusters.values().stream().filter(t -> !stages.waits(t.key())).toList();
    }

    /**
     * The way the engines push the ship, a unit vector in its frame: those that burn with the throttle now, or all of
     * them if those don't push it anywhere. Null if none do.
     */
    public Vec3 nose() {
        Vec3 nose = nose(lit());
        return nose == null ? nose(thrusters.values()) : nose;
    }

    private static Vec3 nose(Collection<Thruster> thrusters) {
        Vec3 push = Vec3.ZERO;
        for (Thruster t : thrusters) {
            push = push.subtract(Vec3.atLowerCornerOf(t.nozzle.getUnitVec3i()).scale(t.engine.push));
        }
        return push.length() < 1 ? null : push.normalize();
    }

    /** The tanks for propellant, always in the same order. */
    public Collection<Tank> tanks() {
        return Collections.unmodifiableCollection(tanks.values());
    }

    /** Whether the ship flies without using anything up. */
    public boolean endless() {
        return !endless.isEmpty();
    }

    public Collection<Jets> jets() {
        return Collections.unmodifiableCollection(jets.values());
    }

    /** The parachutes, by their packed places in the ship, and what each does. */
    public Map<Long, ParachuteBlock.Canopy> parachutes() {
        return Collections.unmodifiableMap(parachutes);
    }

    /** How many parachutes do {@code canopy}. */
    public int parachutes(ParachuteBlock.Canopy canopy) {
        return Collections.frequency(parachutes.values(), canopy);
    }

    /** How many wing blocks there are. */
    public int wings() {
        return wings.size();
    }

    public Collection<Leg> legs() {
        return Collections.unmodifiableCollection(legs.values());
    }

    public Collection<LandingWheel> landingWheels() {
        return Collections.unmodifiableCollection(landingWheels.values());
    }

    public Collection<Propeller> propellers() {
        return Collections.unmodifiableCollection(propellers.values());
    }

    public Collection<Rudder> rudders() {
        return Collections.unmodifiableCollection(rudders.values());
    }

    public int ballastTanks() {
        return ballastTanks.size();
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

    /** Whether there is anything to turn the ship with but the air and the water that flow past it. */
    public boolean steers() {
        return !wheels.isEmpty() || !jets.isEmpty() || !thrusters.isEmpty();
    }

    /** As {@link #thrust(double, double, int)}, with something in all tanks. */
    public Vec3 thrust(double throttle, double pressure) {
        return thrust(throttle, pressure, ALL_FED);
    }

    /**
     * How the thrusters push the ship at {@code throttle} in air of {@code pressure} Pa, in its frame, in newtons, with
     * tanks as {@code fed} says ({@link #power}). Those that push against each other don't push it.
     */
    public Vec3 thrust(double throttle, double pressure, int fed) {
        double[] push = new double[3];
        for (Thruster t : thrusters.values()) {
            double p = -power(t, throttle, fed) * t.engine.push(pressure);
            push[0] += p * t.nozzle.getStepX();
            push[1] += p * t.nozzle.getStepY();
            push[2] += p * t.nozzle.getStepZ();
        }
        return new Vec3(push[0], push[1], push[2]);
    }

    /** Whether any thruster burns at {@code throttle}, with tanks as {@code fed} says ({@link #power}). */
    public boolean burns(double throttle, int fed) {
        return thrusters.values().stream().anyMatch(t -> power(t, throttle, fed) > 0);
    }

    /**
     * What the ship has to fly with: its thrusters at {@code throttle}, its wheels braked by {@code brake}, 0 to 1, and its
     * parachutes, which pull with {@code pull} newtons together at most.
     */
    public FlightParts flight(double throttle, double brake, double pull) {
        FlightParts parts = new FlightParts();
        boolean endless = endless();
        thrusters.values().stream().filter(t -> power(t, throttle, ALL_FED) > 0).limit(MOST_ENGINES).forEach(t -> {
            Engine e = t.engine;
            parts.engine(t.x + 0.5, t.y + 0.5, t.z + 0.5, -e.push * t.nozzle.getStepX(), -e.push * t.nozzle.getStepY(),
                    -e.push * t.nozzle.getStepZ(), e.dense, e.flow(), Engine.SWIVEL, power(t, throttle, ALL_FED),
                    endless ? FlightParts.ENDLESS : stages.number(t.key()));
        });
        jets.entrySet().stream().limit(MOST_OTHERS).forEach(jet -> {
            Jets j = jet.getValue();
            parts.jet(j.x + 0.5, j.y + 0.5, j.z + 0.5, JET, JET_FLOW,
                    endless ? FlightParts.ENDLESS : stages.number(jet.getKey()));
        });
        wings.entrySet().stream().limit(MOST_WINGS).forEach(wing -> surface(parts, ShipCells.x(wing.getKey()),
                ShipCells.y(wing.getKey()), ShipCells.z(wing.getKey()), wing.getValue(), WING_AREA, 0));
        rudders.values().stream().limit(MOST_OTHERS).forEach(r ->
                surface(parts, r.x, r.y, r.z, r.axis, RUDDER_AREA, FLAP_ANGLE));
        legs.values().stream().filter(Leg::out).limit(MOST_OTHERS).forEach(l -> {
            Vec3 at = l.overFoot();
            parts.leg(at.x, at.y, at.z, 0, -1, 0, Leg.reach(), LEG_GIVES, LEG_HOLDS, 0, 0, 0, 0);
        });
        double each = Math.min(pull / Math.clamp(parachutes(ParachuteBlock.Canopy.OPEN), 1, MOST_OTHERS),
                PARACHUTE_HOLDS);
        parachutes.entrySet().stream().filter(p -> p.getValue() == ParachuteBlock.Canopy.OPEN).limit(MOST_OTHERS)
                .forEach(p -> parts.chute(ShipCells.x(p.getKey()) + 0.5, ShipCells.y(p.getKey()),
                        ShipCells.z(p.getKey()) + 0.5, PARACHUTE, each)); // its lines are tied to what it is on
        landingWheels.values().stream().limit(MOST_OTHERS).forEach(w -> parts.leg(w.x + 0.5, w.y + 0.5, w.z + 0.5, 0,
                -1, 0, LandingWheel.REACH, WHEEL_GIVES, WHEEL_HOLDS, w.axis == Direction.Axis.X ? 1 : 0, 0,
                w.axis == Direction.Axis.Z ? 1 : 0, brake));
        return parts;
    }

    private static void surface(FlightParts parts, int x, int y, int z, Direction.Axis across, double area,
            double turns) {
        parts.surface(x + 0.5, y + 0.5, z + 0.5, across == Direction.Axis.X ? 1 : 0, across == Direction.Axis.Y ? 1 : 0,
                across == Direction.Axis.Z ? 1 : 0, area, turns);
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
            for (long key : ballastTanks) {
                int x = ShipCells.x(key);
                int y = ShipCells.y(key);
                int z = ShipCells.z(key);
                double[] group = groups.computeIfAbsent(ShipCells.pack(x >> 2, y >> 2, z >> 2), k -> new double[4]);
                group[0] += x + 0.5;
                group[1] += y + 0.5;
                group[2] += z + 0.5;
                group[3]++;
            }
            double each = ballast / ballastTanks.size();
            groups.values().stream().limit(MOST).forEach(g ->
                    fittings.ballast(g[0] / g[3], g[1] / g[3], g[2] / g[3], each * g[3]));
        }
        pumps.longStream().sorted().limit(MOST).forEach(key -> fittings.pump(ShipCells.x(key) + 0.5,
                ShipCells.y(key) + 0.5, ShipCells.z(key) + 0.5, PUMPING));
        return fittings;
    }
}
