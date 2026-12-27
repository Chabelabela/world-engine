package io.github.chabelabela.worldengine.gametest;

import com.mojang.serialization.JsonOps;
import io.github.chabelabela.worldengine.content.DecouplerBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.gametest.RideGameTests.Deck;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.ShipAssembly;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipJoints;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.Ships;
import io.github.chabelabela.worldengine.ship.Shipyard;
import io.github.chabelabela.worldengine.ship.fly.PilotKeys;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.fly.ShipFlight;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.fly.ShipStages;
import io.github.chabelabela.worldengine.ship.fly.StagePlan;
import io.github.chabelabela.worldengine.ship.ride.HostRiders;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.github.chabelabela.worldengine.ship.sync.ShipSync;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Ships that come apart (M5c): by their decouplers, and wherever nothing holds them together any more. */
public class StageGameTests {
    private static final double FULL = ShipParts.FUEL + ShipParts.OXIDIZER;

    private static BlockState decoupler(Direction facing) {
        return WorldEngineBlocks.decoupler().defaultBlockState().setValue(DecouplerBlock.FACING, facing);
    }

    private static BlockState down() {
        return FlightGameTests.thruster(Direction.DOWN);
    }

    private static BlockState planks() {
        return Blocks.OAK_PLANKS.defaultBlockState();
    }

    private static BlockState air() {
        return Blocks.AIR.defaultBlockState();
    }

    private static Vec3 velocity(ShipRecord ship) {
        ShipMotion m = ship.orbit() == null ? ship.motion() : ship.inOrbit();
        return new Vec3(m.vx(), m.vy(), m.vz());
    }

    /** Fuel at (x, y, z) of a list of blocks, oxidizer under it and an engine under that. */
    private static void stage(Long2ObjectMap<BlockState> blocks, int x, int y, int z) {
        blocks.put(ShipCells.pack(x, y, z), WorldEngineBlocks.fuelTank().defaultBlockState());
        blocks.put(ShipCells.pack(x, y - 1, z), WorldEngineBlocks.oxidizerTank().defaultBlockState());
        blocks.put(ShipCells.pack(x, y - 2, z), down());
    }

    /**
     * A stage under the deck, from y = -2 to -4, a decoupler under it, and under that another one, from -6 to -8, that
     * is {@code more} blocks of iron heavier; the pilot's seat at (0, 0, -2).
     */
    static void rocket(Deck deck, int more) {
        Long2ObjectMap<BlockState> blocks = new Long2ObjectOpenHashMap<>();
        stage(blocks, 0, -2, 0);
        blocks.put(ShipCells.pack(0, -5, 0), decoupler(Direction.UP));
        stage(blocks, 0, -6, 0);
        for (int i = 1; i <= more; i++) {
            Direction side = Direction.from2DDataValue(i); // all around, or it would tear off sideways
            blocks.put(ShipCells.pack(side.getStepX(), -6 - (i - 1) / 4, side.getStepZ()),
                    Blocks.IRON_BLOCK.defaultBlockState());
        }
        blocks.put(ShipCells.pack(0, 0, -2), WorldEngineBlocks.controlSeat().defaultBlockState());
        blocks.forEach((cell, state) -> FlightGameTests.set(deck, ShipCells.x(cell), ShipCells.y(cell),
                ShipCells.z(cell), state));
        deck.tick(3);
    }

    /** The ship that isn't the deck's own; there must be just one. */
    private static ShipRecord other(Deck deck) {
        List<ShipRecord> others = deck.host.ships().all().stream().filter(ship -> ship != deck.ship).toList();
        deck.helper.assertTrue(others.size() == 1, "one other ship: " + others.size());
        return others.getFirst();
    }

    /** The seat over three stages, two boosters beside the lowest, and a cover on top. */
    static Long2ObjectMap<BlockState> threeStages() {
        Long2ObjectMap<BlockState> blocks = new Long2ObjectOpenHashMap<>();
        blocks.put(ShipCells.pack(0, 1, 0), planks());
        blocks.put(ShipCells.pack(0, 0, 0), WorldEngineBlocks.controlSeat().defaultBlockState());
        for (int y = -1; y >= -9; y -= 4) {
            stage(blocks, 0, y, 0);
            stage(blocks, 1, y, 0); // two abreast: their decouplers are one layer
            if (y > -9) {
                blocks.put(ShipCells.pack(0, y - 3, 0), decoupler(Direction.UP));
                blocks.put(ShipCells.pack(1, y - 3, 0), decoupler(Direction.DOWN));
            }
        }
        for (int side : new int[] {-1, 2}) {
            blocks.put(ShipCells.pack(side, -9, 0), decoupler(side < 0 ? Direction.WEST : Direction.EAST));
            stage(blocks, side < 0 ? -2 : 3, -9, 0);
        }
        blocks.put(ShipCells.pack(0, 2, 0), decoupler(Direction.UP));
        blocks.put(ShipCells.pack(0, 3, 0), Blocks.GLASS.defaultBlockState());
        return blocks;
    }

