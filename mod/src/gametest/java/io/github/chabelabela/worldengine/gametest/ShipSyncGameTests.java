package io.github.chabelabela.worldengine.gametest;

import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.ship.ShipAssembly;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import io.github.chabelabela.worldengine.ship.sync.ShipCopy;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.github.chabelabela.worldengine.ship.sync.ShipSync;
import io.github.chabelabela.worldengine.ship.sync.SpacePayloads;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Ship sync in a real server (M2c): a test's {@link ShipHost} syncs its ships to stand-in players, which pass every
 * payload through its codec, as the network would, and keep a client's copy of each ship from them.
 */
public class ShipSyncGameTests {
    /** Each test's plots, apart from every other test's (and from {@link ShipGameTests}'). */
    private static final AtomicInteger PLOTS = new AtomicInteger(200_000);

    /** A stand-in player: where it is, what it was sent, and the copies it keeps, as a client would. */
    static class Viewer implements ShipSync.Viewer {
        final UUID id;
        final RegistryAccess registries;
        final List<CustomPacketPayload> received = new ArrayList<>();
        final java.util.Map<Integer, ShipCopy> copies = new java.util.HashMap<>();
        final java.util.Map<Integer, Long> expected = new java.util.HashMap<>();
        final java.util.Map<Integer, java.util.Map<Integer, ShipPayloads.Rider>> riders = new java.util.HashMap<>();
        Vec3 position;
        double viewDistance = 64;

        Viewer(ServerLevel level, Vec3 position) {
            this(level, position, UUID.randomUUID());
        }

        Viewer(ServerLevel level, Vec3 position, UUID id) {
            this.id = id;
            this.registries = level.registryAccess();
            this.position = position;
        }

        @Override
        public UUID id() {
            return id;
        }

        @Override
        public Vec3 position() {
            return position;
        }

        @Override
        public double viewDistance() {
            return viewDistance;
        }

        @Override
        public void send(CustomPacketPayload payload) {
            CustomPacketPayload copy = switch (payload) {
                case ShipPayloads.Start p -> roundTrip(ShipPayloads.Start.CODEC, p);
                case ShipPayloads.Sections p -> roundTrip(ShipPayloads.Sections.CODEC, p);
                case ShipPayloads.Edits p -> roundTrip(ShipPayloads.Edits.CODEC, p);
                case ShipPayloads.Poses p -> roundTrip(ShipPayloads.Poses.CODEC, p);
                case ShipPayloads.Forget p -> roundTrip(ShipPayloads.Forget.CODEC, p);
                case ShipPayloads.Riders p -> roundTrip(ShipPayloads.Riders.CODEC, p);
                case ShipPayloads.Controls p -> roundTrip(ShipPayloads.Controls.CODEC, p);
                case ShipPayloads.Gauges p -> roundTrip(ShipPayloads.Gauges.CODEC, p);
                case ShipPayloads.Slipstream p -> roundTrip(ShipPayloads.Slipstream.CODEC, p);
                case ShipPayloads.Jump p -> roundTrip(ShipPayloads.Jump.CODEC, p);
                case ShipPayloads.Parted p -> roundTrip(ShipPayloads.Parted.CODEC, p);
                case ShipPayloads.Handoff p -> roundTrip(ShipPayloads.Handoff.CODEC, p);
                case ShipPayloads.Holds p -> roundTrip(ShipPayloads.Holds.CODEC, p);
                case ShipPayloads.Levels p -> roundTrip(ShipPayloads.Levels.CODEC, p);
                case SpacePayloads.Orbit p -> roundTrip(SpacePayloads.Orbit.CODEC, p);
                default -> throw new AssertionError("unexpected payload " + payload);
            };
            received.add(copy);
            switch (copy) {
                case ShipPayloads.Start p -> {
                    copies.put(p.id(), new ShipCopy());
                    expected.put(p.id(), p.hash());
                }
                case ShipPayloads.Sections p -> p.sections().forEach(copies.get(p.id())::apply);
                case ShipPayloads.Edits p -> {
                    copies.get(p.id()).apply(p);
                    expected.put(p.id(), p.hash());
                }
                case ShipPayloads.Parted p -> {
                    for (int rider : p.riders()) {
                        ShipPayloads.Rider known = riders.getOrDefault(p.ship(), new java.util.HashMap<>()).remove(rider);
                        if (known != null) {
                            riders.computeIfAbsent(p.piece(), ship -> new java.util.HashMap<>()).put(rider, known);
                        }
                    }
                }
                case ShipPayloads.Forget p -> {
                    copies.remove(p.id());
                    expected.remove(p.id());
                    riders.remove(p.id());
                }
                case ShipPayloads.Riders p -> {
                    java.util.Map<Integer, ShipPayloads.Rider> aboard = riders.computeIfAbsent(p.ship(),
                            ship -> new java.util.HashMap<>());
                    p.riders().forEach(rider -> aboard.put(rider.entity(), rider));
                    for (int gone : p.gone()) {
                        aboard.remove(gone);
                    }
                }
                default -> {
                }
            }
        }

