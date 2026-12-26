package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.space.SpacePlace;
import io.github.chabelabela.worldengine.client.space.SpaceView;
import io.github.chabelabela.worldengine.nativebridge.Heading;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.ShipHolds;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.Daylight;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.Shipyard;
import io.github.chabelabela.worldengine.ship.fly.Helm;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.fly.ShipStages;
import io.github.chabelabela.worldengine.ship.fly.StagePlan;
import io.github.chabelabela.worldengine.ship.ride.Pull;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import io.github.chabelabela.worldengine.ship.ride.ShipJump;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import io.github.chabelabela.worldengine.ship.sync.ShipCopy;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.github.chabelabela.worldengine.ship.sync.SpacePayloads;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.Util;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * One ship as a client sees it: its copy of the ship's blocks (filled by the server's start, sections and edits), where
 * the server says it is ({@link PoseTrack}), its meshes on the GPU, and its block entities. Meshing runs off the render
 * thread, one job at a time per ship ({@link ShipMesher}); everything else is on the render thread.
 *
 * <p>The ship's blocks are also in its plot in the client's level ({@link PlotChunks}), where the player's own changes
 * to them show at once, before the server confirms them, as vanilla's do in the world. Where the plot differs from the
 * copy, that is a guess: it is drawn, and collided with, but the copy stays as the server has it.
 */
final class ClientShip implements RideShip, AutoCloseable {
    /**
     * The world's light around the ship is sampled this often, and a new ship's first meshes wait at most this long for
     * the world's light to be known there.
     */
    static final int LIGHT_TICKS = 10;
    /** A guess the server hasn't confirmed or corrected for this long is dropped. */
    static final int GUESS_TICKS = 100;
    /** How vanilla sets a block the server tells of. */
    private static final int SERVER_FLAGS = Block.UPDATE_ALL | Block.UPDATE_KNOWN_SHAPE;
    /** Metres off from where it is put from which on a ship just is there. */
    private static final double FAR = 200;

    /** A block of the plot that isn't the copy's, since {@code tick}. */
    private record Guess(BlockState state, long tick) {
    }

    final int id;
    private BlockPos anchor;
    /** The box of the server's blocks, and of those with the guesses. */
    private int[] serverMin;
    private int[] serverMax;
    private int[] min;
    private int[] max;
    private AABB box;
    private final Long2ObjectMap<Guess> guesses = new Long2ObjectOpenHashMap<>();
    final ShipCopy copy = new ShipCopy();
    final PoseTrack track = new PoseTrack();
    /** What makes it fly: those of its blocks that burn and turn it. */
    final ShipParts parts = new ShipParts();
    final Undercarriage undercarriage = new Undercarriage();
    /** The air it flies through, and its parachutes in that. */
    final HotAir air = new HotAir();
    final Canopies canopies = new Canopies();
    private final PlotChunks plots;
    private ShipPayloads.Controls controls;
    private static final double[] NO_WATER = new double[0];
    /** The spaces inside it with the water in them, this tick and the one before, and the levels last told. */
    private ShipHolds holds = ShipHolds.NONE;
    private ShipHolds holdsBefore = ShipHolds.NONE;
    private double[] levels;
    private double[] sea;
    private Vec3 velocity = Vec3.ZERO;
    /** {@link #velocity}, evened out once more: as far behind it as that is behind the truth. */
    private Vec3 velocityBehind = Vec3.ZERO;
    private final Map<PartSound.Kind, PartSound> sounds = new EnumMap<>(PartSound.Kind.class);
    private ShipPayloads.Gauges gauges;
    /** How its rudders were set a tick ago, and how far its propellers have turned with the throttle by then. */
    private Helm helmBefore = Helm.MIDSHIPS;
    private Helm helm = Helm.MIDSHIPS;
    private double turnedBefore;
    private double turned;
    private boolean closed;
    private OrbitTrack orbit;
    private ShipFrame frame;
    private ShipFrame before;
    private int expectedSections;
    private long expectedHash;
    /** The hash the server last said the ship's blocks have: from its start, then from each edit. */
    private long serverHash;
    private int receivedSections;
    private boolean complete;
    private final Long2ObjectMap<ShipSectionMesh> meshes = new Long2ObjectOpenHashMap<>();
    private final LongSet dirty = new LongOpenHashSet();
    private boolean remeshAll = true;
    private boolean lightChanged;
    private CompletableFuture<ShipMesher.Output> job;
    private boolean jobWasAll;
    private Vector3f jobCamera;
    private ShipLight light;
    private int skyMax = 15;
    private int outsideBlock;
    private boolean lightSampled;
    private int unlitTicks;
    private boolean failed;
    /** Set while it is drawn as one with what it has just come apart from. */
    private Parting parting;
    private final Long2ObjectMap<BlockEntity> blockEntities = new Long2ObjectOpenHashMap<>();
    private final Map<BlockEntity, BlockEntityRenderState> renderStates = new IdentityHashMap<>();