    /** The rocket that comes with the mod, whose way to the moon and back is in the guide. */
    @GameTest
    public void theMoonRocketIsReadyToFly(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ShipHost host = ShipHost.forTest(level, RideGameTests.PLOTS.getAndAdd(16), List::of, (x, y, z) -> 0);
        BlockPos pad = helper.absolutePos(new BlockPos(3, 0, 3)).above(40);
        try {
            level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack()
                    .withLevel(level).withPosition(Vec3.atBottomCenterOf(pad.west(8))).withSuppressedOutput(),
                    "function worldengine:moon_rocket");
            BlockPos core = pad.offset(0, 13, -1);
            helper.assertTrue(level.getBlockState(core).is(WorldEngineBlocks.shipCore()), "it is built");
            ShipAssembly.Result result = ShipAssembly.assemble(host, core);
            helper.assertTrue(result.ok(), "assembled: " + result.error());
            ShipRecord ship = result.ship();
            for (int t = 0; t < 5; t++) {
                host.tick();
            }
            helper.assertTrue(level.getBlockState(pad).is(Blocks.STONE), "the pad stays");
            helper.assertTrue(host.ships().all().size() == 1 && ship.parts().stages().left() == 2,
                    "two stages to drop: " + ship.parts().stages().left());
            double speed = ship.stages().stream().mapToDouble(StagePlan.Stage::speed).sum();
            helper.assertTrue(speed > 900, "it has the speed for it: " + ship.stages());
            for (int y = -7; y <= 0; y++) {
                helper.assertTrue(level.getBlockState(ship.anchor().offset(3, y, 1)).is(Blocks.LADDER), "rung " + y);
            }
        } finally {
            List.copyOf(host.ships().all()).forEach(one -> host.remove(one.id()));
            host.close();
        }
        helper.succeed();
    }

    /** A ladder goes up the side past the decoupler. Its rungs hold on to the wall, not to each other. */
    @GameTest
    public void aLadderDoesNotHoldStagesTogether(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            rocket(deck, 0);
            for (int y = -8; y <= -2; y++) {
                FlightGameTests.set(deck, 1, y, 0, Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING,
                        Direction.EAST));
            }
            deck.tick(3);
            helper.assertTrue(deck.host.ships().all().size() == 1, "one ship");
            FlightGameTests.set(deck, 0, -5, 1, Blocks.REDSTONE_BLOCK.defaultBlockState());
            deck.tick(3);
            ShipRecord stage = other(deck);
            for (int y = -8; y <= -2; y++) {
                ShipRecord has = y > -5 ? deck.ship : stage;
                // The decoupler goes with either part; its rung goes with it.
                boolean above = deck.level.getBlockState(deck.ship.anchor().offset(1, y, 0)).is(Blocks.LADDER);
                boolean wall = !deck.level.getBlockState(deck.ship.anchor().offset(0, y, 0)).isAir();
                helper.assertTrue(above == wall && (y == -5 || above == (has == deck.ship)), "rung " + y
                        + " stays on its wall: " + above + ", " + wall);
            }
            helper.assertTrue(deck.level.getEntitiesOfClass(ItemEntity.class, new AABB(
                    deck.ship.anchor()).inflate(20)).isEmpty(), "none falls off");
        }
        helper.succeed();
    }

    @GameTest
    public void stagesAreDroppedFromTheOutsideIn(GameTestHelper helper) {
        Long2ObjectMap<BlockState> blocks = threeStages();
        ShipStages stages = ShipStages.of(blocks);
        helper.assertTrue(stages.left() == 4, "four times: " + stages.left());
        List<ShipStages.Shot> boosters = stages.next();
        helper.assertTrue(boosters.stream().map(ShipStages.Shot::cell).collect(Collectors.toSet()).equals(
                Set.of(ShipCells.pack(-1, -9, 0), ShipCells.pack(2, -9, 0))), "the boosters first: "
                + boosters);
        // They let go on the side of what stays.
        helper.assertTrue(boosters.stream().allMatch(shot -> shot.side()
                == (ShipCells.x(shot.cell()) < 0 ? Direction.EAST : Direction.WEST)), "with their decouplers");
        helper.assertTrue(stages.with(ShipCells.pack(-1, -9, 0)).size() == 1, "a signal fires one of them alone");
        helper.assertTrue(stages.with(ShipCells.pack(0, -4, 0)).size() == 2, "and with a whole layer all of it");
        for (int y : new int[] {-3, -7, -11}) {
            helper.assertTrue(stages.waits(ShipCells.pack(0, y, 0)) == (y != -11), "those above others wait: " + y);
        }
        helper.assertTrue(!stages.waits(ShipCells.pack(-2, -11, 0)), "the boosters burn along");
        int[] numbers = {stages.number(ShipCells.pack(0, -1, 0)), stages.number(ShipCells.pack(0, -5, 0)),
            stages.number(ShipCells.pack(0, -9, 0)), stages.number(ShipCells.pack(-2, -9, 0)),
            stages.number(ShipCells.pack(3, -9, 0))};
        helper.assertTrue(Arrays.stream(numbers).distinct().count() == 5, "each with tanks of its own: "
                + Arrays.toString(numbers));
        helper.assertTrue(stages.number(ShipCells.pack(0, -11, 0)) == numbers[2]
                && stages.number(ShipCells.pack(0, -10, 0)) == numbers[2], "engine and tanks");

        // One after the other, as the ship is without what was dropped.
        String order = "";
        while (stages.left() > 0) {
            for (ShipStages.Shot shot : stages.next()) {
                blocks.put(shot.cell(), blocks.get(shot.cell()).setValue(DecouplerBlock.FACING, shot.side())
                        .setValue(DecouplerBlock.FIRED, true));
            }
            order += stages.next().stream().map(shot -> " " + ShipCells.y(shot.cell())).sorted().distinct()
                    .collect(Collectors.joining()) + ";";
            var parts = ShipJoints.parts(blocks,
                    ShipJoints::joined);
            int stays = parts.get(ShipCells.pack(0, 0, 0));
            blocks.keySet().removeIf(cell -> parts.get(cell) != stays);
            stages = ShipStages.of(blocks);
        }
        helper.assertTrue(order.equals(" -9; -8; -4; 2;"), "boosters, both stages, then the cover: " + order);
        helper.assertTrue(blocks.size() == 8, "what is left is the top: " + blocks.keySet().size());
        helper.succeed();
    }

    @GameTest
    public void thePilotDropsAStage(GameTestHelper helper) {
        for (boolean threaded : new boolean[] {false, true}) {
            try (Deck deck = new Deck(helper, false, threaded)) {
                rocket(deck, 4);
                FlightGameTests.set(deck, 1, -5, 0, Blocks.CHEST.defaultBlockState());
                BlockPos chest = deck.ship.anchor().offset(1, -5, 0);
                ((ChestBlockEntity) deck.level.getBlockEntity(chest)).setItem(5, new ItemStack(Items.DIAMOND, 7));
                deck.tick(2);
                ServerPlayer player = FlightGameTests.aboard(deck, 1.5, 0, -1.5);
                SeatEntity seat = FlightGameTests.sit(deck, player);
                try {
                    ShipParts parts = deck.ship.parts();
                    helper.assertTrue(parts.stages().left() == 1 && parts.lit().size() == 1
                            && parts.lit().getFirst().y() == -8, "the lower engine burns: " + parts.lit());
                    seat.press(new PilotKeys(PilotKeys.MORE_THROTTLE));
                    waitFor(deck, 25);
                    double upper = deck.ship.propellant().usable(ShipParts.bit(parts.stages().number(
                            ShipCells.pack(0, -2, 0))));
                    double lower = deck.ship.propellant().usable(ShipParts.bit(parts.stages().number(
                            ShipCells.pack(0, -6, 0))));
                    helper.assertTrue(Math.abs(upper - FULL) < 1 && lower < 0.8 * FULL, "only the lower tanks empty: "
                            + upper + ", " + lower);
                    seat.press(PilotKeys.NONE);
                    waitFor(deck, 2);
                    deck.motion(null, 3, 20, 0, 0);
                    waitFor(deck, 3);
                    seat.press(new PilotKeys(PilotKeys.CUT));
                    waitFor(deck, 3);
                    double mass = deck.ship.mass().mass();
                    Vec3 momentum = velocity(deck.ship).scale(mass);
                    int count = deck.ship.blockCount();
                    double left = deck.ship.propellant().usable(2) + deck.ship.propellant().usable(1);
                    Vec3 stern = deck.at(0.5, -7.5, 0.5);
                    Vec3 bow = deck.at(0.5, 0.5, 0.5);

                    seat.press(new PilotKeys(PilotKeys.STAGE));
                    for (int t = 0; deck.host.ships().all().size() < 2; t++) {
                        helper.assertTrue(t < 4, "it comes apart");
                        waitFor(deck, 1);
                        stern = stern.add(velocity(deck.ship).scale(0.05));
                        bow = bow.add(velocity(deck.ship).scale(0.05));
                    }
                    ShipRecord stage = other(deck);
                    helper.assertTrue(SeatEntity.of(player) == seat && seat.ship() == deck.ship
                            && Riding.ship(player) == deck.ship.id(), "the pilot flies on");
                    helper.assertTrue(stage.blockCount() == 9 && deck.ship.blockCount() == count - 9,
                            "the stage has what is below: " + stage.blockCount());
                    deck.near(stage.frame().toWorld(new Vec3(0.5, -7.5, 0.5)), stern, 0.12, "it is where it was");
                    deck.near(deck.at(0.5, 0.5, 0.5), bow, 0.12, "and so is the rest");
                    helper.assertTrue(Math.abs(stage.mass().mass() + deck.ship.mass().mass() - mass) < 50,
                            "nothing is lost: " + stage.mass().mass() + " + " + deck.ship.mass().mass() + " of " + mass);
                    Vec3 sum = velocity(stage).scale(stage.mass().mass()).add(velocity(deck.ship).scale(
                            deck.ship.mass().mass()));
                    helper.assertTrue(sum.distanceTo(momentum) < 1e-3 * momentum.length(), "nor momentum: " + sum + ", "
                            + momentum);
                    double apart = velocity(deck.ship).y - velocity(stage).y;
                    helper.assertTrue(apart > 0.5 && apart < 1.7, "they go apart: " + apart);
                    helper.assertTrue(Math.abs(stage.propellant().usable() + deck.ship.propellant().usable() - left) < 1
                            && Math.abs(deck.ship.propellant().usable() - FULL) < 1, "each with its tanks: "
                            + stage.propellant().usable() + ", " + deck.ship.propellant().usable());
                    BlockPos moved = stage.anchor().offset(1, -5, 0);
                    helper.assertTrue(deck.level.getBlockEntity(moved) instanceof ChestBlockEntity there
                            && there.getItem(5).is(Items.DIAMOND) && there.getItem(5).getCount() == 7
                            && deck.level.getBlockState(chest).isAir(), "with all that is in it");
                    BlockState fired = deck.level.getBlockState(stage.anchor().offset(0, -5, 0));
                    helper.assertTrue(fired.getValue(DecouplerBlock.FIRED) && fired.getValue(DecouplerBlock.FACING)
                            == Direction.UP, "the decoupler falls with it: " + fired);
                    waitFor(deck, 20);
                    double gap = deck.at(0, -4, 0).y - stage.frame().toWorld(new Vec3(0, -4, 0)).y;
                    helper.assertTrue(gap > 0.4 && gap < 3.5, "and they go on doing so: " + gap);
                    helper.assertTrue(parts.lit().size() == 1 && parts.lit().getFirst().y() == -4
                            && parts.stages().left() == 0, "now the upper engine burns");
                    double slow = velocity(deck.ship).y;
                    seat.press(new PilotKeys(PilotKeys.MORE_THROTTLE));
                    waitFor(deck, 25);
                    helper.assertTrue(velocity(deck.ship).y > slow + 3 && deck.ship.propellant().usable() < 0.9 * FULL
                            && !stage.burns(), "with its own tanks: " + velocity(deck.ship));
                    seat.press(new PilotKeys(PilotKeys.STAGE));
                    waitFor(deck, 3);
                    helper.assertTrue(deck.host.ships().all().size() == 2, "nothing more to drop");

                    // Both are saved, and there again when the world is opened again.
                    var json = ShipRecord.CODEC.encodeStart(JsonOps.INSTANCE, stage).getOrThrow();
                    ShipRecord loaded = ShipRecord.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
                    helper.assertTrue(loaded.plot() == stage.plot() && loaded.blockCount() == 9 && Math.abs(
                            loaded.propellant().usable(0) - stage.propellant().usable(0)) < 1, "the stage is saved");
                } finally {
                    FlightGameTests.leave(player);
                }
            }
        }
        helper.succeed();
    }

    /** {@code count} ticks, each as long as the physics needs for it: some of these tests have it on its own thread. */
    private static void waitFor(Deck deck, int count) {
        for (int t = 0; t < count; t++) {
            deck.tick(1);
            deck.host.settle();
        }
    }

    @GameTest
    public void whatIsSawnOffIsAShipOfItsOwn(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            deck.motion(RideGameTests.roll(30), 2, 1, 0, 0.3);
            deck.tick(5);
            // All of the row beside the wall but one block, then that too.
            for (int z = -3; z <= 2; z++) {
                FlightGameTests.set(deck, 2, -1, z, air());
                deck.tick(1);
            }
            helper.assertTrue(deck.host.ships().all().size() == 1, "one block holds the wall");
            Vec3 corner = deck.at(3, 0, 0);
            FlightGameTests.set(deck, 2, -1, 3, air());
            deck.tick(1);
            ShipRecord wall = other(deck);
            helper.assertTrue(wall.blockCount() == 28 && deck.ship.blockCount() == 36, "the wall and what it stands on: "
                    + wall.blockCount() + ", " + deck.ship.blockCount());
            deck.near(wall.frame().toWorld(new Vec3(3, 0, 0)), corner, 0.2, "where it was");
            // As they were one: the wall's middle moves on as that point did.
            ShipMotion m = deck.ship.motion();
            Vec3 spin = new Vec3(m.wx(), m.wy(), m.wz());
            Vec3 off = wall.frame().toWorld(new Vec3(wall.mass().cx(), wall.mass().cy(), wall.mass().cz()))
                    .subtract(deck.at(deck.ship.mass().cx(), deck.ship.mass().cy(), deck.ship.mass().cz()));
            Vec3 wanted = velocity(deck.ship).add(spin.cross(off));
            helper.assertTrue(velocity(wall).distanceTo(wanted) < 0.02, "it moves on: " + velocity(wall) + ", " + wanted);
            deck.tick(40);
            helper.assertTrue(!wall.box().equals(deck.ship.box()) && wall.box().minX == 3 && deck.ship.box().maxX == 2,
                    "each with a box of its own: " + wall.box() + ", " + deck.ship.box());

            // A few loose blocks are no ship.
            FlightGameTests.set(deck, 0, 1, 0, planks());
            FlightGameTests.set(deck, 0, 2, 0, planks());
            deck.tick(2);
            FlightGameTests.set(deck, 0, 1, 0, air());
            deck.tick(2);
            helper.assertTrue(deck.host.ships().all().size() == 2 && deck.ship.blockCount() == 36, "a crumb");
            List<ItemEntity> items = deck.level.getEntitiesOfClass(ItemEntity.class, deck.ship.worldBox().inflate(4));
            helper.assertTrue(items.size() == 1 && items.getFirst().getItem().is(Items.OAK_PLANKS), "is an item: "
                    + items);
            items.forEach(ItemEntity::discard);
        }
        helper.succeed();
    }

    @GameTest
    public void takingBlocksAwayWhereOthersHoldChangesNothing(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            // From the middle of the deck, its edge and the wall, one by one and several at once.
            for (int[][] at : new int[][][] {{{1, -1, 1}}, {{-3, -1, 0}}, {{3, 1, 0}}, {{-1, -1, -2}, {-1, -1, -1}},
                {{-3, -1, -3}, {-2, -1, -3}, {-3, -1, -2}}}) {
                for (int[] cell : at) {
                    FlightGameTests.set(deck, cell[0], cell[1], cell[2], air());
                }
                deck.tick(2);
                helper.assertTrue(deck.host.ships().all().size() == 1, "still one ship");
            }
            helper.assertTrue(deck.ship.blockCount() == 71 - 8, "of all other blocks: " + deck.ship.blockCount());
        }
        helper.succeed();
    }

    @GameTest
    public void aSignalFiresADecoupler(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            // A layer of two beside the deck, with something on them, and one with a signal already.
            for (int z = 0; z <= 1; z++) {
                FlightGameTests.set(deck, -4, -1, z, decoupler(Direction.WEST));
                for (int x = -7; x <= -5; x++) {
                    FlightGameTests.set(deck, x, -1, z, planks());
                }
            }
            deck.tick(3);
            FlightGameTests.set(deck, -4, 0, 0, Blocks.REDSTONE_BLOCK.defaultBlockState());
            deck.tick(3);
            ShipRecord stage = other(deck);
            helper.assertTrue(stage.blockCount() == 9, "both let go, with the signal: " + stage.blockCount());
            helper.assertTrue(velocity(stage).x < -0.1 && velocity(deck.ship).x > 0, "to the side: " + velocity(stage)
                    + ", " + velocity(deck.ship));
        }
        helper.succeed();
    }

    @GameTest
    public void whatFloatsBesideAStageGoesWithIt(GameTestHelper helper) {
        OrbitGameTests.Day day = new OrbitGameTests.Day();
        try (Deck deck = OrbitGameTests.deck(helper, day, true)) {
            for (int z = -1; z <= 1; z++) {
                FlightGameTests.set(deck, -4, -1, z, decoupler(Direction.WEST));
            }
            for (BlockPos pos : BlockPos.betweenClosed(-9, -1, -3, -5, -1, 3)) {
                FlightGameTests.set(deck, pos.getX(), pos.getY(), pos.getZ(), planks());
            }
            deck.host.putInOrbit(deck.ship.id(), 0, new ShipMotion(Planets.HOME.radius() + 5_000, 0, 0, 0, 0, 0, 1, 0, 0,
                    -250, 0, 0, 0));
            OrbitGameTests.tick(deck, day, 3);
            Vec3 place = new Vec3(-7, 3, 0);
            Vec3 other = new Vec3(1, 3, 0);
            ServerPlayer goes = RideGameTests.player(helper, deck.at(place.x, place.y, place.z));
            ServerPlayer stays = RideGameTests.player(helper, deck.at(other.x, other.y, other.z));
            ItemEntity item = new ItemEntity(deck.level, 0, 0, 0, new ItemStack(Items.STICK), 0, 0, 0);
            item.setPos(deck.at(-8, 4, 1));
            deck.level.addFreshEntity(item);
            ShipSyncGameTests.Viewer viewer = OrbitGameTests.viewer(deck, goes);
            try {
                OrbitGameTests.tick(deck, day, ShipSync.TRACK_TICKS + 5); // until they are sent the ship
                helper.assertTrue(viewer.copies.containsKey(deck.ship.id()), "the viewer has the ship");
                viewer.received.clear();
                helper.assertTrue(Riding.ship(goes) == 0 && Riding.ship(stays) == 0, "the players are not aboard");
                Vec3 before = goes.position();
                Vec3 lay = deck.ship.frame().toShip(item.position());
                ShipFlight.fire(deck.level, deck.ship, deck.ship.parts().stages().next());
                OrbitGameTests.tick(deck, day, 1);
                ShipRecord raft = other(deck);
                deck.near(raft.frame().toShip(goes.position()), place, 1e-6, "the player is beside the raft");
                deck.near(deck.ship.frame().toShip(stays.position()), other, 1e-6, "and the other beside the ship");
                deck.near(raft.frame().toShip(item.position()), lay, 0.05, "the item, too, is where it was");
                ShipPayloads.Parted word = (ShipPayloads.Parted) viewer.received.get(indexOf(viewer.received,
                        ShipPayloads.Parted.class));
                helper.assertTrue(Arrays.stream(word.riders()).boxed().collect(Collectors.toSet()).equals(
                        Set.of(goes.getId(), item.getId())), "their clients hear: " + Arrays.toString(word.riders()));
                // A step from before their client heard is one beside the raft.
                RideGameTests.send(goes, 0, null, before.add(0.1, 0, 0));
                deck.near(raft.frame().toShip(goes.position()), place.add(0.1, 0, 0), 1e-6, "they float on");
                HostRiders.followed(goes);
                RideGameTests.send(goes, 0, null, raft.frame().toWorld(place));
                deck.near(raft.frame().toShip(goes.position()), place, 1e-6, "and from then on where they say");
            } finally {
                item.discard();
                FlightGameTests.leave(goes);
                FlightGameTests.leave(stays);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void everyoneStaysWithWhatTheyAreAboard(GameTestHelper helper) {
        OrbitGameTests.Day day = new OrbitGameTests.Day();
        for (boolean orbit : new boolean[] {false, true}) {
            try (ShipSeamGameTests.Ground loaded = ShipSeamGameTests.Ground.at(helper.getLevel(), OrbitGameTests.X,
                    OrbitGameTests.Z); Deck deck = OrbitGameTests.deck(helper, day, orbit)) {
                // A second deck beside the first, held by three decouplers.
                for (int z = -1; z <= 1; z++) {
                    FlightGameTests.set(deck, -4, -1, z, decoupler(Direction.WEST));
                }
                for (BlockPos pos : BlockPos.betweenClosed(-9, -1, -3, -5, -1, 3)) {
                    FlightGameTests.set(deck, pos.getX(), pos.getY(), pos.getZ(), planks());
                }
                OrbitGameTests.put(deck, OrbitGameTests.X, LevelShape.SEA_LEVEL + 1_000, OrbitGameTests.Z,
                        RideGameTests.roll(0), Vec3.ZERO, 0);
                OrbitGameTests.tick(deck, day, 3);
                Pig stays = deck.pig(deck.at(-1, 0, -2));
                Pig goes = deck.pig(deck.at(-6, 0, 1));
                ServerPlayer player = RideGameTests.player(helper, deck.at(-7, 0, -1));
                ShipSyncGameTests.Viewer viewer = OrbitGameTests.viewer(deck, player);
                try {
                    Vec3 place = new Vec3(-7, 0, -1);
                    RideGameTests.send(player, deck.ship.id(), place, player.position());
                    if (orbit) {
                        OrbitGameTests.tick(deck, day, 2, stays, goes);
                        double radius = Planets.HOME.radius() + 5_000;
                        deck.host.putInOrbit(deck.ship.id(), 0, new ShipMotion(radius, 0, 0, 0, 0, 0, 1, 0, 0, -250,
                                0.02, 0.05, 0));
                    }
                    OrbitGameTests.tick(deck, day, 12, stays, goes);
                    helper.assertTrue(Riding.ship(stays) == deck.ship.id() && Riding.ship(goes) == deck.ship.id()
                            && Riding.ship(player) == deck.ship.id(), "all are aboard one ship");
                    Vec3 hers = deck.place(goes);
                    viewer.received.clear();
                    helper.assertTrue(deck.ship.parts().stages().left() == 1, "there is one to drop");
                    ShipFlight.fire(deck.level, deck.ship,
                            deck.ship.parts().stages().next());
                    OrbitGameTests.tick(deck, day, 1, stays, goes);
                    ShipRecord raft = other(deck);
                    helper.assertTrue(Riding.ship(stays) == deck.ship.id() && Riding.ship(goes) == raft.id()
                            && Riding.ship(player) == raft.id(), "now each aboard their own: " + Riding.ship(stays) + ", "
                            + Riding.ship(goes) + ", " + Riding.ship(player));
                    deck.near(raft.frame().toShip(goes.position()), hers, 0.05, "the pig stands where it stood");
                    deck.near(raft.frame().toShip(player.position()), place, 1e-6, "and so does the player");
                    if (orbit) {
                        helper.assertTrue(Shipyard.plotAt(goes.getBlockX(), goes.getBlockZ()) == raft.plot()
                                && Shipyard.plotAt(player.getBlockX(), player.getBlockZ()) == raft.plot(),
                                "in the raft's plot");
                        helper.assertTrue(raft.orbit() != null && deck.ship.orbit() != null, "both in orbit");
                        Vec3 off = spaceOf(raft, new Vec3(-4, -0.5, 0.5)).subtract(spaceOf(deck.ship, new Vec3(-4, -0.5,
                                0.5)));
                        helper.assertTrue(off.length() < 0.15, "side by side in space: " + off);
                    }
                    List<CustomPacketPayload> told = viewer.received;
                    int start = indexOf(told, ShipPayloads.Start.class);
                    int parted = indexOf(told, ShipPayloads.Parted.class);
                    int edits = -1;
                    for (int i = parted; i < told.size(); i++) {
                        edits = told.get(i) instanceof ShipPayloads.Edits e && e.id() == deck.ship.id()
                                && e.positions().length > 30 ? i : edits;
                    }
                    helper.assertTrue(start >= 0 && parted > start && edits > parted, "told in order: " + start + ", "
                            + parted + ", " + edits + " of " + told.stream().map(one -> one.type().id().getPath()
                                    + (one instanceof ShipPayloads.Edits e ? e.id() + ":" + e.positions().length : ""))
                                    .toList());
                    // The next word of where it is may take a while: until then the client shows it there, with its
                    // player.
                    ShipPayloads.Poses poses = (ShipPayloads.Poses) told.subList(start, parted).stream()
                            .filter(ShipPayloads.Poses.class::isInstance).findFirst().orElseThrow();
                    helper.assertTrue(poses.ids().length == 1 && poses.ids()[0] == raft.id(), "and where it is");
                    ShipRecord there = orbit ? raft : deck.ship;
                    double away = new Vec3(poses.positions()[0], poses.positions()[1], poses.positions()[2])
                            .distanceTo(new Vec3(there.motion().x(), there.motion().y(), there.motion().z()));
                    helper.assertTrue(away < 1, "at its own plot in orbit, else where the whole was: " + away);
                    ShipPayloads.Parted word = (ShipPayloads.Parted) told.get(parted);
                    helper.assertTrue(word.ship() == deck.ship.id() && word.piece() == raft.id()
                            && Arrays.stream(word.riders()).boxed().collect(Collectors.toSet()).equals(
                                    Set.of(goes.getId(), player.getId())), "and who is aboard");
                    for (ShipRecord ship : List.of(deck.ship, raft)) {
                        helper.assertTrue(viewer.copies.get(ship.id()).hash()
                                == deck.host.sync().copyOf(ship.id()).hash(), "the client has both right");
                    }

                    // What the client says before it has heard is of the whole ship.
                    RideGameTests.send(player, deck.ship.id(), place.add(0.1, 0, 0), player.position());
                    helper.assertTrue(Riding.ship(player) == raft.id(), "they stay aboard the raft");
                    HostRiders.followed(player);
                    for (int t = 0; t < 30; t++) {
                        RideGameTests.send(player, raft.id(), place, player.position());
                        deck.host.settle(); // physics on a thread of its own may be late on a busy machine
                        OrbitGameTests.tick(deck, day, 1, stays, goes);
                    }
                    helper.assertTrue(Riding.ship(stays) == deck.ship.id() && Riding.ship(goes) == raft.id()
                            && Riding.ship(player) == raft.id(), "and stay there");
                    double gap = orbit ? spaceOf(raft, new Vec3(-4, -0.5, 0.5)).distanceTo(spaceOf(deck.ship,
                            new Vec3(-4, -0.5, 0.5))) : deck.at(-4, 0, 0).distanceTo(raft.frame().toWorld(new Vec3(-4, 0,
                                    0)));
                    helper.assertTrue(gap > 0.7 && gap < 4, "they drift apart: " + gap);
                } finally {
                    stays.discard();
                    goes.discard();
                    FlightGameTests.leave(player);
                }
            }
        }
        helper.succeed();
    }

    /** Where in space the place {@code at} of {@code ship}, which is in orbit, is. */
    private static Vec3 spaceOf(ShipRecord ship, Vec3 at) {
        ShipMotion m = ship.inOrbit();
        Vec3 off = at.subtract(ship.mass().cx(), ship.mass().cy(), ship.mass().cz());
        return new ShipFrame(m.x(), m.y(), m.z(), m.qx(), m.qy(), m.qz(),
                m.qw()).toWorld(off);
    }

    private static int indexOf(List<CustomPacketPayload> told, Class<?> type) {
        for (int i = 0; i < told.size(); i++) {
            if (type.isInstance(told.get(i))) {
                return i;
            }
        }
        return -1;
    }

    /** A server that starts again has both parts, each with the stages it has left. */
    @GameTest
    public void stagesAreKnownAgainAfterARestart(GameTestHelper helper) {
        try (Deck deck = new Deck(helper)) {
            rocket(deck, 0);
            Ships ships = deck.host.ships();
            deck.stop();
            try (ShipHost again = ShipHost.reloadForTest(deck.level, ships)) {
                ShipRecord ship = ships.get(deck.ship.id());
                helper.assertTrue(ship.parts().stages().left() == 1 && ship.parts().lit().size() == 1, "known at once");
                again.tick();
                ShipFlight.fire(deck.level, ship,
                        ship.parts().stages().next());
                again.tick();
                helper.assertTrue(ships.all().size() == 2 && ship.parts().stages().left() == 0, "and it comes apart");
                List.copyOf(ships.all()).forEach(one -> again.remove(one.id()));
            }
        }
        helper.succeed();
    }
}
