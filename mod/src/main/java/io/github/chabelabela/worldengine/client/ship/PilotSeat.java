package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.ship.fly.PilotKeys;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import io.github.chabelabela.worldengine.ship.ride.ShipJump;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/**
 * This client's player in a Control Seat: how they look around, and their keys.
 *
 * <p>Whoever flies a ship looks around in the ship, not in the world: their head turns, leans and rolls with it, and so
 * does what they see. So while they sit, their yaw and pitch are kept in the ship's frame, and those vanilla has, which
 * are the world's, are worked out from them.
 */
public final class PilotSeat {
    /** Outside the ship, the camera follows its heading with this time constant, in seconds. */
    private static final double FOLLOW = 0.2;
    /** The camera is no farther from the ship than this, in blocks. */
    private static final double FAR = 160;
    private static final float DEGREES = (float) (Math.PI / 180);

    private static KeyMapping rollLeft;
    private static KeyMapping rollRight;
    private static KeyMapping cut;
    private static KeyMapping assist;
    private static KeyMapping rise;
    private static KeyMapping dive;
    private static KeyMapping pushForward;
    private static KeyMapping pushBack;
    private static KeyMapping pushLeft;
    private static KeyMapping pushRight;
    private static KeyMapping gear;
    private static KeyMapping stage;
    private static KeyMapping hold;

    /** The seat the player sits in, once its ship is known here, or null. */
    private static SeatEntity seat;
    private static float yaw;
    private static float pitch;
    /** The seat the server was last told the keys for, and which they were. */
    private static SeatEntity told;
    private static int sent;
    /** Whether the key to get up was down a tick ago. */
    private static boolean gettingUp;
    /** The way the camera outside the ship is turned, in radians about the world's up, as of {@code headingAt}. */
    private static double heading;
    private static long headingAt;
    private static long satAt;
    /** Seconds in which the camera outside gets most of the way to where it should be when the ship is another size. */
    private static final double FITS = 0.3;
    /** What it goes round in ship {@code fitted}, and how far away, as of {@code fitAt}. */
    private static Vec3 middle = Vec3.ZERO;
    private static double distance;
    private static int fitted;
    private static long fitAt;

    /** Where the camera is and how it is turned: {@code rotation} takes the camera's axes to the world's. */
    public record View(Vec3 at, Quaternionf rotation, float distance) {
    }

    private PilotSeat() {
    }

    /** Registers the keys. Call once, from the client initializer. */
    static void register() {
        KeyMapping.Category category = KeyMapping.Category.register(WorldEngineMod.id("flight"));
        rollLeft = key("roll_left", InputConstants.KEY_Z, category);
        rollRight = key("roll_right", InputConstants.KEY_C, category);
        cut = key("cut_throttle", InputConstants.KEY_X, category);
        assist = key("assist", InputConstants.KEY_R, category);
        // One above the other on most keyboards.
        rise = key("rise", InputConstants.KEY_H, category);
        dive = key("dive", InputConstants.KEY_N, category);
        pushForward = key("push_forward", InputConstants.KEY_UP, category);
        pushBack = key("push_back", InputConstants.KEY_DOWN, category);
        pushLeft = key("push_left", InputConstants.KEY_LEFT, category);
        pushRight = key("push_right", InputConstants.KEY_RIGHT, category);
        gear = key("gear", InputConstants.KEY_G, category);
        stage = key("stage", InputConstants.KEY_V, category);
        hold = key("hold", InputConstants.KEY_B, category);
        ClientTickEvents.END_CLIENT_TICK.register(PilotSeat::sendKeys);
        Navigator.register(category);
    }

    private static KeyMapping key(String name, int key, KeyMapping.Category category) {
        return KeyMappingHelper.registerKeyMapping(new KeyMapping("key.worldengine." + name, key, category));
    }

    /** The keys that fly a ship, but for those that move the player. */
    public static List<KeyMapping> keys() {
        return List.of(rollLeft, rollRight, cut, assist, rise, dive, pushForward, pushBack, pushLeft, pushRight, gear,
                stage, hold);
    }

    /** A key, and what it does. */
    record Hint(Component key, Component what) {
        private static Hint of(KeyMapping key) {
            return new Hint(key.getTranslatedKeyMessage(), Component.translatable(key.getName()));
        }
    }