    /** Ship {@code id}, whose blocks are also kept in {@code plots}. */
    ClientShip(int id, PlotChunks plots) {
        this.id = id;
        this.plots = plots;
    }

    /** One client tick begins: the ship goes on to its next pose, and whoever is aboard with it. */
    void advance() {
        if (orbit != null) {
            orbit.tick();
        }
        if (parting != null) {
            parting.tick();
        }
        track.tick();
        PoseTrack.Pose pose = track.at(1.0F);
        if (pose == null) {
            return;
        }
        before = frame;
        ShipFrame now = frame(pose);
        if (frame == null || !now.samePlace(frame)) {
            frame = now;
        }
        if (before == null) {
            before = frame;
        }
        flow();
        helmBefore = helm;
        helm = controls == null ? Helm.MIDSHIPS : controls.helm();
        turnedBefore = turned % (2 * Math.PI);
        turned = turnedBefore + MovingParts.SPIN * throttle();
        if (box != null) {
            Vec3 middle = box.getCenter();
            Vec3 speed = frame.toWorld(middle).subtract(before.toWorld(middle)).scale(20);
            velocity = velocity.lerp(speed, 0.25); // poses don't come evenly
            velocityBehind = velocityBehind.lerp(velocity, 0.25);
        }
    }

    private static ShipFrame frame(PoseTrack.Pose pose) {
        return new ShipFrame(pose.x(), pose.y(), pose.z(), pose.qx(), pose.qy(), pose.qz(), pose.qw());
    }

    /** The ship crosses a seam: all this client has of where it is goes along. */
    void jump(ShipJump jump) {
        track.jump(jump);
        frame = frame == null ? null : frame.jump(jump);
        before = before == null ? null : before.jump(jump);
        velocity = jump.turn(velocity);
        velocityBehind = jump.turn(velocityBehind);
    }

    /**
     * The ship is somewhere else at once: in orbit, or back on the ground. It is there now and was a tick ago. What was
     * drawn of it goes on from where it was: that is some ticks behind. {@code leads}: see {@link OrbitTrack#goOnFrom}.
     */
    void put(ShipMotion to, Level level, boolean leads) {
        PoseTrack.Pose drawn = null;
        if (frame != null && orbit != null) {
            boolean up = !berthed();
            Vec3 middle = up ? frame.toWorld(orbit.centre()) : frame.origin();
            PoseTrack.Pose last = track.at(1.0F);
            SpaceView.AtPlanet from = SpaceView.atPlanet(level, middle,
                    new Quaterniond(last.qx(), last.qy(), last.qz(), last.qw()));
            if (up && from != null) {
                orbit.goOnFrom(from, leads);
            } else if (from != null) {
                drawn = overGround(to, level, from);
            }
        }
        track.put(to, drawn);
        frame = frame(track.at(1.0F));
        before = frame;
        velocity = new Vec3(to.vx(), to.vy(), to.vz());
        velocityBehind = velocity;
        if (!berthed()) {
            orbit = null;
        }
    }

    /**
     * This ship was a piece of {@code whole} until now: it goes on from where that is drawn, as that moved. Both are
     * drawn as one until each has meshes of its own.
     */
    void partFrom(ClientShip whole) {
        if (!track.hasPose() || !whole.track.hasPose() || whole.frame == null) {
            return;
        }
        if (berthed(track.at(1.0F)) && whole.berthed()) {
            frame = frame(track.at(1.0F));
            before = frame;
            if (orbit != null && whole.orbit != null) {
                orbit.goOnFrom(whole.orbit);
            }
        } else {
            track.goOnFrom(whole.track);
            frame = whole.frame;
            before = whole.before;
        }
        velocity = whole.velocity;
        velocityBehind = whole.velocityBehind;
        helm = whole.helm;
        helmBefore = whole.helmBefore;
        turned = whole.turned;
        turnedBefore = whole.turnedBefore;
        air.partFrom(whole.air);
        skyMax = whole.skyMax;
        outsideBlock = whole.outsideBlock;
        lightSampled = whole.lightSampled;
        if (whole.parting == null) {
            whole.parting = new Parting();
            whole.parting.add(whole);
        }
        parting = whole.parting;
        parting.add(this);
    }

