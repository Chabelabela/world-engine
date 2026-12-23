package io.github.chabelabela.worldengine.ship.ride;

import java.util.Collection;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Rays through a level that has ships: what a player looks at, what an arrow hits, whether a mob sees its target, how
 * far back the camera may go. Each ship near the ray is hit in its own frame.
 */
public final class ShipAim {
    private ShipAim() {
    }

    /** What {@code ray} hits first, a ship's block ({@link ShipHit}) or {@code world}, vanilla's hit in the world. */
    public static BlockHitResult clip(Level level, ClipContext ray, BlockHitResult world) {
        Collection<? extends RideShip> ships = RideShips.in(level);
        if (ships.isEmpty()) {
            return world;
        }
        Vec3 from = ray.getFrom();
        BlockHitResult nearest = world;
        double distance = world.getType() == HitResult.Type.MISS ? Double.MAX_VALUE
                : world.getLocation().distanceToSqr(from);
        for (RideShip ship : ships) {
            if (!ship.known()) {
                continue;
            }
            ShipFrame frame = ship.aimFrame();
            Vec3 start = frame.toShip(from);
            Vec3 end = frame.toShip(ray.getTo());
            AABB box = ship.box().inflate(1); // a fence is taller than its block
            if (!box.contains(start) && box.clip(start, end).isEmpty()) {
                continue;
            }
            BlockHitResult hit = new Plot(level).clip(new InPlot(ray, ship.toPlot(start), ship.toPlot(end)));
            if (hit.getType() == HitResult.Type.MISS) {
                continue;
            }
            Vec3 at = frame.toWorld(Plots.toShip(ship, hit.getLocation()));
            double d = at.distanceToSqr(from);
            if (d < distance) {
                distance = d;
                nearest = new ShipHit(at, hit.getDirection(), hit.getBlockPos(), hit.isInside(), hit.getLocation());
            }
        }
        return nearest;
    }

    /** {@code ray} from and to somewhere else, looking for the same things. */
    private static final class InPlot extends ClipContext {
        private final ClipContext ray;

        InPlot(ClipContext ray, Vec3 from, Vec3 to) {
            super(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty());
            this.ray = ray;
        }

        @Override
        public VoxelShape getBlockShape(BlockState state, BlockGetter level, BlockPos pos) {
            return ray.getBlockShape(state, level, pos);
        }

        @Override
        public VoxelShape getFluidShape(FluidState state, BlockGetter level, BlockPos pos) {
            return ray.getFluidShape(state, level, pos);
        }
    }

    /** {@code level}'s blocks with vanilla's own ray casting, which knows nothing of ships. */
    private record Plot(Level level) implements BlockGetter {
        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return level.getBlockEntity(pos);
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return level.getBlockState(pos);
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return level.getFluidState(pos);
        }

        @Override
        public int getHeight() {
            return level.getHeight();
        }

        @Override
        public int getMinY() {
            return level.getMinY();
        }
    }
}
