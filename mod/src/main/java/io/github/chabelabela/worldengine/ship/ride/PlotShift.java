package io.github.chabelabela.worldengine.ship.ride;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** The jump from a ship's plot to another's, for a piece of it that is a ship of its own from now on. */
public record PlotShift(Vec3 by) implements ShipJump {
    /** From the ship with its anchor at {@code from} to the one with it at {@code to}. */
    public static PlotShift between(BlockPos from, BlockPos to) {
        return new PlotShift(Vec3.atLowerCornerOf(to.subtract(from)));
    }

    /** {@code pos}, a block of the one plot, in the other. */
    public BlockPos move(BlockPos pos) {
        return pos.offset((int) by.x, (int) by.y, (int) by.z);
    }

    @Override
    public Vec3 move(Vec3 at) {
        return at.add(by);
    }

    @Override
    public Vec3 turn(Vec3 way) {
        return way;
    }

    @Override
    public double[] turn(double qx, double qy, double qz, double qw) {
        return new double[] {qx, qy, qz, qw};
    }

    @Override
    public Look turn(Look look) {
        return look;
    }
}
