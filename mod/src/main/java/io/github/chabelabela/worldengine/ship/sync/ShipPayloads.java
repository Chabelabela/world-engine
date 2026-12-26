package io.github.chabelabela.worldengine.ship.sync;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.content.ParachuteBlock;
import io.github.chabelabela.worldengine.nativebridge.Afloat;
import io.github.chabelabela.worldengine.nativebridge.Heading;
import io.github.chabelabela.worldengine.nativebridge.ShipAir;
import io.github.chabelabela.worldengine.nativebridge.ShipHolds;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.SkinHeat;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.fly.Helm;
import io.github.chabelabela.worldengine.ship.fly.Hold;
import io.github.chabelabela.worldengine.ship.fly.StagePlan;
import io.github.chabelabela.worldengine.ship.ride.SeamJump;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.util.Mth;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * What the server tells clients about ships (ADR 0001, option B), and what they tell it. A player who comes within
 * sight of a ship gets {@link Start} and its blocks in {@link Sections} parts; then {@link Edits} as its blocks change,
 * {@link Poses} while it moves, {@link Riders} as those aboard move about in it, {@link Holds} and {@link Levels} for
 * the water in its hull, and {@link Forget} when it leaves their sight. A client whose copy's {@link ShipHash} doesn't match asks for it again with {@link Resync}.
 *
 * <p>A client tells where its own player is aboard a ship with {@link Aboard}; the server puts a player somewhere
 * aboard with {@link PlaceAboard}.
 */
public final class ShipPayloads {
    private ShipPayloads() {
    }

    /** Registers the payloads with Fabric. Call once, from the mod initializer. */
    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(Start.TYPE, Start.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Sections.TYPE, Sections.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Edits.TYPE, Edits.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Poses.TYPE, Poses.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Forget.TYPE, Forget.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Riders.TYPE, Riders.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PlaceAboard.TYPE, PlaceAboard.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Controls.TYPE, Controls.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Slipstream.TYPE, Slipstream.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Gauges.TYPE, Gauges.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Jump.TYPE, Jump.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Handoff.TYPE, Handoff.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Parted.TYPE, Parted.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Holds.TYPE, Holds.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Levels.TYPE, Levels.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Jumped.TYPE, Jumped.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Resync.TYPE, Resync.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Pilot.TYPE, Pilot.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(HoldNow.TYPE, HoldNow.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Aboard.TYPE, Aboard.CODEC);
    }

