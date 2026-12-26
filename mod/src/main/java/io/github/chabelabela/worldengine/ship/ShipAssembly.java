package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.nativebridge.ShipBlocks;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.storage.TagValueInput;

/**
 * Turns a structure into a ship: everything joined to a block through shared faces, except air, fluids and the
 * ground it stands on ({@link #NOT_SHIP}), moves into a new {@link Shipyard} plot, and the {@link ShipHost} adds it
 * to the physics world where it stood. Water it holds goes along, and the sea closes behind it ({@link ShipLaunch}).
 */
public final class ShipAssembly {
    /** Blocks never taken into a ship: the natural ground a structure is built on. */
    public static final TagKey<Block> NOT_SHIP = TagKey.create(Registries.BLOCK, WorldEngineMod.id("not_ship"));
    /** Copies keep their state as it is: no neighbour or shape updates. */
    static final int PLACE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    /** Originals go without drops, spilled contents or neighbour updates. */
    static final int REMOVE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS
            | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS;

    /** A new ship, or why there is none. */
    public record Result(ShipRecord ship, String error) {
        public boolean ok() {
            return ship != null;
        }
    }

    private ShipAssembly() {
    }

    /** True if {@code state} may be part of a ship. */
    public static boolean isShipBlock(BlockState state) {
        return !state.isAir() && !state.is(NOT_SHIP) && !(state.getBlock() instanceof LiquidBlock);
    }

    /** Assembles the structure that {@code start} is part of; its corner becomes the ship's origin. */
    public static Result assemble(ShipHost host, BlockPos start) {
        ServerLevel level = host.level();
        boolean[] unloaded = {false};
        FloodFill.Result found = FloodFill.fill(start.getX(), start.getY(), start.getZ(), (x, y, z) -> {
            BlockPos pos = new BlockPos(x, y, z);
            if (!level.isLoaded(pos)) {
                unloaded[0] = true;
                return false;
            }
            return Shipyard.plotAt(x, z) < 0 && isShipBlock(level.getBlockState(pos));
        }, ShipBlocks.MAX_BLOCKS);
        if (found.blocks().isEmpty()) {
            return failure("There is nothing to assemble at " + start.toShortString());
        }
        if (found.tooMany()) {
            return failure(String.format(Locale.ROOT, "More than %,d blocks are joined to it: is it touching the "
                    + "ground or a building?", ShipBlocks.MAX_BLOCKS));
        }
        if (unloaded[0]) {
            return failure("The structure reaches into chunks that aren't loaded");
        }
        int[] min = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] max = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        List<BlockPos> sources = new ArrayList<>(found.blocks().size());
        for (FloodFill.Pos p : found.blocks()) {
            int[] d = {p.x() - start.getX(), p.y() - start.getY(), p.z() - start.getZ()};
            for (int i = 0; i < 3; i++) {
                min[i] = Math.min(min[i], d[i]);
                max[i] = Math.max(max[i], d[i]);
            }
            sources.add(new BlockPos(p.x(), p.y(), p.z()));
        }
        if (!Shipyard.fits(min[0], min[2]) || !Shipyard.fits(max[0], max[2])) {
            return failure(String.format(Locale.ROOT, "It is wider than a ship's %d-block plot", Shipyard.PLOT_SIZE));
        }
        if (sources.stream().noneMatch(pos -> BlockShapes.collides(level, pos, level.getBlockState(pos)))) {
            return failure("None of its blocks has anything to collide with");
        }
        ShipRecord ship = host.ships().create(start.getY(), min, max, sources.size(),
                ShipMotion.at(start.getX(), start.getY(), start.getZ()));
        ShipLaunch launch = new ShipLaunch(level, new BoundingBox(start.getX() + min[0], start.getY() + min[1],
                start.getZ() + min[2], start.getX() + max[0], start.getY() + max[1], start.getZ() + max[2]), start);
        ship.setWater(launch.water());
        BlockPos anchor = ship.anchor();
        try {
            for (BlockPos source : sources) {
                copy(level, source, anchor.offset(source.getX() - start.getX(), source.getY() - start.getY(),
                        source.getZ() - start.getZ()));
            }
        } catch (RuntimeException e) {
            host.clearPlot(ship);
            host.ships().remove(ship.id());
            throw e;
        }
        if (!host.add(ship)) {
            host.clearPlot(ship);
            return failure("None of its blocks has anything to collide with in its plot");
        }
        // A client must have the ship by the time it hears that the blocks are gone, or whoever stands on them falls.
        host.sync().sendAdded();
        for (BlockPos source : sources) {
            level.setBlock(source, Blocks.AIR.defaultBlockState(), REMOVE_FLAGS);
        }
        launch.close();
        return new Result(ship, null);
    }

    /** Puts a copy of the block at {@code source}, with all that is in it but water, at {@code target}. */
    private static void copy(ServerLevel level, BlockPos source, BlockPos target) {
        BlockEntity entity = level.getBlockEntity(source);
        HolderLookup.Provider registries = level.registryAccess();
        CompoundTag data = entity == null ? null : entity.saveWithFullMetadata(registries);
        level.setBlock(target, dry(level.getBlockState(source)), PLACE_FLAGS);
        BlockEntity copy = data == null ? null : level.getBlockEntity(target);
        if (copy != null) {
            copy.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, data));
            copy.setChanged();
        }
    }

    /** Moves the blocks at {@code cells}, packed places in a ship, from the plot with {@code anchor} to another. */
    static void move(ServerLevel level, LongSet cells, BlockPos anchor, BlockPos to) {
        for (long cell : cells) {
            copy(level, anchor.offset(ShipCells.x(cell), ShipCells.y(cell), ShipCells.z(cell)),
                    to.offset(ShipCells.x(cell), ShipCells.y(cell), ShipCells.z(cell)));
        }
        for (long cell : cells) {
            level.setBlock(anchor.offset(ShipCells.x(cell), ShipCells.y(cell), ShipCells.z(cell)),
                    Blocks.AIR.defaultBlockState(), REMOVE_FLAGS);
        }
    }

    /** {@code state} without the water in its block: what is aboard isn't kept in blocks. */
    static BlockState dry(BlockState state) {
        return state.getValueOrElse(BlockStateProperties.WATERLOGGED, false)
                ? state.setValue(BlockStateProperties.WATERLOGGED, false) : state;
    }

    private static Result failure(String why) {
        return new Result(null, why);
    }
}