    private static boolean berthed(PoseTrack.Pose pose) {
        return pose.x() >= Shipyard.ORIGIN_X;
    }

    /** Whether it has just come apart from another, and is still drawn as one with that. */
    boolean parting() {
        return parting != null;
    }

    /** Whether nothing keeps it from being drawn as its blocks now are. */
    boolean meshed() {
        return failed || complete && dirty.isEmpty() && !remeshAll && (job == null || job.isDone());
    }

    /** {@code from} in the level near {@code to}, where the ground is as good as flat for as far as a ship gets. */
    private static PoseTrack.Pose overGround(ShipMotion to, Level level, SpaceView.AtPlanet from) {
        SpaceView.AtPlanet there = SpaceView.atPlanet(level, new Vec3(to.x(), to.y(), to.z()), new Quaterniond());
        if (there == null || there.body() != from.body()) {
            return null;
        }
        Vector3d off = there.toLevel().transform(from.place().sub(there.place(), new Vector3d()));
        Quaterniond turn = there.toLevel().mul(from.turn(), new Quaterniond());
        return off.length() > FAR ? null : new PoseTrack.Pose(0, to.x() + off.x, to.y() + off.y, to.z() + off.z,
                turn.x, turn.y, turn.z, turn.w);
    }

    // ------------------------------------------------------------------------------------------------ orbit

    /** The server tells where in space the ship is, and has told {@code clock}. */
    void tell(SpacePayloads.Orbit word, OrbitClock clock) {
        if (orbit != null) {
            orbit.tell(word);
        } else if (WorldEngineMod.core() != null) {
            orbit = new OrbitTrack(WorldEngineMod.core().orbits(), clock, word);
        }
    }

    /** Where in space the ship is, or null unless it is in orbit. */
    OrbitTrack orbit() {
        return orbit;
    }

    @Override
    public Pull pull() {
        return orbit == null ? Pull.NONE : orbit.pull();
    }

    @Override
    public double weight() {
        return controls == null ? 1 : controls.weight();
    }

    @Override
    public double daylight() {
        if (orbit == null) {
            return 1;
        }
        SpacePlace at = orbit.at(1);
        NativeOrbits orbits = WorldEngineMod.core().orbits();
        Vector3d from = at.place().sub(SpacePlace.centre(orbits, at.body(), at.clock().planets()), new Vector3d());
        return Daylight.at(from.x, from.y, from.z, orbits.body(at.body()).radius());
    }

    // ------------------------------------------------------------------------------------------------ flight

    /** How much is asked of its weakest joint, in percent of what that can take; 0 while that is little. */
    int strain() {
        return controls == null ? 0 : controls.strain();
    }

    void setControls(ShipPayloads.Controls controls) {
        this.controls = controls;
    }

    void setGauges(ShipPayloads.Gauges gauges) {
        this.gauges = gauges;
    }

    /** How it lies in the water, or null if this client's player doesn't sit in it and was never told. */
    ShipPayloads.Gauges gauges() {
        return gauges;
    }

    Helm helm() {
        return helm;
    }

    Helm helmBefore() {
        return helmBefore;
    }

    /** How far {@code propeller} has turned, in radians. */
    double turned(ShipParts.Propeller propeller, float partialTick) {
        float throttle = throttle();
        double power = propeller.power(throttle);
        if (power != throttle) { // it has a signal that is stronger
            return MovingParts.SPIN * power * ((System.nanoTime() / 50_000_000.0) % 100_000);
        }
        return turnedBefore + (turned - turnedBefore) * partialTick;
    }

    /** How far open its throttle is, 0 to 1; below 0, its propellers drive it astern. */
    float throttle() {
        return controls == null ? 0 : controls.throttle();
    }

    /** Whether its reaction wheels hold it steady by themselves. */
    boolean assist() {
        return controls == null || controls.assist();
    }

    /** What it holds its nose to while its pilot doesn't turn it. */
    Heading heldTo() {
        return controls == null ? Heading.NONE : controls.holds();
    }