        private <T extends CustomPacketPayload> T roundTrip(StreamCodec<RegistryFriendlyByteBuf, T> codec, T payload) {
            RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
            codec.encode(buf, payload);
            T decoded = codec.decode(buf);
            if (buf.readableBytes() != 0) {
                throw new AssertionError(buf.readableBytes() + " bytes left after " + payload.type().id());
            }
            return decoded;
        }

        <T> List<T> received(Class<T> type) {
            return received.stream().filter(type::isInstance).map(type::cast).toList();
        }
    }

    private static void set(GameTestHelper helper, int x, int y, int z, BlockState state) {
        helper.getLevel().setBlock(helper.absolutePos(new BlockPos(x, y, z)), state, Block.UPDATE_ALL);
    }

    /** A 3x3 floor of planks with glass, a torch and a chest on it, and a Ship Core in the middle; assembled. */
    private static ShipRecord ship(GameTestHelper helper, ShipHost host) {
        for (int x = 1; x <= 3; x++) {
            for (int z = 1; z <= 3; z++) {
                set(helper, x, 4, z, Blocks.OAK_PLANKS.defaultBlockState());
            }
        }
        set(helper, 1, 5, 1, Blocks.GLASS.defaultBlockState());
        set(helper, 3, 5, 3, Blocks.TORCH.defaultBlockState());
        set(helper, 1, 5, 3, Blocks.CHEST.defaultBlockState());
        set(helper, 2, 5, 2, WorldEngineBlocks.shipCore().defaultBlockState());
        ShipAssembly.Result result = ShipAssembly.assemble(host, helper.absolutePos(new BlockPos(2, 5, 2)));
        helper.assertTrue(result.ok(), "assembled: " + result.error());
        return result.ship();
    }

    private static Vec3 near(ShipRecord ship) {
        return new Vec3(ship.motion().x(), ship.motion().y() + 3, ship.motion().z() - 5);
    }

    /** The viewer's copy of {@code ship} matches the server's: the same hash, the one it was last sent. */
    private static void assertInSync(GameTestHelper helper, Viewer viewer, ShipHost host, ShipRecord ship) {
        ShipCopy theirs = viewer.copies.get(ship.id());
        ShipCopy ours = host.sync().copyOf(ship.id());
        helper.assertTrue(theirs != null && ours != null, "both have a copy");
        helper.assertTrue(theirs.hash() == ours.hash() && theirs.hash() == viewer.expected.get(ship.id()),
                "the copies match: viewer " + theirs.hash() + ", server " + ours.hash() + ", sent "
                        + viewer.expected.get(ship.id()));
    }

