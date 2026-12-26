package io.github.chabelabela.worldengine.ship;

import com.google.common.primitives.Doubles;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.chabelabela.worldengine.nativebridge.Afloat;
import io.github.chabelabela.worldengine.nativebridge.ShipAir;
import io.github.chabelabela.worldengine.nativebridge.ShipHolds;
import io.github.chabelabela.worldengine.nativebridge.ShipMass;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.ShipOrbit;
import io.github.chabelabela.worldengine.nativebridge.ShipStress;
import io.github.chabelabela.worldengine.nativebridge.SkinHeat;
import io.github.chabelabela.worldengine.planet.Daylight;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.fly.Helm;
import io.github.chabelabela.worldengine.ship.fly.Hold;
import io.github.chabelabela.worldengine.ship.fly.PropellantAboard;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.fly.StagePlan;
import io.github.chabelabela.worldengine.ship.ride.Pull;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import io.github.chabelabela.worldengine.ship.ride.ShipJump;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * One ship as the server keeps it: its id, its {@link Shipyard} plot, the box its blocks fill around the plot's
 * anchor, and how it moves.
 *
 * <p>The ship's frame is its plot's: block (x, y, z) of the ship is the plot block {@code anchor + (x, y, z)}, and the
 * motion places the anchor block's corner in the world. The motion is updated by the server thread from the physics
 * thread's snapshots; the mass is set by the physics thread when the ship is added.
 *
 * <p>While the ship is in orbit ({@link #orbit}), it is at its plot for all that is in the level: its frame is where its
 * blocks are, and stands still ({@link #berthed}). How it moves in space is {@link #inOrbit}.
 */
public final class ShipRecord implements RideShip {
    /** What is told of a ship's strain goes down by so much in a tick, at most. */
    private static final double RELAXES = 0.02;

    public static final Codec<ShipRecord> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("id").forGetter(ShipRecord::id),
            Codec.INT.fieldOf("plot").forGetter(ShipRecord::plot),
            Codec.INT.fieldOf("anchor_y").forGetter(ShipRecord::anchorY),
            Codec.INT.listOf(3, 3).fieldOf("min").forGetter(s -> List.of(s.min[0], s.min[1], s.min[2])),
            Codec.INT.listOf(3, 3).fieldOf("max").forGetter(s -> List.of(s.max[0], s.max[1], s.max[2])),
            Codec.INT.fieldOf("blocks").forGetter(ShipRecord::blockCount),
            Codec.DOUBLE.listOf(13, 13).fieldOf("motion").forGetter(s -> motionList(s.motion)),
            Codec.floatRange(-1, 1).optionalFieldOf("throttle", 0F).forGetter(ShipRecord::throttle),
            Codec.BOOL.optionalFieldOf("assist", true).forGetter(ShipRecord::assist),
            Codec.DOUBLE.listOf().optionalFieldOf("water", List.of()).forGetter(s -> Doubles.asList(s.water())),
            Codec.doubleRange(0, Double.MAX_VALUE).optionalFieldOf("ballast", 0.0).forGetter(ShipRecord::ballast),
            Codec.INT.optionalFieldOf("orbits").forGetter(s -> Optional.ofNullable(s.orbit).map(ShipOrbit::body)),
            Codec.DOUBLE.listOf(13, 13).optionalFieldOf("in_orbit").forGetter(
                    s -> Optional.ofNullable(s.inOrbit).map(ShipRecord::motionList)),
            Codec.DOUBLE.listOf().optionalFieldOf("propellant", List.of()).forGetter(s -> s.propellant.save()),
            Hold.Saved.CODEC.optionalFieldOf("hold").forGetter(s -> Optional.ofNullable(s.nose).map(
                    nose -> new Hold.Saved(s.hold.heading().ordinal(), s.hold.way(), nose))))
            .apply(i, (id, plot, anchorY, min, max, blocks, motion, throttle, assist, water, ballast, orbits,
                    inOrbit, propellant, hold) -> {
                ShipRecord ship = new ShipRecord(id, plot, anchorY, new int[] {min.get(0), min.get(1), min.get(2)},
                        new int[] {max.get(0), max.get(1), max.get(2)}, blocks, motionOf(motion));
                ship.setControls(throttle, assist);
                ship.setBallast(ballast);
                ship.propellant.load(propellant);
                hold.ifPresent(saved -> {
                    ship.hold = saved.hold();
                    ship.nose = saved.nose();
                });
                ship.water = water.size() % 4 == 0 ? Doubles.toArray(water) : new double[0];
                if (orbits.isPresent() && inOrbit.isPresent()) {
                    ship.setOrbit(new ShipOrbit(orbits.get(), 0, 0), motionOf(inOrbit.get()));
                }
                return ship;
            }));

    private final int id;
    private final int plot;
    private final int anchorY;
    private int[] min;
    private int[] max;
    private AABB box;
    private int blockCount;
    private volatile ShipMotion motion;
    private volatile ShipMass mass;
    private ShipOrbit orbit;
    private ShipMotion inOrbit;
    private ShipFrame frame;
    private ShipFrame before;
    private Pull pull = Pull.NONE;
    /** How much of its weight something holds up, evened out over a few ticks, and what those aboard feel of that. */
    private double heldUp = 1;
    private double weight = 1;
    private final ShipParts parts = new ShipParts();
    private float throttle;
    private boolean assist = true;
    private Hold hold = Hold.STEADY;
    private Vec3 nose;
    private StagePlan plan = StagePlan.NONE;
    private Helm helm = Helm.MIDSHIPS;
    private double ballast;
    private final PropellantAboard propellant = new PropellantAboard();
    /** How hard the pilot turns the ship about each of its axes and has gas jets push it along each, -1 to 1. */
    private Vec3 command = Vec3.ZERO;
    private Vec3 push = Vec3.ZERO;
    private ShipAir air = ShipAir.NONE;
    private SkinHeat skin = SkinHeat.COLD;
    private double strain;
    private long weighedSince = -1;
    private double gravity;
    private Afloat afloat = Afloat.NOT;
    private ShipHolds holds = ShipHolds.NONE;
    /** The water aboard until the ship first meets water: it was saved, or was in the structure it is made of. */
    private double[] water = new double[0];

    ShipRecord(int id, int plot, int anchorY, int[] min, int[] max, int blockCount, ShipMotion motion) {
        this.id = id;
        this.plot = plot;
        this.anchorY = anchorY;
        setBox(min, max);
        this.blockCount = blockCount;
        this.motion = motion;
        this.frame = frameOf(motion);
        this.before = frame;
    }

    @Override
    public int id() {
        return id;
    }

    public int plot() {
        return plot;
    }

    public int anchorY() {
        return anchorY;
    }

    @Override
    public BlockPos anchor() {
        return new BlockPos(Shipyard.anchorX(plot), anchorY, Shipyard.anchorZ(plot));
    }

    /** The lowest corner of the ship's blocks' box, in the ship's frame. */
    public int[] min() {
        return min.clone();
    }

    /** The highest corner of the ship's blocks' box, in the ship's frame (inclusive). */
    public int[] max() {
        return max.clone();
    }

    public int blockCount() {
        return blockCount;
    }

    void setBlockCount(int blockCount) {
        this.blockCount = blockCount;
    }

    /** The ship's blocks now fill the box from {@code min} to {@code max} (inclusive), in its frame. */
    void setBox(int[] min, int[] max) {
        this.min = min.clone();
        this.max = max.clone();
        this.box = new AABB(min[0], min[1], min[2], max[0] + 1, max[1] + 1, max[2] + 1);
    }

    /** The ship has a block at (x, y, z) of its frame: its box reaches there from now on. */
    void reachTo(int x, int y, int z) {
        if (!box.contains(x + 0.5, y + 0.5, z + 0.5)) {
            setBox(new int[] {Math.min(min[0], x), Math.min(min[1], y), Math.min(min[2], z)},
                    new int[] {Math.max(max[0], x), Math.max(max[1], y), Math.max(max[2], z)});
        }
    }

    public ShipMotion motion() {
        return motion;
    }

    /** The ship is on the ground's side, and moves so. */
    void setMotion(ShipMotion motion) {
        orbit = null;
        inOrbit = null;
        this.motion = motion;
        ShipFrame now = frameOf(motion);
        if (!now.samePlace(frame)) {
            frame = now;
        }
    }

    /** What the ship is in orbit about, or null while it is on the ground's side. */
    public ShipOrbit orbit() {
        return orbit;
    }

    /** How the ship moves in space while it is in {@link #orbit}, or null: see {@link ShipOrbit}. */
    public ShipMotion inOrbit() {
        return inOrbit;
    }

    @Override
    public double daylight() {
        return inOrbit == null ? 1 : Daylight.at(inOrbit.x(), inOrbit.y(), inOrbit.z(),
                Planets.ALL.get(orbit.body()).radius());
    }

    /** The ship is in orbit, and moves so in space. */
    void setOrbit(ShipOrbit orbit, ShipMotion inOrbit) {
        if (this.orbit == null) {
            motion = berth();
            frame = frameOf(motion);
            before = frame;
        }
        this.orbit = orbit;
        this.inOrbit = inOrbit;
    }

    /**
     * The ship was a piece of {@code other} until now, and goes on from where that is, as that moves: its blocks have the
     * same places in it. Its throttle is closed, as nobody aboard it opened it.
     */
    void comeFrom(ShipRecord other) {
        assist = other.assist;
        gravity = other.gravity;
        heldUp = other.heldUp;
        weight = other.weight;
        air = other.air;
        afloat = other.afloat;
        before = other.before;
        if (other.orbit != null) {
            pull = other.pull;
            setOrbit(other.orbit, other.inOrbit);
        }
    }

    /** Where the ship is in the level while it is in orbit: where its blocks are kept. */
    ShipMotion berth() {
        BlockPos anchor = anchor();
        return ShipMotion.at(anchor.getX(), anchor.getY(), anchor.getZ());
    }

    /** The ship, in orbit until now, is on the ground's side, and moves so: also a tick ago. */
    void comeDown(ShipMotion motion) {
        setMotion(motion);
        before = frameOf(new ShipMotion(motion.x() - motion.vx() / 20, motion.y() - motion.vy() / 20,
                motion.z() - motion.vz() / 20, motion.qx(), motion.qy(), motion.qz(), motion.qw(), 0, 0, 0, 0, 0, 0));
    }

    @Override
    public boolean berthed() {
        return orbit != null;
    }

    @Override
    public Pull pull() {
        return pull;
    }

    void setPull(Pull pull) {
        this.pull = pull;
    }

    @Override
    public double weight() {
        return weight;
    }

    /**
     * Something holds up this {@code share} of the ship's weight, where things weigh {@code here} times what they do at
     * home. Those aboard come to feel it over a few ticks, so that a bump doesn't lift anyone off their feet, or {@code
     * atOnce}. They never feel more than their usual weight: they can still jump up a step while the engines push hard.
     */
    void setWeight(double share, double here, boolean atOnce) {
        double now = parts.gravity() ? 1 / here : Mth.clamp(share, 0, 1 / here);
        heldUp = atOnce ? now : (heldUp + now) / 2;
        // In steps, as every change is sent; and engines don't hold a hovering ship up quite evenly.
        double even = Math.abs(heldUp - 1) < 0.1 ? 1 : Math.round(heldUp * 32) / 32.0;
        weight = Math.min(1, even * here);
    }

    /** The ship crosses a seam: it is where it was, and was a tick ago, on the other side. */
    void jump(ShipJump jump) {
        motion = jump.move(motion);
        frame = frameOf(motion);
        before = before.jump(jump);
    }

    /** A new tick begins: where the ship is becomes where it was the tick before. */
    void nextTick() {
        before = frame;
    }

    @Override
    public ShipFrame frame() {
        return frame;
    }

    @Override
    public ShipFrame before() {
        return before;
    }

    @Override
    public AABB box() {
        return box;
    }

    @Override
    public ShipHolds holds() {
        return holds;
    }

    /** How the ship lies in the water. */
    public Afloat afloat() {
        return afloat;
    }

    /** The water aboard, four numbers each: a place in the ship, then m³. */
    public double[] water() {
        return holds.hull() == 0 ? water : holds.water();
    }

    /** The ship starts with this water aboard. */
    void setWater(double[] water) {
        this.water = water;
    }

    /** What the physics thread tells of the water; true if there is more or less of it aboard. */
    boolean setAfloat(Afloat afloat, ShipHolds holds) {
        boolean changed = afloat.aboard() != this.afloat.aboard();
        this.afloat = afloat;
        this.holds = holds;
        return changed;
    }

    @Override
    public boolean known() {
        return true;
    }

    static ShipFrame frameOf(ShipMotion m) {
        return new ShipFrame(m.x(), m.y(), m.z(), m.qx(), m.qy(), m.qz(), m.qw());
    }

    /** What makes the ship fly. */
    public ShipParts parts() {
        return parts;
    }

    /** How far open the pilot left the throttle, 0 to 1; below 0, its propellers drive it astern. */
    public float throttle() {
        return throttle;
    }

    /** Whether the reaction wheels hold the ship steady by themselves. */
    public boolean assist() {
        return assist;
    }

    public void setControls(float throttle, boolean assist) {
        this.throttle = throttle;
        this.assist = assist;
    }

    /** What the ship holds its nose to while its pilot doesn't turn it and assist is on. */
    public Hold hold() {
        return hold;
    }

    public void setHold(Hold hold) {
        this.hold = hold;
    }

    /**
     * What counts as its nose, a unit vector in its frame: where its engines push it, or did when it had some. Null if it
     * never had any.
     */
    public Vec3 nose() {
        return nose;
    }

    public void setNose(Vec3 nose) {
        this.nose = nose;
    }

    /** What there is to get from each of its stages with what is in its tanks. */
    public List<StagePlan.Stage> stages() {
        return mass == null ? List.of() : plan.stages(mass.mass(), parts.tanks(), propellant::in);
    }

    void setPlan(StagePlan plan) {
        this.plan = plan;
    }

    /** How its rudders are set. */
    public Helm helm() {
        return helm;
    }

    public void setHelm(Helm helm) {
        this.helm = helm;
    }

    /** The water in all its ballast tanks together, in kg. */
    public double ballast() {
        return ballast;
    }

    public void setBallast(double ballast) {
        this.ballast = ballast;
    }

    /** What is in its tanks to burn. */
    public PropellantAboard propellant() {
        return propellant;
    }

    /** Which tanks have something in them for thrusters and jets, as {@link ShipParts#power} is told. */
    public int fed() {
        return parts.endless() ? ShipParts.ALL_FED : propellant.fed();
    }

    /** How its thrusters push it in a vacuum, in its frame, in newtons. */
    public Vec3 thrust() {
        return parts.thrust(Math.max(throttle, 0), 0, fed());
    }

    /** Whether any of its thrusters burns. */
    public boolean burns() {
        return parts.burns(Math.max(throttle, 0), fed());
    }

    /** How hard the pilot turns the ship about each of its axes, -1 to 1. */
    public Vec3 command() {
        return command;
    }

    /** How hard the pilot has gas jets push it along each of its axes, -1 to 1. */
    public Vec3 push() {
        return push;
    }

    public void setCommand(Vec3 command, Vec3 push) {
        this.command = command;
        this.push = push;
    }

    /** The air around it, and how it moves through that. */
    public ShipAir air() {
        return air;
    }

    void setAir(ShipAir air) {
        this.air = air;
    }

    /** How hot its skin is. */
    public SkinHeat skin() {
        return skin;
    }

    void setSkin(SkinHeat skin) {
        this.skin = skin;
    }

    /** What is asked of its weakest joint or wall, as a share of what that can take: the most of late. */
    public double strain() {
        return strain;
    }

    void setStress(ShipStress stress) {
        strain = Math.max(stress.strain(), strain - RELAXES);
        if (strain < RELAXES) {
            strain = 0;
        }
    }

    /** How many ticks of the physics world had been queued when its blocks last changed: it weighed otherwise then. */
    long weighedSince() {
        return weighedSince;
    }

    void weighedSince(long tick) {
        weighedSince = tick;
    }

    /** The ship's mass properties, with what is in its tanks, or null until the physics thread has added it. */
    public ShipMass mass() {
        return mass;
    }

    /** How strongly the planet below pulls the ship, in m/s². */
    public double gravity() {
        return gravity;
    }

    void setGravity(double gravity) {
        this.gravity = gravity;
    }

    void setMass(ShipMass mass) {
        this.mass = mass;
    }

    private static List<Double> motionList(ShipMotion m) {
        return List.of(m.x(), m.y(), m.z(), m.qx(), m.qy(), m.qz(), m.qw(), m.vx(), m.vy(), m.vz(), m.wx(), m.wy(),
                m.wz());
    }

    private static ShipMotion motionOf(List<Double> v) {
        return new ShipMotion(v.get(0), v.get(1), v.get(2), v.get(3), v.get(4), v.get(5), v.get(6), v.get(7), v.get(8),
                v.get(9), v.get(10), v.get(11), v.get(12));
    }
}