    /** What counts as its nose, a unit vector in its frame. */
    Vector3d nose() {
        return controls == null || controls.nose().lengthSquared() < 0.5F ? new Vector3d(0, 1, 0)
                : new Vector3d(controls.nose());
    }

    /** What there is to get from each of its stages, the present one first, as those who sit in it are told. */
    List<StagePlan.Stage> stages() {
        return gauges == null ? List.of() : gauges.stages();
    }

    /** Which of its tanks have something in them to burn, as {@link ShipParts#power} is told. */
    private int fed() {
        return controls == null ? 0 : controls.fed();
    }

    /** How hard {@code thruster} burns, 0 to 1. */
    double power(ShipParts.Thruster thruster) {
        return parts.power(thruster, throttle(), fed());
    }

    /** Whether {@code jets} hiss: its pilot uses them, and there is something in the tanks. */
    boolean hisses(ShipParts.Jets jets) {
        return !(command().equals(Vec3i.ZERO) && push().equals(Vec3i.ZERO))
                && (fed() & ShipParts.bit(parts.stages().number(ShipCells.pack(jets.x(), jets.y(), jets.z())))) != 0;
    }

    /** Which way its pilot turns it about its axes, and has gas jets push it along them. */
    Vec3i command() {
        return controls == null ? Vec3i.ZERO : controls.command();
    }

    Vec3i push() {
        return controls == null ? Vec3i.ZERO : controls.push();
    }

    /** How dense the air around it is: 1 at the home planet's sea, 0 where there is none. */
    double airAround() {
        if (orbit != null) {
            SpacePlace at = orbit.at(1);
            NativeOrbits orbits = WorldEngineMod.core().orbits();
            Vector3d from = at.place().sub(SpacePlace.centre(orbits, at.body(), at.clock().planets()), new Vector3d());
            return Planets.ALL.get(at.body()).airAt(from.length() - orbits.body(at.body()).radius());
        }
        Vec3 middle = frame == null || box == null ? null : frame.toWorld(box.getCenter());
        PlanetHit over = middle == null ? null : Planets.at(Mth.floor(middle.x), Mth.floor(middle.z));
        return over == null ? 1 : over.planet().airAt(middle.y - LevelShape.SEA_LEVEL);
    }

    /** Its mass in kg, or 0 while that isn't known. */
    float mass() {
        return controls == null ? 0 : controls.mass();
    }

    /** The gravity where it is, in m/s². */
    float gravity() {
        return controls == null ? 0 : controls.gravity();
    }

    /** How its middle moves, in m/s, evened out over a few ticks. */
    Vec3 velocity() {
        return velocity;
    }

    /** As {@link #velocity()}, but not late while the ship speeds up or falls; a little less even for that. */
    Vec3 velocityNow() {
        return velocity.scale(2).subtract(velocityBehind);
    }

    /** Starts the noise of each kind of its parts once one of them runs. */
    void roar(SoundManager manager) {
        for (PartSound.Kind kind : PartSound.Kind.values()) {
            PartSound sound = sounds.get(kind);
            if ((sound == null || !manager.isActive(sound)) && PartSound.runs(this, kind)) {
                sound = new PartSound(this, kind);
                sounds.put(kind, sound);
                manager.play(sound);
            }
        }
    }

    /** True once this client has forgotten the ship. */
    boolean closed() {
        return closed;
    }

    /** True once the ship is somewhere, and can stop, carry and push. */
    boolean placed() {
        return frame != null && anchor != null;
    }

