package io.github.chabelabela.worldengine.ship.ride;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A ship's blocks as {@link ShipCollider} takes them, read from its plot: on the client from the plot chunks its ships
 * keep. {@code context} is who asks, since scaffolding and powder snow collide with some and not with others.
 */
public record PlotBlocks(Level level, RideShip ship, CollisionContext context) implements ShipCollider.Blocks {
    /** The blocks of {@code ship} as {@code entity}, standing at {@code plotY} of its plot, collides with them. */
    public static PlotBlocks of(RideShip ship, Entity entity, double plotY) {
        return new PlotBlocks(entity.level(), ship, new Standing(entity, plotY));
    }

    /** {@code entity} as vanilla's shapes see it, but with its feet in the plot rather than in the world. */
    private static final class Standing extends EntityCollisionContext {
        Standing(Entity entity, double plotY) {
            super(entity.isDescending(), false, plotY,
                    entity instanceof LivingEntity living ? living.getMainHandItem() : ItemStack.EMPTY, false, entity);
        }
    }

    /** Takes the block at {@code pos} of the plot and its collision shape in the ship's frame. */
    @FunctionalInterface
    interface Visitor {
        void visit(BlockPos pos, VoxelShape shape);
    }

    @Override
    public List<VoxelShape> in(AABB area) {
        List<VoxelShape> shapes = new ArrayList<>();
        forEach(area, (pos, shape) -> shapes.add(shape));
        return shapes;
    }

    /** Visits every block whose collision shape may touch {@code area}. {@code pos} changes from one to the next. */
    void forEach(AABB area, Visitor visitor) {
        AABB box = ship.box();
        // One block further each way: a fence is taller than its block.
        int x0 = Math.max(Mth.floor(area.minX) - 1, (int) box.minX);
        int y0 = Math.max(Mth.floor(area.minY) - 1, (int) box.minY);
        int z0 = Math.max(Mth.floor(area.minZ) - 1, (int) box.minZ);
        int x1 = Math.min(Mth.floor(area.maxX) + 1, (int) box.maxX - 1);
        int y1 = Math.min(Mth.floor(area.maxY) + 1, (int) box.maxY - 1);
        int z1 = Math.min(Mth.floor(area.maxZ) + 1, (int) box.maxZ - 1);
        BlockPos anchor = ship.anchor();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    pos.set(anchor.getX() + x, anchor.getY() + y, anchor.getZ() + z);
                    BlockState state = level.getBlockState(pos);
                    if (state.isAir()) {
                        continue;
                    }
                    boolean within = x + 1 > area.minX && x < area.maxX && y + 1 > area.minY && y < area.maxY
                            && z + 1 > area.minZ && z < area.maxZ;
                    if (!within && !state.hasLargeCollisionShape()) {
                        continue;
                    }
                    VoxelShape shape = context.getCollisionShape(state, level, pos);
                    if (!shape.isEmpty()) {
                        visitor.visit(pos, shape.move(x, y, z));
                    }
                }
            }
        }
    }
}
