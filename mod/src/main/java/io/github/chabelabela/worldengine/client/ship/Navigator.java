package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.client.space.MapScreen;
import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.nativebridge.Body;
import io.github.chabelabela.worldengine.nativebridge.InSpace;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.OverGround;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.planet.SeamBand;
import io.github.chabelabela.worldengine.ship.Shipyard;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.nav.Course;
import io.github.chabelabela.worldengine.ship.nav.Warps;
import io.github.chabelabela.worldengine.ship.nav.Ways;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.sync.SpacePayloads;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.util.Mth;
import net.minecraft.world.clock.ClockInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Where in space this client's player is, where their ship goes, and what they do about it (M3d): the numbers behind the
 * flight panel, the marks and the map, the key that opens the map, and those that warp time.
 */
public final class Navigator {
    /** For this many ticks after a wish for a warp, the next one goes on from it rather than from how fast time goes. */
    private static final int WISHED_TICKS = 20;

    /**
     * Where the player's ship is, or they themselves if they are aboard none: {@code state} about the centre of
     * {@code body}, along axes that don't turn, into which {@code turn} turns the ship's axes. {@code orbiting}: the ship
     * is in orbit, and time goes {@code warp} times as fast there. {@code flying}: the player sits in its control seat.
     */
    public record Fix(int body, SpaceState state, SpaceClock clock, Quaterniond turn, boolean aboard, boolean orbiting,
            boolean flying, double warp) {
        /** Metres above the body's datum. */
        public double altitude() {
            return state.distance() - about().radius();
        }

        /** How fast it gets away from the body, in m/s. */
        public double climb() {
            return (state.x() * state.vx() + state.y() * state.vy() + state.z() * state.vz()) / state.distance();
        }

        public Body about() {
            return WorldEngineMod.core().orbits().body(body);
        }

        public Vector3d place() {
            return new Vector3d(state.x(), state.y(), state.z());
        }

        public Vector3d velocity() {
            return new Vector3d(state.vx(), state.vy(), state.vz());
        }
    }

    private static KeyMapping map;
    private static KeyMapping faster;
    private static KeyMapping slower;
    private static long ticks;
    private static Course course;
    private static long courseAt = -1;
    private static double wished = 1;
    private static long wishedAt = -WISHED_TICKS;

    private Navigator() {
    }

    /** Registers the keys. Call once, from the client initializer. */
    static void register(KeyMapping.Category category) {
        map = key("map", InputConstants.KEY_M, category);
        slower = key("warp_down", InputConstants.KEY_COMMA, category);
        faster = key("warp_up", InputConstants.KEY_PERIOD, category);
        ClientTickEvents.END_CLIENT_TICK.register(Navigator::tick);
    }

    private static KeyMapping key(String name, int key, KeyMapping.Category category) {
        return KeyMappingHelper.registerKeyMapping(new KeyMapping("key.worldengine." + name, key, category));
    }

    public static KeyMapping mapKey() {
        return map;
    }

    public static KeyMapping slowerKey() {
        return slower;
    }

    public static KeyMapping fasterKey() {
        return faster;
    }

    private static void tick(Minecraft minecraft) {
        ticks++;
        PlannedBurn.tick(minecraft);
        int steps = 0;
        while (faster.consumeClick()) {
            steps++;
        }
        while (slower.consumeClick()) {
            steps--;
        }
        if (steps != 0) {
            warp(steps);
        }
        boolean open = false;
        while (map.consumeClick()) {
            open = true;
        }
        if (open && minecraft.gui.screen() == null && fix(1) != null) {
            minecraft.gui.setScreen(new MapScreen());
        }
    }

    // ------------------------------------------------------------------------------------------------ where

    /** The ship the player is aboard, or null. */
    private static ClientShip ship(LocalPlayer player) {
        ClientShip ship = PilotSeat.ship();
        if (ship == null) {
            ship = ClientShips.get(Riding.ship(player));
        }
        if (ship == null && player.getX() >= Shipyard.ORIGIN_X
                && Plots.at(player.level(), player.getX(), player.getZ()) instanceof ClientShip here) {
            ship = here;
        }
        return ship != null && ship.placed() && ship.box() != null ? ship : null;
    }

