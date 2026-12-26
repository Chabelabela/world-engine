package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.nativebridge.Heading;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.nav.Burn;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.joml.Vector3d;

/**
 * The burn that this client's player has planned on the map (M5f), and what is left of it to do. The player burns; if
 * their ship holds {@link Heading#FIXED}, it follows where that is.
 */
public final class PlannedBurn {
    public static final int COLOUR = 0xFFFF7AC6;
    /** Done to so many m/s, it is done. */
    private static final double DONE = 0.3;
    /** With less than this to do, in m/s, its direction is what it was: it turns quickly towards the end. */
    private static final double LITTLE = 1.5;
    /** The server is told of a new direction once it is so much off, in radians, and not more often than so many ticks. */
    private static final double TURNED = 0.004;
    private static final int TELL_TICKS = 4;

    /**
     * What there is to do: to which direction, a unit vector along axes that don't turn, or null as long as it changes
     * nothing; how much of it is {@code left}, in m/s; how many {@code seconds} that takes with the engines the ship has
     * now; and in how many it {@code begins}, so that half of it is done at the time it is planned for.
     */
    record State(Vector3d way, double left, double seconds, double begins) {
    }

    private static Burn burn;
    private static int ship;
    private static State state;
    private static Vector3d told;
    private static int since;

    private PlannedBurn() {
    }

    public static Burn burn() {
        return burn;
    }

    static State state() {
        return state;
    }

    /** Where to burn to, or null if nothing is planned. */
    static Vector3d way() {
        return state == null ? null : state.way;
    }

    /** What is planned from now on is {@code plan}, for the ship the player is aboard. */
    public static void plan(Burn plan) {
        ClientShip aboard = Navigator.aboard();
        if (aboard != null) {
            burn = plan;
            ship = aboard.id();
            state = null;
            tick(Minecraft.getInstance());
        }
    }

    /** Nothing is planned any more. A ship that holds the direction of a burn just stays as it is turned. */
    public static void clear() {
        ClientShip aboard = PilotSeat.ship();
        if (burn != null && aboard != null && aboard.id() == ship && aboard.heldTo() == Heading.FIXED) {
            HoldRing.choose(Heading.NONE);
        }
        burn = null;
        state = null;
        told = null;
    }

    static void tick(Minecraft minecraft) {
        if (burn == null) {
            return;
        }
        Navigator.Fix fix = Navigator.fix(1);
        ClientShip aboard = Navigator.aboard();
        if (fix == null || aboard == null || aboard.id() != ship || fix.body() != burn.body()) {
            clear();
            return;
        }
        NativeOrbits orbits = WorldEngineMod.core().orbits();
        Vector3d change = burn.change();
        double all = change.length();
        Vector3d left = burn.left(orbits, fix.state(), fix.clock());
        double much = left.length();
        boolean begun = much < 0.9 * all;
        if (begun && (left.dot(change) <= 0 || much < Math.min(DONE, all / 10))) {
            clear();
            minecraft.gui.hud.setOverlayMessage(Component.translatable("hud.worldengine.burn.done"), false);
            return;
        }
        Vector3d way = all == 0 ? null : much > LITTLE || state == null || state.way == null ? left.normalize()
                : state.way;
        double push = 0;
        double flow = 0;
        for (ShipParts.Thruster thruster : aboard.parts.lit()) {
            push += thruster.engine().push;
            flow += thruster.engine().flow();
        }
        double seconds = Burn.seconds(much, aboard.mass(), push, flow);
        double until = burn.at() - fix.clock().ships();
        state = new State(way, much, seconds, seconds < Double.POSITIVE_INFINITY ? until - seconds / 2 : until);
        since++;
        if (aboard.heldTo() == Heading.FIXED && fix.flying() && way != null && since >= TELL_TICKS
                && (told == null || told.angle(way) > TURNED)) {
            HoldRing.choose(Heading.FIXED);
        }
    }

    /** The server is told to hold the ship to {@link #way}. */
    static void tell() {
        told = way();
        since = 0;
    }
}