    /**
     * What keys do in {@code ship}, but for how to get up, which vanilla tells: for who has just sat down. That those of
     * jumping and running are the throttle, no setting says.
     */
    static List<Hint> hints(ClientShip ship) {
        ShipParts parts = ship.parts;
        List<Hint> hints = new ArrayList<>();
        if (!parts.thrusters().isEmpty() || !parts.propellers().isEmpty()) {
            Options options = Minecraft.getInstance().options;
            hints.add(new Hint(options.keyJump.getTranslatedKeyMessage(), Component.translatable(
                    "hud.worldengine.hint.more")));
            hints.add(new Hint(options.keySprint.getTranslatedKeyMessage(), Component.translatable(
                    "hud.worldengine.hint.less")));
        }
        List<KeyMapping> keys = new ArrayList<>();
        if (!parts.thrusters().isEmpty()) {
            keys.add(cut);
        }
        if (NavBall.matters(ship)) {
            keys.add(hold);
        }
        if (parts.stages().left() > 0 || !parts.parachutes().isEmpty()) {
            keys.add(stage);
        }
        if (!parts.legs().isEmpty()) {
            keys.add(gear);
        }
        if (!parts.jets().isEmpty()) {
            keys.addAll(List.of(pushForward, pushBack, pushLeft, pushRight));
        }
        if (!parts.jets().isEmpty() || parts.ballastTanks() > 0) {
            keys.addAll(List.of(rise, dive));
        }
        if (!parts.thrusters().isEmpty()) {
            keys.add(Navigator.mapKey());
        }
        keys.forEach(key -> hints.add(Hint.of(key)));
        return hints;
    }

    /** How many seconds ago the player sat down. */
    static double satFor() {
        return (System.nanoTime() - satAt) / 1.0E9;
    }

    /** The seat this client's player flies from, or null. */
    static SeatEntity seat() {
        return seat;
    }

    /** The ship this client's player flies, or null. */
    static ClientShip ship() {
        return seat != null && !seat.isRemoved() && seat.ship() instanceof ClientShip ship && ship.placed() ? ship
                : null;
    }

    // ------------------------------------------------------------------------------------------------ keys

    private static void sendKeys(Minecraft minecraft) {
        HoldRing.tick(minecraft, hold);
        LocalPlayer player = minecraft.player;
        SeatEntity now = player == null ? null : SeatEntity.of(player);
        int pressed = 0;
        while (cut.consumeClick()) {
            pressed |= PilotKeys.CUT;
        }
        while (assist.consumeClick()) {
            pressed ^= PilotKeys.ASSIST;
        }
        while (gear.consumeClick()) {
            pressed ^= PilotKeys.GEAR;
        }
        while (stage.consumeClick()) {
            pressed |= PilotKeys.STAGE;
        }
        boolean getUp = player != null && player.input.keyPresses.shift();
        if (getUp && !gettingUp) {
            // Vanilla's server only looks whether it is down when it ticks, and misses a tap in between.
            pressed |= PilotKeys.GET_UP;
        }
        gettingUp = getUp;
        if (now != told) {
            told = now;
            sent = 0;
        }
        if (now == null) {
            seat = null;
            return;
        }
        Input input = player.input.keyPresses;
        int held = bit(input.forward(), PilotKeys.LEAN_FORWARD) | bit(input.backward(), PilotKeys.LEAN_BACK)
                | bit(input.left(), PilotKeys.TURN_LEFT) | bit(input.right(), PilotKeys.TURN_RIGHT)
                | bit(rollLeft.isDown(), PilotKeys.ROLL_LEFT) | bit(rollRight.isDown(), PilotKeys.ROLL_RIGHT)
                | bit(rise.isDown(), PilotKeys.RISE) | bit(dive.isDown(), PilotKeys.DIVE)
                | bit(pushForward.isDown(), PilotKeys.PUSH_FORWARD) | bit(pushBack.isDown(), PilotKeys.PUSH_BACK)
                | bit(pushLeft.isDown(), PilotKeys.PUSH_LEFT) | bit(pushRight.isDown(), PilotKeys.PUSH_RIGHT)
                | bit(input.jump(), PilotKeys.MORE_THROTTLE) | bit(input.sprint(), PilotKeys.LESS_THROTTLE);
        if ((held != sent || pressed != 0) && ClientPlayNetworking.canSend(ShipPayloads.Pilot.TYPE)) {
            ClientPlayNetworking.send(new ShipPayloads.Pilot(held | pressed));
            sent = held;
        }
    }

    private static int bit(boolean on, int bit) {
        return on ? bit : 0;
    }

    // ------------------------------------------------------------------------------------------------ looking around

    /** {@code entity} has moved with what it sits on ({@code ClientLevelMixin}). */
    public static void afterRide(Entity entity) {
        if (!(entity instanceof LocalPlayer player)) {
            return;
        }
        SeatEntity now = SeatEntity.of(player);
        if (now != seat) {
            seat = null;
            if (now != null && now.ship() instanceof ClientShip ship && ship.known() && ship.placed()) {
                // Whoever sits down looks ahead.
                seat = now;
                yaw = now.facing().toYRot();
                pitch = 0;
                heading = twist(ship.track.at(1));
                headingAt = System.nanoTime();
                satAt = headingAt;
            }
        }
        look(player);
    }

    /** The mouse moved ({@code MouseHandlerMixin}); true if that turned the pilot's head in their ship. */
    public static boolean turn(LocalPlayer player, double x, double y) {
        if (seat == null || SeatEntity.of(player) != seat) {
            return false;
        }
        if (HoldRing.isOpen()) {
            HoldRing.move(x, y);
            return true;
        }
        yaw += (float) x * 0.15F;
        pitch = Mth.clamp(pitch + (float) y * 0.15F, -90, 90);
        look(player);
        return true;
    }

