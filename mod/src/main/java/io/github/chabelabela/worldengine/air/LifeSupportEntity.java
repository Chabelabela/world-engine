package io.github.chabelabela.worldengine.air;

import io.github.chabelabela.worldengine.content.LifeSupportBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** What a Life Support knows of the room it is in. It looks around once a second, and less often while that is open. */
public final class LifeSupportEntity extends BlockEntity {
    private static final int EVERY = 20;
    private static final int OPEN_EVERY = 40;
    /** So many puffs show the way out at most. */
    private static final int PUFFS = 48;

    private Room room = Room.NONE;
    private long next = Long.MIN_VALUE;

    public LifeSupportEntity(BlockPos pos, BlockState state) {
        super(WorldEngineBlocks.lifeSupportEntity(), pos, state);
    }

    /** The room as it was when the machine last looked. */
    public Room room() {
        return room;
    }

    /** One server tick. */
    public static void tick(Level level, BlockPos pos, BlockState state, LifeSupportEntity machine) {
        if (level instanceof ServerLevel server && server.getGameTime() >= machine.next) {
            machine.look(server);
        }
    }

    /** Looks around now. */
    public Room look(ServerLevel level) {
        boolean first = next == Long.MIN_VALUE;
        room = Room.of(level, getBlockPos(), getBlockState().getValue(LifeSupportBlock.FACING));
        // Not all in the same tick, though a ship's come to be in one.
        next = level.getGameTime() + (room.open() ? OPEN_EVERY : EVERY)
                - (first ? Math.floorMod(getBlockPos().hashCode(), EVERY) : 0);
        Air.starts(level, this);
        if (room.open() == getBlockState().getValue(LifeSupportBlock.LIT)) {
            level.setBlock(getBlockPos(), getBlockState().setValue(LifeSupportBlock.LIT, !room.open()),
                    net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
        }
        return room;
    }

    /** Shows the way the air gets out by, with puffs all along it. */
    public void show(ServerLevel level) {
        List<BlockPos> way = room.way();
        int step = Math.max(1, way.size() / PUFFS);
        for (int n = 0; n < way.size(); n += step) {
            Vec3 at = Plots.toWorld(level, Vec3.atCenterOf(way.get(n)));
            level.sendParticles(ParticleTypes.CLOUD, at.x, at.y, at.z, 2, 0.1, 0.1, 0.1, 0);
        }
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (level instanceof ServerLevel server) {
            Air.stops(server, this);
        }
    }

    @Override
    public void clearRemoved() {
        super.clearRemoved();
        next = Long.MIN_VALUE;
    }
}