    @Override
    public int id() {
        return id;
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
    public ShipFrame aimFrame() {
        return ClientShips.aimFrame(this);
    }

    @Override
    public ShipHolds holds() {
        return holds;
    }

    /** The spaces inside it, and the water in them {@code partialTick} of the way through this tick. */
    ShipHolds holds(float partialTick) {
        if (holds.isDry() || holdsBefore.hull() != holds.hull() || holdsBefore.isDry()) {
            return holds;
        }
        return holds.with(between(holdsBefore, holds.levels(), partialTick), NO_WATER);
    }

    /** From {@code from}'s levels, {@code part} of the way to {@code to}; water that comes or goes does so at once. */
    private static double[] between(ShipHolds from, double[] to, double part) {
        for (int i = 0; i < to.length; i++) {
            double level = from.level(i);
            if (Double.isFinite(level) && Double.isFinite(to[i])) {
                to[i] = level + (to[i] - level) * part;
            }
        }
        return to;
    }

    /** The world's water around each space, as {@link HoldView#findSea} finds it, or null. */
    double[] sea() {
        return sea;
    }

    void setHolds(ShipHolds now) {
        holds = now;
        holdsBefore = now;
        levels = now.levels();
        sea = null;
    }

    void setLevels(ShipPayloads.Levels told) {
        if (told.hull() == holds.hull() && (told.levels().length == 0 || told.levels().length == holds.size())) {
            levels = ShipPayloads.Levels.unpack(told.levels());
        }
    }

    /** The water in its hull goes on to where the server says it is; it isn't told every tick. */
    private void flow() {
        holdsBefore = holds;
        if (levels != null || !holds.isDry()) {
            holds = holds.with(levels == null ? null : between(holds, levels.clone(), 0.5), NO_WATER);
        }
    }

    @Override
    public boolean known() {
        return complete;
    }

    /** The server starts sending the ship (again): its copy is refilled; its meshes stay until the new ones are ready. */
    void start(ShipPayloads.Start start, ClientLevel level) {
        forgetPlot();
        guesses.clear();
        anchor = start.anchor();
        serverMin = start.min().clone();
        serverMax = start.max().clone();
        fitBox(level);
        expectedSections = start.sections();
        expectedHash = start.hash();
        serverHash = start.hash();
        receivedSections = 0;
        copy.clear();
        parts.clear();
        blockEntities.clear();
        renderStates.clear();
        complete = expectedSections == 0;
        remeshAll = true;
        failed = false;
    }

    /** Some of the ship's sections; true if the copy is complete but doesn't match the server's hash. */
    boolean sections(ShipPayloads.Sections sections, ClientLevel level) {
        for (ShipPayloads.Section section : sections.sections()) {
            copy.apply(section);
            receivedSections++;
            int ox = ShipCells.x(section.key()) << 4;
            int oy = ShipCells.y(section.key()) << 4;
            int oz = ShipCells.z(section.key()) << 4;
            BlockState[] states = section.states();
            for (int i = 0; i < states.length; i++) {
                if (!states[i].isAir()) {
                    parts.set(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15), states[i]);
                    plots.setBlock(level, anchor.offset(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15)), states[i]);
                }
            }
            for (ShipPayloads.BlockEntityTag be : section.blockEntities()) {
                int i = be.index();
                refreshBlockEntity(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15), level, true);
            }
        }
        remeshAll = true;
        failed = false;
        if (!complete && receivedSections >= expectedSections) {
            complete = true;
            restage();
            air.reshape();
            return copy.hash() != expectedHash;
        }
        return false;
    }

    /** Blocks of the ship changed; true if the copy no longer matches the server's hash. */
    boolean edits(ShipPayloads.Edits edits, ClientLevel level, long tick) {
        serverMin = edits.min().clone();
        serverMax = edits.max().clone();
        fitBox(level);
        copy.apply(edits);
        serverHash = edits.hash();
        for (long pos : edits.positions()) {
            int x = ShipCells.x(pos);
            int y = ShipCells.y(pos);
            int z = ShipCells.z(pos);
            parts.set(x, y, z, copy.get(x, y, z));
            // If the player has changed it too, vanilla keeps this until the server has seen that change.
            level.setServerVerifiedBlockState(anchor.offset(x, y, z), copy.get(x, y, z), SERVER_FLAGS);
            blockChanged(x, y, z, level, tick);
            refreshBlockEntity(x, y, z, level, true);
        }
        restage();
        return complete && copy.hash() != edits.hash();
    }

    /** Works out which of its parts are dropped with which decouplers, as the server does. */
    private void restage() {
        if (!parts.staged()) {
            parts.setStages(ShipStages.WHOLE);
            return;
        }
        Long2ObjectMap<BlockState> blocks = new Long2ObjectOpenHashMap<>();
        copy.sections().forEach((key, states) -> {
            int ox = ShipCells.x(key) << 4;
            int oy = ShipCells.y(key) << 4;
            int oz = ShipCells.z(key) << 4;
            for (int i = 0; i < states.length; i++) {
                if (!states[i].isAir()) {
                    blocks.put(ShipCells.pack(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15)), states[i]);
                }
            }
        });
        parts.setStages(ShipStages.of(blocks));
    }

    /** The plot's block at (x, y, z) of the ship's frame, or the copy's, may have changed. */
    void blockChanged(int x, int y, int z, ClientLevel level, long tick) {
        long key = ShipCells.pack(x, y, z);
        BlockState now = level.getBlockState(anchor.offset(x, y, z));
        if (now != copy.get(x, y, z)) {
            guesses.put(key, new Guess(now, tick));
        } else {
            guesses.remove(key);
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    dirty.add(ShipCells.sectionOf(x + dx, y + dy, z + dz));
                }
            }
        }
        air.reshape();
        failed = false;
        fitBox(level);
        refreshBlockEntity(x, y, z, level, false);
    }

    /** Drops the guesses that the server should have confirmed or corrected long ago. */
    private void dropOldGuesses(ClientLevel level, long tick) {
        for (long pos : guesses.keySet().toLongArray()) {
            Guess guess = guesses.get(pos);
            if (guess != null && tick - guess.tick() > GUESS_TICKS) {
                int x = ShipCells.x(pos);
                int y = ShipCells.y(pos);
                int z = ShipCells.z(pos);
                level.setServerVerifiedBlockState(anchor.offset(x, y, z), copy.get(x, y, z), SERVER_FLAGS);
                blockChanged(x, y, z, level, tick);
            }
        }
    }

    /** Fits the box around the server's blocks and the guesses; the plot has room for a block more all around. */
    private void fitBox(ClientLevel level) {
        min = serverMin.clone();
        max = serverMax.clone();
        for (Long2ObjectMap.Entry<Guess> entry : guesses.long2ObjectEntrySet()) {
            if (!entry.getValue().state().isAir()) {
                int[] at = {ShipCells.x(entry.getLongKey()), ShipCells.y(entry.getLongKey()),
                    ShipCells.z(entry.getLongKey())};
                for (int i = 0; i < 3; i++) {
                    min[i] = Math.min(min[i], at[i]);
                    max[i] = Math.max(max[i], at[i]);
                }
            }
        }
        box = new AABB(min[0], min[1], min[2], max[0] + 1, max[1] + 1, max[2] + 1);
        plots.ensure(level, Shipyard.plotAt(anchor.getX(), anchor.getZ()),
                anchor.offset(min[0] - 1, min[1], min[2] - 1), anchor.offset(max[0] + 1, max[1], max[2] + 1));
    }

    /** The copy's sections with the guesses in them, for another thread to read. */
    Long2ObjectMap<BlockState[]> sections() {
        Long2ObjectMap<BlockState[]> sections = copy.sections();
        LongSet guessedIn = new LongOpenHashSet();
        for (Long2ObjectMap.Entry<Guess> entry : guesses.long2ObjectEntrySet()) {
            int x = ShipCells.x(entry.getLongKey());
            int y = ShipCells.y(entry.getLongKey());
            int z = ShipCells.z(entry.getLongKey());
            long key = ShipCells.sectionOf(x, y, z);
            BlockState[] states = sections.get(key);
            if (guessedIn.add(key)) {
                if (states == null) {
                    states = new BlockState[ShipCells.SECTION_BLOCKS];
                    Arrays.fill(states, Blocks.AIR.defaultBlockState());
                } else {
                    states = states.clone();
                }
                sections.put(key, states);
            }
            states[ShipCells.indexIn(x, y, z)] = entry.getValue().state();
        }
        return sections;
    }

    /**
     * Keeps the block entity that the plot has at (x, y, z) of the ship's frame, if any, to draw it; with
     * {@code load}, it first takes the server's data.
     */
    private void refreshBlockEntity(int x, int y, int z, ClientLevel level, boolean load) {
        long key = ShipCells.pack(x, y, z);
        BlockEntity now = level.getBlockEntity(anchor.offset(x, y, z));
        BlockEntity old = blockEntities.get(key);
        if (old != now) {
            blockEntities.remove(key);
            renderStates.remove(old);
            if (now != null) {
                blockEntities.put(key, now);
            }
        }
        CompoundTag tag = load && now != null ? copy.blockEntity(key) : null;
        if (tag != null) {
            try {
                now.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
            } catch (RuntimeException e) {
                WorldEngineMod.LOGGER.warn("Ship {}: could not load the block entity at {} {} {}", id, x, y, z, e);
            }
        }
    }

    /** One client tick: the world's light, and meshing. */
    void tick(ClientLevel level, long tick, ShipMesher.Settings settings, Vector3d camera) {
        if (!guesses.isEmpty()) {
            dropOldGuesses(level, tick);
        }
        sea = holds.size() == 0 || frame == null ? null : HoldView.findSea(holds, frame, level);
        if (!lightSampled || tick % LIGHT_TICKS == 0) {
            sampleLight(level);
        }
        takeMeshes();
        boolean lightKnown = lightSampled || ++unlitTicks > LIGHT_TICKS;
        if (job == null && lightKnown && complete && !failed && track.hasPose()
                && (remeshAll || lightChanged || !dirty.isEmpty())) {
            startJob(level, settings, camera);
        }
    }

    /**
     * The world's sky light just above the ship's box, and its block light around it, as the ship's light outside. Only
     * chunks whose light the client has count (it gets a chunk's light just after the chunk); with none, the last light
     * stays. In orbit, all light of the sky and none of blocks.
     */
    private void sampleLight(ClientLevel level) {
        PoseTrack.Pose pose = track.at(1.0F);
        if (pose == null || min == null) {
            return;
        }
        if (berthed()) { // there is nothing around it, and what is at its plot is the ship itself
            lightSampled = true;
            lightChanged |= skyMax != 15 || outsideBlock != 0;
            skyMax = 15;
            outsideBlock = 0;
            return;
        }
        double[] box = worldBox(pose);
        int sky = -1;
        int block = -1;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i <= 2; i++) {
            for (int k = 0; k <= 2; k++) {
                double x = box[0] + (box[3] - box[0]) * i / 2;
                double z = box[2] + (box[5] - box[2]) * k / 2;
                pos.set(x, box[4] + 1, z);
                if (lit(level, pos)) {
                    sky = Math.max(sky, level.getBrightness(LightLayer.SKY, pos));
                }
                for (int j = 0; j <= 2; j++) {
                    pos.set(x, box[1] + (box[4] - box[1]) * j / 2, z);
                    if (lit(level, pos)) {
                        block = Math.max(block, level.getBrightness(LightLayer.BLOCK, pos));
                    }
                }
            }
        }
        if (sky >= 0) {
            lightSampled = true;
        }
        if (sky >= 0 && sky != skyMax) {
            skyMax = sky;
            lightChanged = true;
        }
        if (block >= 0 && block != outsideBlock) {
            outsideBlock = block;
            lightChanged = true;
        }
    }

    /** Whether the client has the world's light at {@code pos}. */
    private static boolean lit(ClientLevel level, BlockPos pos) {
        int x = SectionPos.blockToSectionCoord(pos.getX());
        int z = SectionPos.blockToSectionCoord(pos.getZ());
        return level.getChunkSource().hasChunk(x, z)
                && level.getLightEngine().lightOnInColumn(SectionPos.getZeroNode(x, z));
    }

    /** The world box (min x, y, z, max x, y, z) of the ship's blocks at {@code pose}. */
    double[] worldBox(PoseTrack.Pose pose) {
        Quaterniond q = new Quaterniond(pose.qx(), pose.qy(), pose.qz(), pose.qw());
        double[] box = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE,
            -Double.MAX_VALUE};
        Vector3d corner = new Vector3d();
        for (int c = 0; c < 8; c++) {
            corner.set((c & 1) == 0 ? min[0] : max[0] + 1, (c & 2) == 0 ? min[1] : max[1] + 1,
                    (c & 4) == 0 ? min[2] : max[2] + 1);
            q.transform(corner).add(pose.x(), pose.y(), pose.z());
            box[0] = Math.min(box[0], corner.x);
            box[1] = Math.min(box[1], corner.y);
            box[2] = Math.min(box[2], corner.z);
            box[3] = Math.max(box[3], corner.x);
            box[4] = Math.max(box[4], corner.y);
            box[5] = Math.max(box[5], corner.z);
        }
        return box;
    }

    /** Where {@code world} is in the ship's frame at {@code pose}. */
    static Vector3d toShip(PoseTrack.Pose pose, Vector3d world) {
        Vector3d local = new Vector3d(world).sub(pose.x(), pose.y(), pose.z());
        return new Quaterniond(pose.qx(), pose.qy(), pose.qz(), pose.qw()).conjugate().transform(local);
    }

    private void startJob(ClientLevel level, ShipMesher.Settings settings, Vector3d camera) {
        PoseTrack.Pose pose = track.at(1.0F);
        Vector3d local = toShip(pose, camera);
        double[] box = worldBox(pose);
        BlockPos tintAt = BlockPos.containing((box[0] + box[3]) / 2, (box[1] + box[4]) / 2, (box[2] + box[5]) / 2);
        int minY = (Math.floorDiv(min[1], 16) - 1) * 16;
        int height = (Math.floorDiv(max[1], 16) + 2) * 16 - minY;
        jobCamera = new Vector3f((float) local.x, (float) local.y, (float) local.z);
        jobWasAll = remeshAll;
        ShipMesher.Input input = new ShipMesher.Input(sections(), new LongOpenHashSet(dirty), remeshAll, skyMax,
                outsideBlock, light, jobCamera, level, tintAt, minY, height, settings);
        dirty.clear();
        remeshAll = false;
        lightChanged = false;
        job = CompletableFuture.supplyAsync(() -> ShipMesher.run(input), Util.backgroundExecutor());
    }

    /** Takes the new meshes, if they are ready: every frame, so that what a player builds shows as soon as it can. */
    void takeMeshes() {
        // Meshes of the ship as it was before it came apart may still come: only the next show it without the pieces.
        boolean last = dirty.isEmpty() && !remeshAll;
        if (parting != null && parting.over()) {
            parting = null;
        }
        if (job == null || !job.isDone() || parting != null && last) {
            return;
        }
        try {
            take(job.join());
        } catch (RuntimeException e) {
            WorldEngineMod.LOGGER.error("Ship {}: meshing failed; it is meshed again when it changes", id, e);
            failed = true;
            remeshAll = true;
        }
        job = null;
    }

    /** Uploads a finished job's meshes, replacing the sections it meshed (all of them, if it meshed all). */
    private void take(ShipMesher.Output output) {
        try (output) {
            if (jobWasAll) {
                meshes.long2ObjectEntrySet().removeIf(entry -> {
                    if (output.sections().containsKey(entry.getLongKey())) {
                        return false;
                    }
                    entry.getValue().close();
                    return true;
                });
            }
            for (Long2ObjectMap.Entry<ShipMesher.Built> entry : output.sections().long2ObjectEntrySet()) {
                ShipSectionMesh old = meshes.remove(entry.getLongKey());
                if (old != null) {
                    old.close();
                }
                ShipSectionMesh mesh = ShipSectionMesh.upload(entry.getLongKey(), entry.getValue(), jobCamera);
                if (mesh != null) {
                    meshes.put(entry.getLongKey(), mesh);
                }
            }
            light = output.light();
        }
    }

    /** Every model, colour and option is to be meshed again with. */
    void remeshAll() {
        remeshAll = true;
        failed = false;
    }

    private void forgetPlot() {
        if (anchor != null) {
            plots.forget(Shipyard.plotAt(anchor.getX(), anchor.getZ()));
        }
    }

    @Override
    public BlockPos anchor() {
        return anchor;
    }

    boolean complete() {
        return complete;
    }

    /** True if the copy is complete but doesn't match the hash the server last gave: it is to be asked for again. */
    boolean wrong() {
        return complete && copy.hash() != serverHash;
    }

    /** How many blocks of the plot aren't the copy's. */
    int guesses() {
        return guesses.size();
    }

    /** The ship's light from the last finished mesh, or null before it. */
    ShipLight light() {
        return light;
    }

    Collection<ShipSectionMesh> meshes() {
        return meshes.values();
    }

    /** True while a meshing job runs or is waiting to start. */
    boolean meshing() {
        return job != null || remeshAll || lightChanged || !dirty.isEmpty();
    }

    Long2ObjectMap<BlockEntity> blockEntities() {
        return blockEntities;
    }

    /** The render state kept for {@code be}, made with {@code create} the first time. */
    BlockEntityRenderState renderState(BlockEntity be, java.util.function.Supplier<BlockEntityRenderState> create) {
        return renderStates.computeIfAbsent(be, b -> create.get());
    }

    @Override
    public void close() {
        closed = true;
        meshes.values().forEach(ShipSectionMesh::close);
        meshes.clear();
        if (job != null) {
            job.thenAccept(ShipMesher.Output::close);
            job = null;
        }
        blockEntities.clear();
        renderStates.clear();
        forgetPlot();
    }
}