    /** The ship the player is aboard, or null. */
    static ClientShip aboard() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player == null ? null : ship(player);
    }

    /** Where the player is, {@code partialTick} of the way through the tick, or null if they are nowhere in space. */
    public static Fix fix(float partialTick) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        ClientLevel level = minecraft.level;
        if (player == null || WorldEngineMod.core() == null || !UniverseTime.isUniverse(level)) {
            return null;
        }
        ClientShip ship = ship(player);
        boolean flying = ship != null && ship == PilotSeat.ship();
        if (ship != null && ship.berthed()) {
            OrbitTrack orbit = ship.orbit();
            if (orbit == null) {
                return null;
            }
            SpaceClock clock = orbit.clock(partialTick);
            ShipMotion m = orbit.motion(clock.ships());
            return new Fix(orbit.told().body(), new SpaceState(m.x(), m.y(), m.z(), m.vx(), m.vy(), m.vz()), clock,
                    new Quaterniond(m.qx(), m.qy(), m.qz(), m.qw()), true, true, flying, orbit.told().warp());
        }
        Vec3 at = ship == null ? player.getPosition(partialTick) : ship.frame().toWorld(ship.box().getCenter());
        Vec3 velocity = ship == null ? Vec3.ZERO : ship.velocityNow();
        int x = Mth.floor(at.x);
        int z = Mth.floor(at.z);
        PlanetHit hit = Planets.at(x, z);
        SeamBand band = hit == null ? PlanetTerrain.bands().at(x, z) : null;
        if (hit == null && band == null) {
            return null;
        }
        PlanetSpec planet = hit != null ? hit.planet() : band.planet();
        PlanetFace face = hit != null ? hit.cell().face() : band.face();
        ClockInstance day = level.dimensionType().defaultClock().map(level.clockManager()::getInstance).orElse(null);
        double seconds = day == null ? 0 : (day.totalTicks() + (double) day.partialTick()
                + (day.isPaused() ? 0 : partialTick * day.rate())) / 20;
        SpaceClock clock = new SpaceClock(0, seconds, day == null || day.isPaused() || day.rate() == 0 ? 0 : 1);
        int body = Planets.ALL.indexOf(planet);
        InSpace there = WorldEngineMod.core().orbits().toSpace(body, new OverGround(face.id(),
                at.x - planet.layout().faceOriginX(face), at.y - LevelShape.SEA_LEVEL,
                at.z - planet.layout().faceOriginZ(face), velocity.x, velocity.y, velocity.z), clock);
        Quaterniond turn = new Quaterniond(there.qx(), there.qy(), there.qz(), there.qw());
        if (ship != null) {
            turn.mul(turnOf(ship, 1));
        }
        return new Fix(body, there.state(), clock, turn, ship != null, false, flying, 1);
    }

    /**
     * The directions to steer {@code ship} by, which is at {@code fix}. The way it moves is over the ground and through
     * the air, which turn with the planet, and in orbit above the air the one in space: as the core has it for ships that
     * hold a direction.
     */
    static Ways ways(Fix fix, ClientShip ship, float partialTick) {
        Vector3d velocity = fix.velocity();
        if (!fix.orbiting()) {
            Vec3 over = ship.velocity();
            velocity = new Vector3d(over.x, over.y, over.z);
            turnOf(ship, partialTick).transformInverse(velocity);
            fix.turn().transform(velocity);
        } else if (Planets.ALL.get(fix.body()).airAt(fix.altitude()) > 0) {
            velocity.sub(Ways.ground(fix.about(), fix.place(), fix.clock()));
        }
        return Ways.of(fix.place(), velocity);
    }

    /** How {@code ship} is turned in the level. */
    static Quaterniond turnOf(ClientShip ship, float partialTick) {
        PoseTrack.Pose pose = ship.track.at(partialTick);
        return new Quaterniond(pose.qx(), pose.qy(), pose.qz(), pose.qw());
    }

    /** How {@code ship}, which the player flies, and which is at {@code fix}, is turned towards all that. */
    static BallView ball(Fix fix, ClientShip ship, float partialTick) {
        SeatEntity seat = PilotSeat.seat();
        Vec3i ahead = (seat == null ? Direction.NORTH : seat.facing()).getUnitVec3i();
        return BallView.of(ways(fix, ship, partialTick), fix.turn(), ship.nose(),
                new Vector3d(ahead.getX(), ahead.getY(), ahead.getZ()));
    }

    /**
     * Where the player's ship goes if nobody touches its engines any more, as of this tick; null if they are aboard none,
     * or it lies on the ground.
     */
    public static Course course() {
        if (courseAt != ticks) {
            courseAt = ticks;
            course = null;
            Fix fix = fix(1);
            if (fix != null && fix.aboard()) {
                NativeOrbits orbits = WorldEngineMod.core().orbits();
                Course found = Course.of(orbits, fix.body(), fix.state(), fix.clock());
                // One that lies somewhere, or is carried by the sea, isn't on its way anywhere.
                boolean flies = fix.orbiting() || found.apoapsis() == null
                        || found.path().apoapsis() - fix.state().distance() > 5 || Math.abs(fix.climb()) > 5;
                course = flies ? found : null;
            }
        }
        return course;
    }

    // ------------------------------------------------------------------------------------------------ time

    /** The player would like time to go faster by {@code steps} steps, or slower. */
    public static void warp(int steps) {
        Fix fix = fix(1);
        if (fix == null) {
            return;
        }
        double from = ticks - wishedAt < WISHED_TICKS ? wished : fix.warp();
        wish(Warps.step(from, steps));
    }

    /** The player would like time to go {@code times} as fast; that counts only while they fly a ship in orbit. */
    public static void wish(double times) {
        Fix fix = fix(1);
        if (fix != null && fix.flying() && fix.orbiting() && ClientPlayNetworking.canSend(SpacePayloads.Warp.TYPE)) {
            wished = times;
            wishedAt = ticks;
            ClientPlayNetworking.send(new SpacePayloads.Warp((float) times));
        }
    }
}
