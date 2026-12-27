package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.ShipState;
import io.github.chabelabela.worldengine.nativebridge.ShipStress;
import io.github.chabelabela.worldengine.physics.PhysicsThread;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.HostRiders;
import io.github.chabelabela.worldengine.ship.sync.ShipSync;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * What knocks, strain and deep water do to ships (M5e): crushed blocks go, torn joints let go, and those aboard are thrown
 * about. What breaks is worked out in the core.
 */
final class ShipWrecks {
    /** The sides of a block as the core numbers them: -x, +x, -y, +y, -z, +z. */
    private static final Direction[] SIDES = {Direction.WEST, Direction.EAST, Direction.DOWN, Direction.UP,
        Direction.NORTH, Direction.SOUTH};
    /** So many blocks and joints of a ship are seen to break in a tick, at most. */
    private static final int SEEN = 24;
    /** A jolt is like a fall from where one gets as fast, in m/s². The first blocks of a fall do no harm, sat down or not. */
    private static final double FALLS = 9.81;
    private static final double HARMLESS = 3;
    /** Whoever sits in a seat gets so much of the rest. */
    private static final float SEATED = 0.5F;
    /** A ship creaks if so much of what its weakest joint can take is asked of that, about every so many ticks. */
    private static final double CREAKS = 0.6;
    private static final int EVERY = 30;

    /** What broke of {@code ship}: see {@link NativeCore.PhysicsWorld#takeDamage}. */
    private record Broken(int ship, int[] things) {
    }

    /** How hard {@code ship} was jolted, in m/s. */
    private record Jolt(int ship, double speed) {
    }

    private final ServerLevel level;
    private final ShipSync sync;
    /** From the physics thread. */
    private final Queue<Broken> broken = new ConcurrentLinkedQueue<>();
    private final Queue<Jolt> jolts = new ConcurrentLinkedQueue<>();
    private boolean breaking = true;

    ShipWrecks(ServerLevel level, ShipSync sync) {
        this.level = level;
        this.sync = sync;
    }

    /** Tells the physics world if ships don't break any more, or again. */
    void obey(PhysicsThread physics) {
        boolean now = level.getGameRules().get(ShipRules.DAMAGE);
        if (now != breaking) {
            breaking = now;
            physics.submit(world -> world.setBreaking(now));
        }
    }

    /** On the physics thread, right after it has made a tick: takes what that did to the {@code ships}. */
    void look(NativeCore.PhysicsWorld world, List<ShipState> ships) {
        for (ShipState ship : ships) {
            ShipStress stress = ship.stress();
            if (stress.broken() > 0) {
                broken.add(new Broken(ship.id(), world.takeDamage(ship.id(), stress.broken())));
            }
            if (harm(stress.jolt()) > 0) {
                jolts.add(new Jolt(ship.id(), stress.jolt()));
            }
        }
    }

    /** What a jolt of {@code speed} m/s does to someone who stands, in half hearts. */
    static float harm(double speed) {
        return (float) Math.max(0, speed * speed / (2 * FALLS) - HARMLESS);
    }

    /**
     * Takes away what was crushed, as whoever breaks a block does, and then tells {@code broke} what tore of which ship.
     * If no one is near a ship, its blocks have to be loaded first.
     */
    void blocks(Ships ships, BiConsumer<ShipRecord, ShipJoints.Torn> broke) {
        List<Broken> later = new ArrayList<>();
        for (Broken some = broken.poll(); some != null; some = broken.poll()) {
            ShipRecord ship = ships.get(some.ship);
            if (ship == null || !breaking) {
                continue;
            }
            if (!sync.isPlotReady(ship)) {
                later.add(some);
                continue;
            }
            int[] things = some.things;
            int count = things.length / 4;
            int step = Mth.positiveCeilDiv(count, SEEN);
            int crushed = 0;
            BlockPos first = null;
            ShipJoints.Torn torn = new ShipJoints.Torn();
            for (int i = 0; i < count; i++) {
                BlockPos in = new BlockPos(things[4 * i], things[4 * i + 1], things[4 * i + 2]);
                int side = things[4 * i + 3];
                BlockPos pos = ship.anchor().offset(in);
                BlockState state = level.getBlockState(pos);
                if (state.isAir()) {
                    continue; // it is gone already, or on another part of what this ship was
                }
                first = first == null ? pos : first;
                boolean seen = i % step == 0;
                if (side < 0) {
                    crushed++;
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    if (seen) {
                        dust(state, Vec3.atCenterOf(pos), 0.3, 20);
                    }
                } else {
                    Direction way = SIDES[side];
                    torn.add(ShipCells.pack(in.getX(), in.getY(), in.getZ()), way);
                    if (seen) {
                        dust(state, Vec3.atCenterOf(pos).relative(way, 0.5), 0.2, 8);
                    }
                }
            }
            if (first != null) {
                broke.accept(ship, torn);
                bang(first, crushed, count);
            }
        }
        broken.addAll(later);
    }

    private void dust(BlockState state, Vec3 at, double wide, int count) {
        level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, state), at.x, at.y, at.z, count, wide, wide, wide,
                0.15);
    }

    private void bang(BlockPos pos, int crushed, int count) {
        float loud = Math.min(1 + count / 8F, 6);
        float pitch = 0.9F - 0.3F * Math.min(count / 100F, 1) + 0.1F * level.getRandom().nextFloat();
        level.playSound(null, pos, SoundEvents.ZOMBIE_BREAK_WOODEN_DOOR, SoundSource.BLOCKS, loud, pitch);
        if (crushed > 0) {
            level.playSound(null, pos, SoundEvents.IRON_GOLEM_DAMAGE, SoundSource.BLOCKS, loud, 0.7F * pitch);
            level.sendParticles(ParticleTypes.LARGE_SMOKE, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                    Math.min(4 + crushed, 40), 1, 0.5, 1, 0.05);
        }
    }

    /** Hurts those aboard ships that were jolted, as a fall would. */
    void crew(Ships ships, HostRiders riders) {
        for (Jolt jolt = jolts.poll(); jolt != null; jolt = jolts.poll()) {
            ShipRecord ship = ships.get(jolt.ship);
            if (ship == null || !breaking) {
                continue;
            }
            for (Entity entity : new ArrayList<>(riders.on(ship))) {
                if (!(entity instanceof LivingEntity) || entity.is(EntityTypeTags.FALL_DAMAGE_IMMUNE)) {
                    continue;
                }
                int harm = Mth.floor(harm(jolt.speed) * (entity.getVehicle() instanceof SeatEntity ? SEATED : 1));
                if (harm > 0) {
                    entity.hurtServer(level, level.damageSources().flyIntoWall(), harm);
                }
            }
        }
    }

    /** Has {@code ships} creak that can't take much more. */
    void creak(Collection<ShipRecord> ships, long tick) {
        for (ShipRecord ship : ships) {
            if (ship.strain() >= CREAKS && (tick + 7L * ship.id()) % EVERY == 0) {
                Vec3 middle = ship.box().getCenter();
                float loud = (float) Math.min(4 * ship.strain(), 4);
                level.playSound(null, ship.anchor().offset(BlockPos.containing(middle)), SoundEvents.CREAKING_HEART_IDLE,
                        SoundSource.BLOCKS, loud, 0.5F + 0.3F * level.getRandom().nextFloat());
            }
        }
    }
}
