package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.nativebridge.ShipAir;
import io.github.chabelabela.worldengine.physics.PhysicsThread;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.HostRiders;
import io.github.chabelabela.worldengine.ship.sync.ShipSync;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** What hot air does to ships (M5d): blocks of their skin that have burnt through go, and so does who stands out in it. */
final class ShipBurns {
    /** Blocks that go from one ship in a tick, at most. */
    private static final int MOST = 32;
    /** Ships are made anew without them. For each so many blocks a ship has, it is a tick longer until the next go. */
    private static final int LARGE = 4_000;
    /** Of those, so many smoke. */
    private static final int SMOKING = 4;
    /** Those aboard are looked after every so many ticks. */
    private static final int EVERY = 10;
    /**
     * Air this hot burns someone, in kelvin, which it is where a ship goes at 160 m/s; and so much heat takes half a heart
     * each time, in W/m².
     */
    private static final double BURNS = 1_200;
    private static final double HALF_A_HEART = 5.0e4;
    private static final float WORST = 6;
    /** How far before someone a wall can be and still shield them, in blocks. */
    private static final double SHIELDS = 32;

    /** Blocks of {@code ship} that have burnt through, three ints each. */
    private record Burnt(int ship, int[] cells) {
    }

    private final ServerLevel level;
    private final ShipSync sync;
    /** From the physics thread. */
    private final Queue<Burnt> burnt = new ConcurrentLinkedQueue<>();

    ShipBurns(ServerLevel level, ShipSync sync) {
        this.level = level;
        this.sync = sync;
    }

    /**
     * Takes away what has burnt through, as whoever breaks a block does: the ship finds out by itself. No one may be near
     * it, as with a stage that was let go, so that its blocks have to be loaded first.
     */
    void blocks(Ships ships, PhysicsThread physics, long tick) {
        boolean damage = level.getGameRules().get(ShipRules.DAMAGE);
        List<Burnt> later = new ArrayList<>();
        for (Burnt some = burnt.poll(); some != null; some = burnt.poll()) {
            ShipRecord ship = ships.get(some.ship);
            if (ship == null || !damage) {
                continue;
            }
            if (!sync.isPlotReady(ship)) {
                later.add(some);
                continue;
            }
            for (int i = 0; i + 2 < some.cells.length; i += 3) {
                BlockPos pos = ship.anchor().offset(some.cells[i], some.cells[i + 1], some.cells[i + 2]);
                BlockState state = level.getBlockState(pos);
                if (state.isAir()) {
                    continue; // it is gone already, or on another part of what this ship was
                }
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                if (i < 3 * SMOKING) {
                    level.sendParticles(ParticleTypes.FLAME, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 6, 0.3,
                            0.3, 0.3, 0.05);
                    level.sendParticles(ParticleTypes.LARGE_SMOKE, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                            6, 0.3, 0.3, 0.3, 0.05);
                }
                if (i == 0) {
                    level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 1.5F, 0.5F);
                }
            }
        }
        burnt.addAll(later);
        for (ShipRecord ship : ships.all()) {
            int every = 1 + ship.blockCount() / LARGE;
            if (ship.skin().burnt() > 0 && (tick + ship.id()) % every == 0) {
                int id = ship.id();
                physics.submit(world -> burnt.add(new Burnt(id, world.takeBurnt(id, MOST * every))));
            }
        }
    }

    /** Burns those aboard {@code ships} who have nothing before them that keeps off the hot air. */
    void crew(Collection<ShipRecord> ships, HostRiders riders, long tick) {
        if (tick % EVERY != 0 || !level.getGameRules().get(ShipRules.DAMAGE)) {
            return;
        }
        for (ShipRecord ship : ships) {
            double heat = ship.skin().air() < BURNS ? 0 : ship.air().heat(ship.skin().air() - BURNS);
            if (heat < HALF_A_HEART / 4) {
                continue;
            }
            for (Entity entity : riders.on(ship)) {
                if (!(entity instanceof SeatEntity) && !entity.fireImmune() && outside(ship, entity)) {
                    entity.igniteForSeconds(2);
                    entity.hurtServer(level, level.damageSources().inFire(), (float) Math.min(WORST,
                            heat / HALF_A_HEART));
                }
            }
        }
    }

    /** Whether the air that {@code ship} flies through reaches {@code entity} straight. */
    private boolean outside(ShipRecord ship, Entity entity) {
        ShipAir air = ship.air();
        Vec3 way = new Vec3(air.vx(), air.vy(), air.vz()).normalize();
        Vec3 at = ship.toPlot(ship.frame().toShip(entity.getBoundingBox().getCenter()));
        Vec3 end = at.add(way.scale(SHIELDS));
        // Its plot isn't loaded much further than the ship reaches.
        AABB box = ship.box().move(ship.anchor());
        if (!box.contains(end)) {
            Optional<Vec3> edge = box.clip(end, at);
            if (edge.isEmpty()) {
                return true;
            }
            end = edge.get();
        }
        return level.clip(new ClipContext(at, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                CollisionContext.empty())).getType() == HitResult.Type.MISS;
    }
}