    /**
     * A ship's blocks follow in {@code sections} sections, which make up {@code hash}. {@code anchor} is the plot block
     * that is its (0, 0, 0); {@code min} and {@code max} bound its blocks in its frame.
     */
    public record Start(int id, BlockPos anchor, int[] min, int[] max, int sections, long hash)
            implements CustomPacketPayload {
        public static final Type<Start> TYPE = new Type<>(WorldEngineMod.id("ship_start"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Start> CODEC = CustomPacketPayload.codec(
                Start::write, Start::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(id);
            buf.writeBlockPos(anchor);
            for (int i = 0; i < 3; i++) {
                buf.writeVarInt(min[i]);
                buf.writeVarInt(max[i]);
            }
            buf.writeVarInt(sections);
            buf.writeLong(hash);
        }

        private static Start read(RegistryFriendlyByteBuf buf) {
            int id = buf.readVarInt();
            BlockPos anchor = buf.readBlockPos();
            int[] min = new int[3];
            int[] max = new int[3];
            for (int i = 0; i < 3; i++) {
                min[i] = buf.readVarInt();
                max[i] = buf.readVarInt();
            }
            return new Start(id, anchor, min, max, buf.readVarInt(), buf.readLong());
        }

        @Override
        public Type<Start> type() {
            return TYPE;
        }
    }

    /** One section of a ship: its blocks, and its block entities by index in the section. */
    public record Section(long key, BlockState[] states, List<BlockEntityTag> blockEntities) {
        /** Palette of state ids, then each block's palette index packed as a chunk section packs them. */
        void write(RegistryFriendlyByteBuf buf) {
            buf.writeLong(key);
            Int2IntOpenHashMap index = new Int2IntOpenHashMap();
            IntArrayList palette = new IntArrayList();
            int[] ids = new int[ShipCells.SECTION_BLOCKS];
            for (int i = 0; i < ids.length; i++) {
                int id = Block.getId(states[i]);
                ids[i] = id;
                if (!index.containsKey(id)) {
                    index.put(id, palette.size());
                    palette.add(id);
                }
            }
            buf.writeVarIntArray(palette.toIntArray());
            if (palette.size() > 1) {
                int bits = Mth.ceillog2(palette.size());
                SimpleBitStorage packed = new SimpleBitStorage(bits, ids.length);
                for (int i = 0; i < ids.length; i++) {
                    packed.set(i, index.get(ids[i]));
                }
                buf.writeLongArray(packed.getRaw());
            }
            buf.writeVarInt(blockEntities.size());
            for (BlockEntityTag be : blockEntities) {
                buf.writeShort(be.index());
                ByteBufCodecs.TRUSTED_COMPOUND_TAG.encode(buf, be.tag());
            }
        }

        static Section read(RegistryFriendlyByteBuf buf) {
            long key = buf.readLong();
            int[] palette = buf.readVarIntArray(ShipCells.SECTION_BLOCKS);
            if (palette.length == 0) {
                throw new IllegalArgumentException("A ship section with an empty palette");
            }
            BlockState[] states = new BlockState[ShipCells.SECTION_BLOCKS];
            if (palette.length == 1) {
                java.util.Arrays.fill(states, Block.stateById(palette[0]));
            } else {
                int bits = Mth.ceillog2(palette.length);
                SimpleBitStorage packed = new SimpleBitStorage(bits, ShipCells.SECTION_BLOCKS, buf.readLongArray());
                BlockState[] byIndex = new BlockState[palette.length];
                for (int i = 0; i < palette.length; i++) {
                    byIndex[i] = Block.stateById(palette[i]);
                }
                for (int i = 0; i < states.length; i++) {
                    int p = packed.get(i);
                    if (p >= byIndex.length) {
                        throw new IllegalArgumentException("A ship section's block points past its palette");
                    }
                    states[i] = byIndex[p];
                }
            }
            int count = buf.readVarInt();
            if (count < 0 || count > buf.readableBytes() / 3) {
                throw new IllegalArgumentException("Too many block entities in a ship section: " + count);
            }
            List<BlockEntityTag> blockEntities = new ArrayList<>(Math.min(count, ShipCells.SECTION_BLOCKS));
            for (int i = 0; i < count; i++) {
                int index = buf.readShort() & (ShipCells.SECTION_BLOCKS - 1);
                blockEntities.add(new BlockEntityTag(index, ByteBufCodecs.TRUSTED_COMPOUND_TAG.decode(buf)));
            }
            return new Section(key, states, blockEntities);
        }

        /**
         * About how many bytes {@link #write} takes, to split a ship's sections into parts: its key, its palette of
         * distinct states (up to 3 bytes each), the packed indices if there is more than one state, and a block
         * entity count, with 1 KiB assumed for each block entity.
         */
        int estimatedSize() {
            IntOpenHashSet distinct = new IntOpenHashSet();
            for (BlockState state : states) {
                distinct.add(Block.getId(state));
            }
            int palette = distinct.size();
            int size = 8 + 5 + 3 * palette + 5 + 1024 * blockEntities.size();
            if (palette > 1) {
                int perLong = 64 / Mth.ceillog2(palette);
                int longs = (ShipCells.SECTION_BLOCKS + perLong - 1) / perLong;
                size += 8 * longs + 5;
            }
            return size;
        }
    }

    /** A block entity's client update tag, at {@code index} in its section. */
    public record BlockEntityTag(int index, CompoundTag tag) {
    }

    /** Some of the sections a {@link Start} announced. */
    public record Sections(int id, List<Section> sections) implements CustomPacketPayload {
        public static final Type<Sections> TYPE = new Type<>(WorldEngineMod.id("ship_sections"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Sections> CODEC = CustomPacketPayload.codec(
                Sections::write, Sections::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(id);
            buf.writeVarInt(sections.size());
            for (Section section : sections) {
                section.write(buf);
            }
        }

        private static Sections read(RegistryFriendlyByteBuf buf) {
            int id = buf.readVarInt();
            int count = buf.readVarInt();
            if (count < 0 || count > buf.readableBytes() / 11) {
                throw new IllegalArgumentException("Too many ship sections: " + count);
            }
            List<Section> sections = new ArrayList<>(Math.min(count, 4096));
            for (int i = 0; i < count; i++) {
                sections.add(Section.read(buf));
            }
            return new Sections(id, sections);
        }

        @Override
        public Type<Sections> type() {
            return TYPE;
        }
    }

    /**
     * Blocks of a ship that changed, by {@link ShipCells}-packed position in its frame, with their new state and, for
     * those with a block entity, its update tag (null for none); then the copy's hash after them. The ship's blocks now
     * fill the box from {@code min} to {@code max}.
     */
    public record Edits(int id, int[] min, int[] max, long[] positions, BlockState[] states, CompoundTag[] tags,
            long hash) implements CustomPacketPayload {
        public static final Type<Edits> TYPE = new Type<>(WorldEngineMod.id("ship_edits"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Edits> CODEC = CustomPacketPayload.codec(
                Edits::write, Edits::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(id);
            for (int i = 0; i < 3; i++) {
                buf.writeVarInt(min[i]);
                buf.writeVarInt(max[i]);
            }
            buf.writeVarInt(positions.length);
            for (int i = 0; i < positions.length; i++) {
                buf.writeLong(positions[i]);
                buf.writeVarInt(Block.getId(states[i]));
                buf.writeBoolean(tags[i] != null);
                if (tags[i] != null) {
                    ByteBufCodecs.TRUSTED_COMPOUND_TAG.encode(buf, tags[i]);
                }
            }
            buf.writeLong(hash);
        }

        private static Edits read(RegistryFriendlyByteBuf buf) {
            int id = buf.readVarInt();
            int[] min = new int[3];
            int[] max = new int[3];
            for (int i = 0; i < 3; i++) {
                min[i] = buf.readVarInt();
                max[i] = buf.readVarInt();
            }
            int count = buf.readVarInt();
            if (count < 0 || count > buf.readableBytes() / 10) {
                throw new IllegalArgumentException("Too many ship edits: " + count);
            }
            long[] positions = new long[count];
            BlockState[] states = new BlockState[count];
            CompoundTag[] tags = new CompoundTag[count];
            for (int i = 0; i < count; i++) {
                positions[i] = buf.readLong();
                states[i] = Block.stateById(buf.readVarInt());
                tags[i] = buf.readBoolean() ? ByteBufCodecs.TRUSTED_COMPOUND_TAG.decode(buf) : null;
            }
            return new Edits(id, min, max, positions, states, tags, buf.readLong());
        }

        @Override
        public Type<Edits> type() {
            return TYPE;
        }
    }

    /**
     * Where ships are at server tick {@code tick}: for ship {@code ids[i]}, its anchor block's corner at
     * {@code positions[3i..3i+2]} and its rotation packed by {@link PoseCodec}. Only ships that moved are in it.
     */
    public record Poses(long tick, int[] ids, double[] positions, long[] rotations) implements CustomPacketPayload {
        public static final Type<Poses> TYPE = new Type<>(WorldEngineMod.id("ship_poses"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Poses> CODEC = CustomPacketPayload.codec(
                Poses::write, Poses::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarLong(tick);
            buf.writeVarInt(ids.length);
            for (int i = 0; i < ids.length; i++) {
                buf.writeVarInt(ids[i]);
                buf.writeDouble(positions[3 * i]);
                buf.writeDouble(positions[3 * i + 1]);
                buf.writeDouble(positions[3 * i + 2]);
                buf.writeLong(rotations[i]);
            }
        }

        private static Poses read(RegistryFriendlyByteBuf buf) {
            long tick = buf.readVarLong();
            int count = buf.readVarInt();
            if (count < 0 || count > 1 << 16) {
                throw new IllegalArgumentException("Too many ship poses: " + count);
            }
            int[] ids = new int[count];
            double[] positions = new double[3 * count];
            long[] rotations = new long[count];
            for (int i = 0; i < count; i++) {
                ids[i] = buf.readVarInt();
                positions[3 * i] = buf.readDouble();
                positions[3 * i + 1] = buf.readDouble();
                positions[3 * i + 2] = buf.readDouble();
                rotations[i] = buf.readLong();
            }
            return new Poses(tick, ids, positions, rotations);
        }

        @Override
        public Type<Poses> type() {
            return TYPE;
        }
    }

    /** The ship left this player's sight, or is gone: drop its copy. */
    public record Forget(int id) implements CustomPacketPayload {
        public static final Type<Forget> TYPE = new Type<>(WorldEngineMod.id("ship_forget"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Forget> CODEC = CustomPacketPayload.codec(
                (p, buf) -> buf.writeVarInt(p.id), buf -> new Forget(buf.readVarInt()));

        @Override
        public Type<Forget> type() {
            return TYPE;
        }
    }

    /** Client to server: this ship's copy doesn't match its hash; send it all again. */
    public record Resync(int id) implements CustomPacketPayload {
        public static final Type<Resync> TYPE = new Type<>(WorldEngineMod.id("ship_resync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Resync> CODEC = CustomPacketPayload.codec(
                (p, buf) -> buf.writeVarInt(p.id), buf -> new Resync(buf.readVarInt()));

        @Override
        public Type<Resync> type() {
            return TYPE;
        }
    }

    /**
     * One entity aboard a ship: its {@code place} in the ship's frame, the axis of the ship it stands along, and
     * whether it stands on the ship or is in the air.
     */
    public record Rider(int entity, Vec3 place, Direction up, boolean standing) {
        /** True if this is where {@code o} is, but for less than anyone could see. */
        boolean sameAs(Rider o) {
            return o != null && up == o.up && standing == o.standing && place.distanceToSqr(o.place) < 1.0E-8;
        }
    }

    /** Where those aboard {@code ship} are who moved in it, and the ids of the entities that left it. */
    public record Riders(int ship, List<Rider> riders, int[] gone) implements CustomPacketPayload {
        public static final Type<Riders> TYPE = new Type<>(WorldEngineMod.id("ship_riders"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Riders> CODEC = CustomPacketPayload.codec(
                Riders::write, Riders::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(ship);
            buf.writeVarInt(riders.size());
            for (Rider rider : riders) {
                buf.writeVarInt(rider.entity);
                buf.writeFloat((float) rider.place.x);
                buf.writeFloat((float) rider.place.y);
                buf.writeFloat((float) rider.place.z);
                writeStance(buf, rider.up, rider.standing);
            }
            buf.writeVarIntArray(gone);
        }

        private static Riders read(RegistryFriendlyByteBuf buf) {
            int ship = buf.readVarInt();
            int count = buf.readVarInt();
            if (count < 0 || count > buf.readableBytes() / 14) {
                throw new IllegalArgumentException("Too many riders: " + count);
            }
            List<Rider> riders = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int entity = buf.readVarInt();
                Vec3 place = new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat());
                int stance = buf.readByte();
                riders.add(new Rider(entity, place, upOf(stance), standingOf(stance)));
            }
            return new Riders(ship, riders, buf.readVarIntArray());
        }

        @Override
        public Type<Riders> type() {
            return TYPE;
        }
    }

    /**
     * Client to server: this client's player is aboard {@code ship} (0: aboard none any more), at {@code place} in its
     * frame. Sent before the move it goes with, whose world position is then ignored: the client sees the ship where it
     * was a moment ago.
     */
    public record Aboard(int ship, Vec3 place, Direction up, boolean standing) implements CustomPacketPayload {
        public static final Type<Aboard> TYPE = new Type<>(WorldEngineMod.id("ship_aboard"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Aboard> CODEC = CustomPacketPayload.codec(
                Aboard::write, Aboard::read);
        /** Aboard no ship. */
        public static final Aboard NONE = new Aboard(0, Vec3.ZERO, Direction.UP, false);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(ship);
            Vec3.STREAM_CODEC.encode(buf, place);
            writeStance(buf, up, standing);
        }

        private static Aboard read(RegistryFriendlyByteBuf buf) {
            int ship = buf.readVarInt();
            Vec3 place = Vec3.STREAM_CODEC.decode(buf);
            int stance = buf.readByte();
            return new Aboard(ship, place, upOf(stance), standingOf(stance));
        }

        @Override
        public Type<Aboard> type() {
            return TYPE;
        }
    }

    /** Server to client: your player is at {@code place} in {@code ship}'s frame, standing along {@code up}. */
    public record PlaceAboard(int ship, Vec3 place, Direction up) implements CustomPacketPayload {
        public static final Type<PlaceAboard> TYPE = new Type<>(WorldEngineMod.id("ship_place_aboard"));
        public static final StreamCodec<RegistryFriendlyByteBuf, PlaceAboard> CODEC = CustomPacketPayload.codec(
                PlaceAboard::write, PlaceAboard::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(ship);
            Vec3.STREAM_CODEC.encode(buf, place);
            writeStance(buf, up, false);
        }

        private static PlaceAboard read(RegistryFriendlyByteBuf buf) {
            return new PlaceAboard(buf.readVarInt(), Vec3.STREAM_CODEC.decode(buf), upOf(buf.readByte()));
        }

        @Override
        public Type<PlaceAboard> type() {
            return TYPE;
        }
    }

    /**
     * Server to client: {@code ship} has crossed a seam by {@code jump}, with everyone aboard. All its poses sent before
     * are from before the jump, all that follow from after it.
     */
    public record Jump(int ship, SeamJump jump) implements CustomPacketPayload {
        public static final Type<Jump> TYPE = new Type<>(WorldEngineMod.id("ship_jump"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Jump> CODEC = CustomPacketPayload.codec(
                Jump::write, Jump::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(ship);
            buf.writeByte(jump.turns());
            buf.writeDouble(jump.tx());
            buf.writeDouble(jump.tz());
        }

        private static Jump read(RegistryFriendlyByteBuf buf) {
            return new Jump(buf.readVarInt(), new SeamJump(buf.readByte() & 3, buf.readDouble(), buf.readDouble()));
        }

        @Override
        public Type<Jump> type() {
            return TYPE;
        }
    }

    /**
     * Server to client: {@code piece}, which was sent just before, was a piece of {@code ship} until now, and goes on
     * from where that is, with the entities {@code riders} aboard. That the ship doesn't have its blocks any more follows.
     */
    public record Parted(int ship, int piece, int[] riders) implements CustomPacketPayload {
        public static final Type<Parted> TYPE = new Type<>(WorldEngineMod.id("ship_parted"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Parted> CODEC = CustomPacketPayload.codec(
                (payload, buf) -> {
                    buf.writeVarInt(payload.ship);
                    buf.writeVarInt(payload.piece);
                    buf.writeVarIntArray(payload.riders);
                }, buf -> new Parted(buf.readVarInt(), buf.readVarInt(), buf.readVarIntArray()));

        @Override
        public Type<Parted> type() {
            return TYPE;
        }
    }

    /**
     * Server to client: {@code ship}, with everyone aboard, goes to where {@code to} is at once: to its plot, as it is
     * in orbit from now on, or from there to the ground. All its poses sent before are from before that.
     */
    public record Handoff(int ship, ShipMotion to) implements CustomPacketPayload {
        public static final Type<Handoff> TYPE = new Type<>(WorldEngineMod.id("ship_handoff"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Handoff> CODEC = CustomPacketPayload.codec(
                Handoff::write, Handoff::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(ship);
            buf.writeDouble(to.x());
            buf.writeDouble(to.y());
            buf.writeDouble(to.z());
            buf.writeLong(PoseCodec.pack(to.qx(), to.qy(), to.qz(), to.qw()));
            buf.writeFloat((float) to.vx());
            buf.writeFloat((float) to.vy());
            buf.writeFloat((float) to.vz());
        }

        private static Handoff read(RegistryFriendlyByteBuf buf) {
            int ship = buf.readVarInt();
            double x = buf.readDouble();
            double y = buf.readDouble();
            double z = buf.readDouble();
            double[] q = PoseCodec.unpack(buf.readLong());
            return new Handoff(ship, new ShipMotion(x, y, z, q[0], q[1], q[2], q[3], buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), 0, 0, 0));
        }

        @Override
        public Type<Handoff> type() {
            return TYPE;
        }
    }

    /**
     * Client to server: your next {@link Jump} or {@link Handoff} has been made here. Until then, the player's looks are
     * as they were before it.
     */
    public record Jumped() implements CustomPacketPayload {
        public static final Type<Jumped> TYPE = new Type<>(WorldEngineMod.id("ship_jumped"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Jumped> CODEC = StreamCodec.unit(new Jumped());

        @Override
        public Type<Jumped> type() {
            return TYPE;
        }
    }

    /** The axis stood along and whether it is stood on, in one byte. */
    private static void writeStance(RegistryFriendlyByteBuf buf, Direction up, boolean standing) {
        buf.writeByte(up.get3DDataValue() | (standing ? 8 : 0));
    }

    private static Direction upOf(int stance) {
        return Direction.from3DDataValue(stance & 7);
    }

    private static boolean standingOf(int stance) {
        return (stance & 8) != 0;
    }

    /**
     * How a ship's pilot has set it: its throttle, -1 to 1, whether its reaction wheels hold it steady, what it {@code
     * holds} its {@code nose} to ({@link ShipRecord#nose}, zero if it has none), and its rudders;
     * what it has to lift: its {@code mass} in kg (0 while unknown) and the {@code gravity} there in m/s²; how much
     * of their {@code weight} those aboard feel ({@code RideShip.weight}); whether its thrusters and gas jets are {@code
     * fed}; how much is asked of its weakest joint, in percent of what that can take; and which way the pilot turns it
     * about its axes and has jets push it along them, -1, 0 or 1 each.
     */
    public record Controls(int ship, float throttle, boolean assist, Heading holds, Vector3f nose, Helm helm, float mass,
            float gravity, float weight, int fed, int strain, Vec3i command, Vec3i push) implements CustomPacketPayload {
        public static final Type<Controls> TYPE = new Type<>(WorldEngineMod.id("ship_controls"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Controls> CODEC = CustomPacketPayload.codec(
                Controls::write, Controls::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(ship);
            buf.writeFloat(throttle);
            buf.writeBoolean(assist);
            buf.writeByte(holds.ordinal());
            buf.writeVector3f(nose);
            buf.writeFloat(helm.turn());
            buf.writeFloat(helm.lean());
            buf.writeByte(helm.forward().get3DDataValue());
            buf.writeFloat(mass);
            buf.writeFloat(gravity);
            buf.writeFloat(weight);
            buf.writeVarInt(fed);
            buf.writeByte(strain);
            buf.writeShort(pack(command) * 27 + pack(push));
        }

        private static int pack(Vec3i way) {
            return (way.getX() + 1) * 9 + (way.getY() + 1) * 3 + way.getZ() + 1;
        }

        private static Vec3i unpack(int packed) {
            return new Vec3i(packed / 9 % 3 - 1, packed / 3 % 3 - 1, packed % 3 - 1);
        }

        private static Controls read(RegistryFriendlyByteBuf buf) {
            int ship = buf.readVarInt();
            float throttle = buf.readFloat();
            boolean assist = buf.readBoolean();
            Heading holds = heading(buf);
            Vector3f nose = buf.readVector3f();
            Helm helm = new Helm(buf.readFloat(), buf.readFloat(), Direction.from3DDataValue(buf.readByte()));
            float mass = buf.readFloat();
            float gravity = buf.readFloat();
            float weight = buf.readFloat();
            int fed = buf.readVarInt();
            int strain = buf.readUnsignedByte();
            int ways = buf.readShort();
            return new Controls(ship, throttle, assist, holds, nose, helm, mass, gravity, weight, fed, strain,
                    unpack(ways / 27), unpack(ways % 27));
        }

        @Override
        public Type<Controls> type() {
            return TYPE;
        }
    }

    /**
     * How a ship goes through the air, while that shows, as it is hot or fills a parachute: the way it goes along its own
     * axes, each -100 to 100, and its {@code speed} in m/s, both 0 while nothing shows; its {@code hottest} skin, in tens
     * of kelvin; how close the worst of it is to what it stands, in percent; and how brightly the air glows, 0 to 255.
     */
    public record Slipstream(int ship, Vec3i way, int speed, int hottest, int strain, int glow)
            implements CustomPacketPayload {
        public static final Type<Slipstream> TYPE = new Type<>(WorldEngineMod.id("ship_slipstream"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Slipstream> CODEC = CustomPacketPayload.codec(
                Slipstream::write, Slipstream::read);
        /** Air glows as brightly as it can that gives a ship's skin so much heat, in W/m². */
        private static final double BRIGHTEST = 3.0e6;
        /** Only air this hot glows, in kelvin. */
        private static final double GLOWS = 1_000;

        /** How {@code ship} goes through the air now. */
        public static Slipstream of(ShipRecord ship) {
            ShipAir air = ship.air();
            SkinHeat skin = ship.skin();
            double speed = air.speed();
            if (speed < 0.5 || skin.hottest() == 0 && ship.parts().parachutes(ParachuteBlock.Canopy.OPEN) == 0) {
                return new Slipstream(ship.id(), Vec3i.ZERO, 0, Math.round((float) skin.hottest() / 10),
                        percent(skin.strain()), 0);
            }
            double glow = Math.sqrt(Math.clamp(air.heat(skin.air() - GLOWS) / BRIGHTEST, 0, 1));
            return new Slipstream(ship.id(), new Vec3i(percent(air.vx() / speed), percent(air.vy() / speed),
                    percent(air.vz() / speed)), (int) Math.ceil(speed), Math.round((float) skin.hottest() / 10),
                    percent(skin.strain()), (int) Math.round(255 * glow));
        }

        private static int percent(double share) {
            return (int) Math.round(100 * Math.min(share, 100));
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(ship);
            buf.writeByte(way.getX());
            buf.writeByte(way.getY());
            buf.writeByte(way.getZ());
            buf.writeVarInt(speed);
            buf.writeVarInt(hottest);
            buf.writeVarInt(strain);
            buf.writeByte(glow);
        }

        private static Slipstream read(RegistryFriendlyByteBuf buf) {
            return new Slipstream(buf.readVarInt(), new Vec3i(buf.readByte(), buf.readByte(), buf.readByte()),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUnsignedByte());
        }

        @Override
        public Type<Slipstream> type() {
            return TYPE;
        }
    }

    /**
     * How a ship lies in the water, for those who sit in it: how high the {@code surface} is in the world (NaN if there
     * is none), what the ship displaces and what it would under water, and the water {@code aboard}, all in m³, and the
     * water in its tanks in kg. And how it flies: the {@code propellant} that the engines of its present stage can burn,
     * in kg, the {@code pressure} of the air around it, in Pa, and what there is to get from each of its {@code stages}.
     */
    public record Gauges(int ship, float surface, float displaced, float capacity, float aboard, float ballast,
            float propellant, float pressure, List<StagePlan.Stage> stages) implements CustomPacketPayload {
        /** So many stages are told of at most. */
        private static final int STAGES = 16;
        public static final Type<Gauges> TYPE = new Type<>(WorldEngineMod.id("ship_gauges"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Gauges> CODEC = CustomPacketPayload.codec(
                Gauges::write, Gauges::read);

        /** The gauges of {@code ship}, coarse enough to stand still at rest. */
        public static Gauges of(ShipRecord ship) {
            return of(ship.id(), ship.afloat(), ship.ballast(), ship.propellant().usable(ship.parts().drawnFrom()),
                    ship.air().pressure(), ship.stages());
        }

        static Gauges of(int ship, Afloat afloat, double ballast, double propellant, double pressure,
                List<StagePlan.Stage> stages) {
            boolean dry = afloat.surface() == Double.NEGATIVE_INFINITY;
            return new Gauges(ship, dry ? Float.NaN : round(afloat.surface()), round(afloat.displaced()),
                    round(afloat.capacity()), round(afloat.aboard()), Math.round(ballast), Math.round(propellant),
                    Math.round(pressure / 1000) * 1000F, stages.subList(0, Math.min(stages.size(), STAGES)));
        }

        private static float round(double value) {
            return Math.round(value * 100) / 100F;
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(ship);
            buf.writeFloat(surface);
            buf.writeFloat(displaced);
            buf.writeFloat(capacity);
            buf.writeFloat(aboard);
            buf.writeFloat(ballast);
            buf.writeFloat(propellant);
            buf.writeFloat(pressure);
            buf.writeVarInt(stages.size());
            for (StagePlan.Stage stage : stages) {
                buf.writeVarInt(stage.speed());
                buf.writeVarInt(stage.seconds());
                buf.writeByte(stage.left());
            }
        }

        private static Gauges read(RegistryFriendlyByteBuf buf) {
            return new Gauges(buf.readVarInt(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(), stages(buf));
        }

        private static List<StagePlan.Stage> stages(RegistryFriendlyByteBuf buf) {
            int count = buf.readVarInt();
            if (count < 0 || count > STAGES) {
                throw new IllegalArgumentException("Too many stages of a ship: " + count);
            }
            List<StagePlan.Stage> stages = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                stages.add(new StagePlan.Stage(buf.readVarInt(), buf.readVarInt(), buf.readUnsignedByte()));
            }
            return stages;
        }

        @Override
        public Type<Gauges> type() {
            return TYPE;
        }
    }

    /**
     * The spaces inside a ship's hull (six numbers each, as in {@link ShipHolds}, in {@link #UNIT}s of a block) and how
     * high water stands in them ({@link Levels}). {@code hull} is their number.
     */
    public record Holds(int ship, int hull, short[] boxes, short[] levels) implements CustomPacketPayload {
        /** Parts of a block that boxes are told in: blocks' shapes are in sixteenths. */
        public static final double UNIT = 1 / 64.0;
        public static final Type<Holds> TYPE = new Type<>(WorldEngineMod.id("ship_holds"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Holds> CODEC = CustomPacketPayload.codec(
                Holds::write, Holds::read);

        public static Holds of(int ship, ShipHolds holds) {
            double[] from = holds.boxes();
            short[] boxes = new short[from.length];
            for (int i = 0; i < boxes.length; i++) {
                boxes[i] = (short) Math.round(from[i] / UNIT);
            }
            return new Holds(ship, holds.hull(), boxes, Levels.pack(holds));
        }

        /** What was packed, but for the water by place, which clients don't need. */
        public ShipHolds unpack() {
            double[] to = new double[boxes.length];
            for (int i = 0; i < to.length; i++) {
                to[i] = boxes[i] * UNIT;
            }
            return new ShipHolds(hull, to, Levels.unpack(levels), new double[0]);
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(ship);
            buf.writeVarInt(hull);
            writeShorts(buf, boxes);
            writeShorts(buf, levels);
        }

        private static Holds read(RegistryFriendlyByteBuf buf) {
            Holds holds = new Holds(buf.readVarInt(), buf.readVarInt(), readShorts(buf), readShorts(buf));
            if (holds.boxes.length % 6 != 0
                    || holds.levels.length != 0 && 6 * holds.levels.length != holds.boxes.length) {
                throw new IllegalArgumentException("A ship's spaces are six numbers each, with a level");
            }
            return holds;
        }

        @Override
        public Type<Holds> type() {
            return TYPE;
        }
    }

    /** How high water stands in each space of the {@link Holds} numbered {@code hull}; none if all are dry. */
    public record Levels(int ship, int hull, short[] levels) implements CustomPacketPayload {
        /** Parts of a block that levels are told in. A space is at most 8 blocks long, and so 7 up to a corner. */
        private static final double UNIT = 1 / 2048.0;
        private static final short DRY = Short.MIN_VALUE;
        private static final short FULL = Short.MAX_VALUE;
        public static final Type<Levels> TYPE = new Type<>(WorldEngineMod.id("ship_levels"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Levels> CODEC = CustomPacketPayload.codec(
                Levels::write, buf -> new Levels(buf.readVarInt(), buf.readVarInt(), readShorts(buf)));

        public static short[] pack(ShipHolds holds) {
            short[] levels = new short[holds.isDry() ? 0 : holds.size()];
            for (int i = 0; i < levels.length; i++) {
                double level = holds.level(i);
                levels[i] = level == Double.NEGATIVE_INFINITY ? DRY : level == Double.POSITIVE_INFINITY ? FULL
                        : (short) Math.clamp(Math.round(level / UNIT), DRY + 1, FULL - 1);
            }
            return levels;
        }

        /** Null if all are dry. */
        public static double[] unpack(short[] levels) {
            if (levels.length == 0) {
                return null;
            }
            double[] to = new double[levels.length];
            for (int i = 0; i < to.length; i++) {
                to[i] = levels[i] == DRY ? Double.NEGATIVE_INFINITY : levels[i] == FULL ? Double.POSITIVE_INFINITY
                        : levels[i] * UNIT;
            }
            return to;
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(ship);
            buf.writeVarInt(hull);
            writeShorts(buf, levels);
        }

        @Override
        public Type<Levels> type() {
            return TYPE;
        }
    }

    private static void writeShorts(RegistryFriendlyByteBuf buf, short[] values) {
        buf.writeVarInt(values.length);
        for (short value : values) {
            buf.writeShort(value);
        }
    }

    private static short[] readShorts(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > buf.readableBytes() / 2) {
            throw new IllegalArgumentException("Too many numbers: " + count);
        }
        short[] values = new short[count];
        for (int i = 0; i < count; i++) {
            values[i] = buf.readShort();
        }
        return values;
    }

    /** What the hands of the pilot who sends this do from now on: the bits of a {@code PilotKeys}. */
    public record Pilot(int keys) implements CustomPacketPayload {
        public static final Type<Pilot> TYPE = new Type<>(WorldEngineMod.id("ship_pilot"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Pilot> CODEC = CustomPacketPayload.codec(
                (payload, buf) -> buf.writeVarInt(payload.keys), buf -> new Pilot(buf.readVarInt()));

        @Override
        public Type<Pilot> type() {
            return TYPE;
        }
    }

    /**
     * A pilot would like their ship to hold its nose to {@code heading} from now on, which is {@code way} for one that is
     * {@link Heading#FIXED}: see {@link Hold}.
     */
    public record HoldNow(Heading heading, Vec3 way) implements CustomPacketPayload {
        public static final Type<HoldNow> TYPE = new Type<>(WorldEngineMod.id("ship_hold"));
        public static final StreamCodec<RegistryFriendlyByteBuf, HoldNow> CODEC = CustomPacketPayload.codec(
                (payload, buf) -> {
                    buf.writeByte(payload.heading.ordinal());
                    buf.writeVector3f(payload.way.toVector3f());
                }, buf -> new HoldNow(ShipPayloads.heading(buf), new Vec3(buf.readVector3f())));

        @Override
        public Type<HoldNow> type() {
            return TYPE;
        }
    }

    private static Heading heading(RegistryFriendlyByteBuf buf) {
        int heading = buf.readByte();
        if (heading < 0 || heading >= Heading.values().length) {
            throw new IllegalArgumentException("No such heading: " + heading);
        }
        return Heading.values()[heading];
    }
}