    @GameTest
    public void aPlayerNearAShipIsSentItsBlocksAndPose(GameTestHelper helper) {
        List<ShipSync.Viewer> viewers = new ArrayList<>();
        try (ShipHost host = ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16), () -> viewers)) {
            ShipRecord ship = ship(helper, host);
            Viewer near = new Viewer(helper.getLevel(), near(ship));
            Viewer far = new Viewer(helper.getLevel(), near(ship).add(1_000, 0, 0));
            viewers.add(near);
            viewers.add(far);
            host.tick();
            helper.assertTrue(far.received.isEmpty(), "nothing for a player far away: " + far.received);
            List<ShipPayloads.Start> starts = near.received(ShipPayloads.Start.class);
            helper.assertTrue(starts.size() == 1 && starts.getFirst().id() == ship.id(), "one start: " + starts);
            ShipPayloads.Start start = starts.getFirst();
            helper.assertTrue(start.anchor().equals(ship.anchor()), "the plot anchor");
            int sections = near.received(ShipPayloads.Sections.class).stream().mapToInt(s -> s.sections().size()).sum();
            helper.assertTrue(sections == start.sections() && sections > 0, "every section announced: " + sections);
            assertInSync(helper, near, host, ship);
            ShipCopy copy = near.copies.get(ship.id());
            helper.assertTrue(copy.get(0, 0, 0).is(WorldEngineBlocks.shipCore()), "the core at (0, 0, 0)");
            helper.assertTrue(copy.get(-1, -1, -1).is(Blocks.OAK_PLANKS), "a plank below it");
            helper.assertTrue(copy.get(-1, 0, -1).is(Blocks.GLASS), "the glass");
            helper.assertTrue(copy.get(-1, 0, 1).is(Blocks.CHEST), "the chest");
            helper.assertTrue(copy.blockEntities().size() == 1, "the chest's block entity: " + copy.blockEntities());
            List<ShipPayloads.Poses> poses = near.received(ShipPayloads.Poses.class);
            helper.assertTrue(!poses.isEmpty() && poses.getLast().ids()[0] == ship.id(), "a pose: " + poses);
            double y = poses.getLast().positions()[1];
            helper.assertTrue(Math.abs(y - ship.motion().y()) < 1e-9, "where the ship is: " + y);
            // It falls: each tick, a pose for its new place.
            int before = near.received(ShipPayloads.Poses.class).size();
            host.tick();
            host.tick();
            helper.assertTrue(near.received(ShipPayloads.Poses.class).size() == before + 2, "a pose per tick");
            helper.assertTrue(near.received(ShipPayloads.Start.class).size() == 1, "the blocks are sent once");
        }
        helper.succeed();
    }

    /** The server doesn't stand still while the plot of a ship that comes into sight is loaded. */
    @GameTest(maxTicks = 100_000) // chunks take their time, and a GameTest server's ticks don't
    public void aShipIsSentOnceItsPlotHasLoaded(GameTestHelper helper) {
        List<ShipSync.Viewer> viewers = new ArrayList<>();
        ShipHost host = ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16), () -> viewers,
                (x, y, z) -> 0); // it stays in sight however many ticks go by
        ShipRecord ship = ship(helper, host);
        ServerChunkCache chunks = helper.getLevel().getChunkSource();
        int x = ship.anchor().getX() >> 4;
        int z = ship.anchor().getZ() >> 4;
        Viewer viewer = new Viewer(helper.getLevel(), near(ship).add(0, 0, -30));
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(chunks.getChunkNow(x, z) == null, "the plot is unloaded"))
                .thenExecute(() -> {
                    viewers.add(viewer);
                    for (int t = 0; t < ShipSync.TRACK_TICKS; t++) {
                        host.tick();
                    }
                    helper.assertTrue(viewer.received.isEmpty(), "nothing is sent yet: " + viewer.received);
                    helper.assertTrue(chunks.getChunkNow(x, z) == null, "nobody has waited for the plot");
                })
                .thenWaitUntil(() -> {
                    host.tick();
                    helper.assertTrue(!viewer.received(ShipPayloads.Start.class).isEmpty(), "the ship is sent");
                })
                .thenExecute(() -> {
                    assertInSync(helper, viewer, host, ship);
                    helper.assertTrue(viewer.copies.get(ship.id()).get(0, 0, 0).is(WorldEngineBlocks.shipCore()),
                            "with its blocks");
                    host.close();
                })
                .thenSucceed();
    }

    /** Vanilla tells of the blocks that went at the start of a tick: later, and whoever stands on them falls in. */
    @GameTest
    public void aShipIsSentBeforeItsBlocksGo(GameTestHelper helper) {
        List<ShipSync.Viewer> viewers = new ArrayList<>();
        try (ShipHost host = ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16), () -> viewers)) {
            BlockPos core = helper.absolutePos(new BlockPos(2, 5, 2));
            List<Boolean> there = new ArrayList<>();
            Viewer viewer = new Viewer(helper.getLevel(), Vec3.atCenterOf(core)) {
                @Override
                public void send(CustomPacketPayload payload) {
                    super.send(payload);
                    there.add(helper.getLevel().getBlockState(core).is(WorldEngineBlocks.shipCore()));
                }
            };
            viewers.add(viewer);
            ShipRecord ship = ship(helper, host);
            helper.assertTrue(!viewer.received(ShipPayloads.Poses.class).isEmpty() && !there.contains(false),
                    "sent while its blocks are still in the world: " + there);
            assertInSync(helper, viewer, host, ship);
            host.tick();
            helper.assertTrue(viewer.received(ShipPayloads.Start.class).size() == 1, "and only once");
            assertInSync(helper, viewer, host, ship);
        }
        helper.succeed();
    }

    @GameTest
    public void blockChangesInAShipReachThePlayersWhoSeeIt(GameTestHelper helper) {
        List<ShipSync.Viewer> viewers = new ArrayList<>();
        ShipHost host = ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16), () -> viewers);
        ShipRecord ship = ship(helper, host);
        Viewer viewer = new Viewer(helper.getLevel(), near(ship));
        viewers.add(viewer);
        host.tick();
        // Vanilla reports block changes only in ticking chunks: the sync's ticket makes the plot's chunks ticking from
        // the next server tick.
        ServerLevel level = helper.getLevel();
        helper.runAfterDelay(3, () -> {
            try {
                BlockPos anchor = ship.anchor();
                level.setBlock(anchor.offset(-1, 0, -1), Blocks.GOLD_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
                level.setBlock(anchor.offset(1, 0, 1), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                host.tick();
                List<ShipPayloads.Edits> edits = viewer.received(ShipPayloads.Edits.class);
                helper.assertTrue(edits.size() == 1 && edits.getFirst().positions().length == 2,
                        "one payload with both changes: " + edits);
                ShipCopy copy = viewer.copies.get(ship.id());
                helper.assertTrue(copy.get(-1, 0, -1).is(Blocks.GOLD_BLOCK), "the glass became gold");
                helper.assertTrue(copy.get(1, 0, 1).isAir(), "the torch is gone");
                assertInSync(helper, viewer, host, ship);
                // A block entity goes with its block.
                level.setBlock(anchor.offset(-1, 0, 1), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                host.tick();
                helper.assertTrue(copy.blockEntities().isEmpty(), "the chest's block entity went with it");
                assertInSync(helper, viewer, host, ship);
            } finally {
                host.close();
            }
            helper.succeed();
        });
    }

    @GameTest
    public void aPlayerWhoLeavesOrAShipThatGoesIsForgotten(GameTestHelper helper) {
        List<ShipSync.Viewer> viewers = new ArrayList<>();
        try (ShipHost host = ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16), () -> viewers)) {
            ShipRecord ship = ship(helper, host);
            Viewer leaving = new Viewer(helper.getLevel(), near(ship));
            Viewer staying = new Viewer(helper.getLevel(), near(ship));
            viewers.add(leaving);
            viewers.add(staying);
            host.tick();
            helper.assertTrue(leaving.copies.containsKey(ship.id()), "both see it");
            // Just past their view distance: still seen, so as not to flicker at the edge.
            leaving.position = leaving.position.add(leaving.viewDistance + ShipSync.HYSTERESIS / 2, 0, 0);
            for (int t = 0; t < ShipSync.TRACK_TICKS; t++) {
                host.tick();
            }
            helper.assertTrue(leaving.received(ShipPayloads.Forget.class).isEmpty(), "still seen inside the margin");
            leaving.position = leaving.position.add(ShipSync.HYSTERESIS, 0, 0);
            for (int t = 0; t < ShipSync.TRACK_TICKS; t++) {
                host.tick();
            }
            helper.assertTrue(leaving.received(ShipPayloads.Forget.class).size() == 1, "forgotten beyond it");
            helper.assertTrue(!leaving.copies.containsKey(ship.id()), "the copy dropped");
            int poses = leaving.received(ShipPayloads.Poses.class).size();
            host.tick();
            helper.assertTrue(leaving.received(ShipPayloads.Poses.class).size() == poses, "no more poses");
            helper.assertTrue(host.remove(ship.id()), "removed");
            helper.assertTrue(staying.received(ShipPayloads.Forget.class).size() == 1, "a removed ship is forgotten");
            helper.assertTrue(host.sync().copyOf(ship.id()) == null, "the server's copy dropped");
        }
        helper.succeed();
    }

    @GameTest
    public void aClientThatAsksGetsTheShipAgain(GameTestHelper helper) {
        List<ShipSync.Viewer> viewers = new ArrayList<>();
        try (ShipHost host = ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16), () -> viewers)) {
            ShipRecord ship = ship(helper, host);
            Viewer viewer = new Viewer(helper.getLevel(), near(ship));
            Viewer other = new Viewer(helper.getLevel(), near(ship));
            viewers.add(viewer);
            viewers.add(other);
            host.tick();
            viewer.copies.get(ship.id()).set(5, 5, 5, Blocks.STONE.defaultBlockState()); // gone wrong
            host.sync().resync(viewer.id(), ship.id());
            helper.assertTrue(viewer.received(ShipPayloads.Start.class).size() == 2, "sent again");
            assertInSync(helper, viewer, host, ship);
            helper.assertTrue(other.received(ShipPayloads.Start.class).size() == 1,
                    "only to the one who asked, the server's copy being right");
            host.sync().resync(viewer.id(), ship.id());
            helper.assertTrue(viewer.received(ShipPayloads.Start.class).size() == 2,
                    "not again within " + ShipSync.RESYNC_TICKS + " ticks");
        }
        helper.succeed();
    }

    @GameTest
    public void aViewerWhoLeftTheLevelIsSentTheShipAgain(GameTestHelper helper) {
        List<ShipSync.Viewer> viewers = new ArrayList<>();
        try (ShipHost host = ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16), () -> viewers)) {
            ShipRecord ship = ship(helper, host);
            Viewer viewer = new Viewer(helper.getLevel(), near(ship));
            viewers.add(viewer);
            host.tick();
            helper.assertTrue(viewer.received(ShipPayloads.Start.class).size() == 1, "seen once");
            // Its client forgot every ship on changing level, though it is back before the next track.
            host.sync().forgetViewer(viewer.id());
            helper.assertTrue(host.sync().seenBy(viewer.id()).isEmpty(), "no longer seen by them");
            helper.assertTrue(host.sync().copyOf(ship.id()) == null, "no one sees it: the server's copy dropped");
            for (int t = 0; t < ShipSync.TRACK_TICKS && viewer.received(ShipPayloads.Start.class).size() < 2; t++) {
                host.tick();
            }
            helper.assertTrue(viewer.received(ShipPayloads.Start.class).size() == 2, "sent again");
            helper.assertTrue(viewer.received(ShipPayloads.Forget.class).isEmpty(), "no forget was sent");
            helper.assertTrue(host.sync().seenBy(viewer.id()).contains(ship.id()), "seen again");
            assertInSync(helper, viewer, host, ship);
        }
        helper.succeed();
    }

    @GameTest
    public void eachShipAViewerAsksForIsSentAgain(GameTestHelper helper) {
        List<ShipSync.Viewer> viewers = new ArrayList<>();
        try (ShipHost host = ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16), () -> viewers)) {
            ShipRecord first = ship(helper, host);
            ShipRecord second = ship(helper, host);
            Viewer viewer = new Viewer(helper.getLevel(), near(first));
            viewers.add(viewer);
            host.tick();
            helper.assertTrue(viewer.copies.containsKey(first.id()) && viewer.copies.containsKey(second.id()),
                    "both ships seen");
            host.sync().resync(viewer.id(), first.id());
            host.sync().resync(viewer.id(), second.id());
            helper.assertTrue(viewer.received(ShipPayloads.Start.class).size() == 4, "both sent again: "
                    + viewer.received(ShipPayloads.Start.class));
            assertInSync(helper, viewer, host, first);
            assertInSync(helper, viewer, host, second);
            host.sync().resync(viewer.id(), first.id());
            host.sync().resync(viewer.id(), second.id());
            helper.assertTrue(viewer.received(ShipPayloads.Start.class).size() == 4,
                    "neither again within " + ShipSync.RESYNC_TICKS + " ticks");
        }
        helper.succeed();
    }

    @GameTest
    public void aMassEditIsSentInParts(GameTestHelper helper) {
        List<ShipSync.Viewer> viewers = new ArrayList<>();
        ShipHost host = ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16), () -> viewers);
        // A floor of 69 x 69 planks, over 4096 blocks, with a Ship Core on it: built 64 blocks above the test, as it is
        // far wider than the 5 blocks between tests, and nothing else is built up there.
        int half = 34;
        ServerLevel level = helper.getLevel();
        BlockPos core = helper.absolutePos(new BlockPos(2, 5, 2)).above(64);
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                level.setBlock(core.offset(x, -1, z), Blocks.OAK_PLANKS.defaultBlockState(), Block.UPDATE_ALL);
            }
        }
        level.setBlock(core, WorldEngineBlocks.shipCore().defaultBlockState(), Block.UPDATE_ALL);
        ShipAssembly.Result result = ShipAssembly.assemble(host, core);
        helper.assertTrue(result.ok(), "assembled: " + result.error());
        ShipRecord ship = result.ship();
        Viewer viewer = new Viewer(helper.getLevel(), near(ship));
        viewers.add(viewer);
        host.tick();
        helper.runAfterDelay(3, () -> {
            try {
                BlockPos anchor = ship.anchor();
                int changed = 0;
                for (int x = -half; x <= half; x++) {
                    for (int z = -half; z <= half; z++) {
                        level.setBlock(anchor.offset(x, -1, z), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
                        changed++;
                    }
                }
                host.tick();
                List<ShipPayloads.Edits> edits = viewer.received(ShipPayloads.Edits.class);
                int positions = edits.stream().mapToInt(e -> e.positions().length).sum();
                helper.assertTrue(edits.size() > 1, "more than one payload: " + edits.size());
                helper.assertTrue(edits.stream().allMatch(e -> e.positions().length <= ShipSync.EDITS_PER_PAYLOAD),
                        "none above " + ShipSync.EDITS_PER_PAYLOAD);
                helper.assertTrue(positions > ShipSync.EDITS_PER_PAYLOAD && positions <= changed,
                        "the changes are all in them: " + positions + " of " + changed);
                helper.assertTrue(viewer.copies.get(ship.id()).get(5, -1, 5).is(Blocks.STONE), "a block changed");
                assertInSync(helper, viewer, host, ship);
            } finally {
                host.close();
            }
            helper.succeed();
        });
    }

    @GameTest
    public void aSnapshotDoesNotChangeWithTheCopy(GameTestHelper helper) {
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState gold = Blocks.GOLD_BLOCK.defaultBlockState();
        BlockState dirt = Blocks.DIRT.defaultBlockState();
        ShipCopy copy = new ShipCopy();
        copy.set(1, 1, 1, stone);
        copy.set(2, 2, 2, stone);
        var first = copy.sections();
        long key = first.keySet().iterator().nextLong();
        copy.set(3, 3, 3, gold);
        helper.assertTrue(first.get(key)[ShipCells.indexIn(3, 3, 3)].isAir(), "the first snapshot has no gold");
        helper.assertTrue(first.get(key)[ShipCells.indexIn(1, 1, 1)] == stone, "but the stone");
        helper.assertTrue(copy.get(3, 3, 3) == gold && copy.get(1, 1, 1) == stone, "the copy has both");
        var second = copy.sections();
        copy.set(4, 4, 4, dirt);
        copy.set(1, 1, 1, dirt);
        helper.assertTrue(second.get(key)[ShipCells.indexIn(4, 4, 4)].isAir(), "the second has no dirt");
        helper.assertTrue(second.get(key)[ShipCells.indexIn(1, 1, 1)] == stone, "and its stone");
        helper.assertTrue(second.get(key)[ShipCells.indexIn(3, 3, 3)] == gold, "and its gold");
        helper.assertTrue(first.get(key)[ShipCells.indexIn(3, 3, 3)].isAir(), "the first is still as it was");
        helper.assertTrue(copy.get(4, 4, 4) == dirt && copy.get(1, 1, 1) == dirt, "the copy has the dirt");
        helper.succeed();
    }
}
