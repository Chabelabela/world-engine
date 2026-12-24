package io.github.chabelabela.worldengine.ship.sync;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.level.Globe;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.SpaceClock;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.ship.ride.Pull;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;

/** What the server tells clients of space (M3c): where ships in orbit are, and what the planets look like from there. */
public final class SpacePayloads {
    private SpacePayloads() {
    }

    /** Registers the payloads with Fabric. Call once, from the mod initializer. */
    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(Orbit.TYPE, Orbit.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Planet.TYPE, Planet.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Warp.TYPE, Warp.CODEC);
    }

    /**
     * Where the centre of mass of {@code ship}, in orbit about {@code body}, was in space at {@code clock}, and how it
     * moved: a client works out by itself where a coasting ship is later ({@link #after}), however fast time goes.
     * {@code warp} is how many times as fast as usual that is, {@code centre} where in the ship its centre of mass is,
     * and {@code pull} what pulls on those aboard.
     */
    public record Orbit(int ship, int body, SpaceClock clock, double warp, ShipMotion motion, Vec3 centre, Pull pull)
            implements CustomPacketPayload {
        public static final Type<Orbit> TYPE = new Type<>(WorldEngineMod.id("ship_orbit"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Orbit> CODEC = CustomPacketPayload.codec(
                Orbit::write, Orbit::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(ship);
            buf.writeByte(body);
            buf.writeDouble(clock.ships());
            buf.writeDouble(clock.planets());
            buf.writeFloat((float) clock.pace());
            buf.writeFloat((float) warp);
            buf.writeDouble(motion.x());
            buf.writeDouble(motion.y());
            buf.writeDouble(motion.z());
            buf.writeLong(PoseCodec.pack(motion.qx(), motion.qy(), motion.qz(), motion.qw()));
            buf.writeDouble(motion.vx());
            buf.writeDouble(motion.vy());
            buf.writeDouble(motion.vz());
            buf.writeFloat((float) motion.wx());
            buf.writeFloat((float) motion.wy());
            buf.writeFloat((float) motion.wz());
            write(buf, centre);
            buf.writeBoolean(pull.gravity());
            write(buf, pull.aft());
        }

        private static void write(RegistryFriendlyByteBuf buf, Vec3 v) {
            buf.writeFloat((float) v.x);
            buf.writeFloat((float) v.y);
            buf.writeFloat((float) v.z);
        }

        private static Orbit read(RegistryFriendlyByteBuf buf) {
            int ship = buf.readVarInt();
            int body = buf.readByte();
            SpaceClock clock = new SpaceClock(buf.readDouble(), buf.readDouble(), buf.readFloat());
            double warp = buf.readFloat();
            double x = buf.readDouble();
            double y = buf.readDouble();
            double z = buf.readDouble();
            double[] q = PoseCodec.unpack(buf.readLong());
            ShipMotion motion = new ShipMotion(x, y, z, q[0], q[1], q[2], q[3], buf.readDouble(), buf.readDouble(),
                    buf.readDouble(), buf.readFloat(), buf.readFloat(), buf.readFloat());
            return new Orbit(ship, body, clock, warp, motion, readVec(buf), new Pull(buf.readBoolean(), readVec(buf)));
        }

        private static Vec3 readVec(RegistryFriendlyByteBuf buf) {
            return new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat());
        }

        /**
         * How the ship moves {@code seconds} of its clock later if nothing pushes it: along its orbit, and turning on as
         * it did, except while time is warped, when no ship turns.
         */
        public ShipMotion after(NativeOrbits orbits, double seconds) {
            ShipMotion m = motion;
            SpaceState there = orbits.propagate(body, new SpaceState(m.x(), m.y(), m.z(), m.vx(), m.vy(), m.vz()),
                    seconds);
            Quaterniond turned = new Quaterniond(m.qx(), m.qy(), m.qz(), m.qw());
            double rate = Math.sqrt(m.wx() * m.wx() + m.wy() * m.wy() + m.wz() * m.wz());
            if (warp == 1 && rate > 1.0e-9) {
                turned.premul(new Quaterniond().rotationAxis(rate * seconds, m.wx() / rate, m.wy() / rate,
                        m.wz() / rate));
            }
            return new ShipMotion(there.x(), there.y(), there.z(), turned.x, turned.y, turned.z, turned.w, there.vx(),
                    there.vy(), there.vz(), m.wx(), m.wy(), m.wz());
        }

        @Override
        public Type<Orbit> type() {
            return TYPE;
        }
    }

    /** The pilot who sends this would like time in orbit to go {@code times} as fast as on the ground (M3d). */
    public record Warp(float times) implements CustomPacketPayload {
        public static final Type<Warp> TYPE = new Type<>(WorldEngineMod.id("warp"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Warp> CODEC = CustomPacketPayload.codec(
                (payload, buf) -> buf.writeFloat(payload.times), buf -> new Warp(buf.readFloat()));

        @Override
        public Type<Warp> type() {
            return TYPE;
        }
    }

    /** What planet {@code body} looks like from far away. */
    public record Planet(int body, Globe globe) implements CustomPacketPayload {
        public static final Type<Planet> TYPE = new Type<>(WorldEngineMod.id("planet"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Planet> CODEC = CustomPacketPayload.codec(
                Planet::write, Planet::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeByte(body);
            buf.writeVarInt(globe.across());
            buf.writeByteArray(globe.colors());
        }

        private static Planet read(RegistryFriendlyByteBuf buf) {
            return new Planet(buf.readByte(), new Globe(buf.readVarInt(),
                    buf.readByteArray(6 * Globe.MOST_ACROSS * Globe.MOST_ACROSS)));
        }

        @Override
        public Type<Planet> type() {
            return TYPE;
        }
    }
}
