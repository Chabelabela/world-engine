package io.github.chabelabela.worldengine.ship.fly;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** What a pilot's hands do: the keys held, and the buttons just pressed. One bit each. */
public record PilotKeys(int bits) {
    public static final int LEAN_FORWARD = 1;
    public static final int LEAN_BACK = 1 << 1;
    public static final int TURN_LEFT = 1 << 2;
    public static final int TURN_RIGHT = 1 << 3;
    public static final int ROLL_LEFT = 1 << 4;
    public static final int ROLL_RIGHT = 1 << 5;
    public static final int MORE_THROTTLE = 1 << 6;
    public static final int LESS_THROTTLE = 1 << 7;
    /** Pressed: the throttle goes to zero at once. */
    public static final int CUT = 1 << 8;
    /** Pressed: assist goes on or off. */
    public static final int ASSIST = 1 << 9;
    /** Pressed: the pilot gets up. */
    public static final int GET_UP = 1 << 10;
    /** The pumps empty the ballast tanks. */
    public static final int RISE = 1 << 11;
    /** The pumps fill the ballast tanks. */
    public static final int DIVE = 1 << 12;
    /** Gas jets push the ship along, and up and down with {@link #RISE} and {@link #DIVE}. */
    public static final int PUSH_FORWARD = 1 << 13;
    public static final int PUSH_BACK = 1 << 14;
    public static final int PUSH_LEFT = 1 << 15;
    public static final int PUSH_RIGHT = 1 << 16;
    /** Pressed: the legs fold out, or in if they are out. */
    public static final int GEAR = 1 << 17;
    /** Pressed: the decouplers whose turn it is are fired. */
    public static final int STAGE = 1 << 18;
    /** The keys that are held rather than pressed. */
    public static final int HELD = CUT - 1 | RISE | DIVE | PUSH_FORWARD | PUSH_BACK | PUSH_LEFT | PUSH_RIGHT;

    public static final PilotKeys NONE = new PilotKeys(0);

    private static int between(int bits, int more, int less) {
        return ((bits & more) != 0 ? 1 : 0) - ((bits & less) != 0 ? 1 : 0);
    }

    /** 1 while the throttle goes up, -1 while it goes down. */
    public int lever() {
        // Up wins, so that a sprint key set to toggle can't keep the throttle down.
        return (bits & MORE_THROTTLE) != 0 ? 1 : (bits & LESS_THROTTLE) != 0 ? -1 : 0;
    }

    /** 1 while the ballast tanks are filled, -1 while they are emptied. */
    public int tanks() {
        return between(bits, DIVE, RISE);
    }

    /** 1 while the pilot turns left, -1 while they turn right. */
    public int turn() {
        return between(bits, TURN_LEFT, TURN_RIGHT);
    }

    /** 1 while the pilot lifts the ship's nose, -1 while they lower it. */
    public int lean() {
        return between(bits, LEAN_BACK, LEAN_FORWARD);
    }

    /**
     * How hard a pilot whose seat faces {@code facing} turns the ship about each of its axes, -1 to 1: leaning is about
     * the axis to their right, turning about the ship's up, rolling about the way they face.
     */
    public Vec3 command(Direction facing) {
        Vec3 forward = new Vec3(facing.getStepX(), facing.getStepY(), facing.getStepZ());
        Vec3 up = new Vec3(0, 1, 0);
        Vec3 right = forward.cross(up);
        return right.scale(lean())
                .add(up.scale(turn()))
                .add(forward.scale(between(bits, ROLL_RIGHT, ROLL_LEFT)));
    }

    /** Which way gas jets push the ship of a pilot whose seat faces {@code facing}, along each of its axes, -1 to 1. */
    public Vec3 push(Direction facing) {
        Vec3 forward = new Vec3(facing.getStepX(), facing.getStepY(), facing.getStepZ());
        Vec3 up = new Vec3(0, 1, 0);
        return forward.scale(between(bits, PUSH_FORWARD, PUSH_BACK))
                .add(forward.cross(up).scale(between(bits, PUSH_RIGHT, PUSH_LEFT)))
                .add(up.scale(between(bits, RISE, DIVE)));
    }
}