    /** Gives vanilla the player's look in the world, at the start and at the end of the tick. */
    private static void look(LocalPlayer player) {
        ClientShip ship = ship();
        if (ship == null) {
            return;
        }
        Vec3 way = Vec3.directionFromRotation(pitch, yaw);
        Vec3 now = ship.frame().turnToWorld(way);
        Vec3 before = ship.before().turnToWorld(way);
        player.setYRot(yawOf(now, player.getYRot()));
        player.setXRot(pitchOf(now));
        player.yRotO = yawOf(before, player.getYRot());
        player.xRotO = pitchOf(before);
        // The hands follow the head late, but not the ship.
        player.yBob = player.getYRot();
        player.xBob = player.getXRot();
        player.yBobO = player.yRotO;
        player.xBobO = player.xRotO;
    }

    /** The yaw of {@code way} that is nearest to {@code near}, which it is when looking straight up or down. */
    public static float yawOf(Vec3 way, float near) {
        if (way.x * way.x + way.z * way.z < 1.0E-8) {
            return near;
        }
        return near + Mth.wrapDegrees((float) (Mth.atan2(-way.x, way.z) / DEGREES) - near);
    }

    public static float pitchOf(Vec3 way) {
        return (float) (-Math.asin(Mth.clamp(way.y, -1, 1)) / DEGREES);
    }

    /** The pilot's ship jumps: the camera outside it turns with everything else. */
    static void jump(ShipJump jump) {
        heading = -Math.toRadians(jump.turn(new ShipJump.Look((float) -Math.toDegrees(heading), 0)).yaw());
    }

    // ------------------------------------------------------------------------------------------------ the camera

    /**
     * What the pilot {@code entity} sees {@code partialTick} of the way through the tick, their eyes {@code height}
     * above their feet; null if they fly no ship. With {@code outside}, the whole ship is seen, from behind or, with
     * {@code front}, from before it: upright, but turning with its heading.
     */
    public static View view(Entity entity, float partialTick, double height, boolean outside, boolean front) {
        ClientShip ship = entity instanceof LocalPlayer && SeatEntity.of(entity) == seat ? ship() : null;
        Riding riding = Riding.of(entity);
        PoseTrack.Pose pose = ship == null || riding == null || !riding.seated() ? null : ship.track.at(partialTick);
        if (pose == null) {
            return null;
        }
        ShipFrame frame = new ShipFrame(pose.x(), pose.y(), pose.z(), pose.qx(), pose.qy(), pose.qz(), pose.qw());
        if (!outside) {
            Quaternionf rotation = new Quaternionf((float) pose.qx(), (float) pose.qy(), (float) pose.qz(),
                    (float) pose.qw()).mul(turned(yaw, pitch));
            return new View(frame.toWorld(riding.place().add(0, height, 0)), rotation, 0);
        }
        follow(pose);
        Quaternionf rotation = new Quaternionf().rotationY((float) heading)
                .mul(front ? turned(yaw + 180, -pitch) : turned(yaw, pitch));
        fit(ship);
        return new View(frame.toWorld(middle), rotation, (float) distance);
    }

    /**
     * The camera outside goes round the ship's middle, as far away as the ship is large. When that changes, as when a
     * stage is dropped or a parachute opens, it gets there little by little.
     */
    private static void fit(ClientShip ship) {
        AABB box = ship.canopies.with(ship, ship.box());
        double radius = new Vec3(box.getXsize(), box.getYsize(), box.getZsize()).length() / 2;
        double wanted = Math.min(FAR, 3 + 1.8 * radius);
        long now = System.nanoTime();
        double seconds = (now - fitAt) * 1.0e-9;
        double part = ship.id() != fitted || seconds > 0.5 ? 1 : 1 - Math.exp(-seconds / FITS);
        middle = middle.lerp(box.getCenter(), part);
        distance += (wanted - distance) * part;
        fitted = ship.id();
        fitAt = now;
    }

    /** The camera's rotation for a look, as vanilla has it. */
    private static Quaternionf turned(float yaw, float pitch) {
        return new Quaternionf().rotationYXZ((float) Math.PI - yaw * DEGREES, -pitch * DEGREES, 0);
    }

    /** How far {@code pose} is turned about the world's up, in radians. */
    private static double twist(PoseTrack.Pose pose) {
        return 2 * Math.atan2(pose.qy(), pose.qw());
    }

    /** Turns the camera outside towards the ship's heading, which a ship on its back doesn't have. */
    private static void follow(PoseTrack.Pose pose) {
        long now = System.nanoTime();
        double seconds = (now - headingAt) / 1.0E9;
        headingAt = now;
        if (pose.qy() * pose.qy() + pose.qw() * pose.qw() > 0.05) {
            double off = Math.IEEEremainder(twist(pose) - heading, 2 * Math.PI);
            heading += off * (1 - Math.exp(-seconds / FOLLOW));
        }
    }
}
