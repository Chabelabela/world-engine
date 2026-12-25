package io.github.chabelabela.worldengine.far;

import io.github.chabelabela.worldengine.WorldEngineMod;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** How clients get the far terrain (M4): they ask for tiles, the server sends them, and tells when some have changed. */
public final class FarPayloads {
    /** The most tiles one payload names. */
    public static final int MOST_KEYS = 256;

    private FarPayloads() {
    }

    /** Registers the payloads with Fabric. Call once, from the mod initializer. */
    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Ask.TYPE, Ask.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Tile.TYPE, Tile.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Changed.TYPE, Changed.CODEC);
    }

    private static void writeKeys(FriendlyByteBuf buf, long[] keys) {
        buf.writeVarInt(keys.length);
        for (long key : keys) {
            buf.writeLong(key);
        }
    }

    private static long[] readKeys(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MOST_KEYS) {
            throw new IllegalArgumentException(count + " tiles in one payload");
        }
        long[] keys = new long[count];
        for (int i = 0; i < count; i++) {
            keys[i] = buf.readLong();
        }
        return keys;
    }

    /** The client would like these tiles ({@link TileKey#pack}), the most important first. */
    public record Ask(long[] keys) implements CustomPacketPayload {
        public static final Type<Ask> TYPE = new Type<>(WorldEngineMod.id("ask_tiles"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Ask> CODEC = CustomPacketPayload.codec(
                (payload, buf) -> writeKeys(buf, payload.keys), buf -> new Ask(readKeys(buf)));

        @Override
        public Type<Ask> type() {
            return TYPE;
        }
    }

    /** A tile the client asked for, or that has changed since. */
    public record Tile(long key, FarTile tile) implements CustomPacketPayload {
        public static final Type<Tile> TYPE = new Type<>(WorldEngineMod.id("tile"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Tile> CODEC = CustomPacketPayload.codec(
                (payload, buf) -> {
                    buf.writeLong(payload.key);
                    FarTile.CODEC.encode(buf, payload.tile);
                }, buf -> new Tile(buf.readLong(), FarTile.CODEC.decode(buf)));

        @Override
        public Type<Tile> type() {
            return TYPE;
        }
    }

    /** These tiles aren't what they were: a client that still wants them asks again. */
    public record Changed(long[] keys) implements CustomPacketPayload {
        public static final Type<Changed> TYPE = new Type<>(WorldEngineMod.id("tiles_changed"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Changed> CODEC = CustomPacketPayload.codec(
                (payload, buf) -> writeKeys(buf, payload.keys), buf -> new Changed(readKeys(buf)));

        @Override
        public Type<Changed> type() {
            return TYPE;
        }
    }
}
