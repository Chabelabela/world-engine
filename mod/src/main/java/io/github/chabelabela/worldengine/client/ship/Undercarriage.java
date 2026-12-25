package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.content.LandingLegBlock;
import io.github.chabelabela.worldengine.content.LandingWheelBlock;
import io.github.chabelabela.worldengine.content.PartShown;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.joml.Matrix4f;

/**
 * How the legs and wheels of one ship are drawn: legs fold out and in, both give way as far as the ground below pushes
 * them in, and wheels roll with the ship. Only for the eye: the server knows by itself what they stand on.
 */
final class Undercarriage {
    /** A leg folds out or in within this many ticks. */
    private static final float FOLDING = 25;
    /** Folded in, its rods slide into each other, so that it is so much of its length. */
    private static final double FOLDED = 0.8 / ShipParts.LEG;
    /** Farther from the camera than this, in blocks, nobody sees how far they give way. */
    private static final double SEEN = 96;
    /** Of the way to where the ground pushes them, they go this much each tick. */
    private static final double SPRING = 0.5;
    private static final double RADIUS = 7 / 16.0;
    /** Where the models have a leg's hinge and a wheel's middle, in blocks. */
    private static final Vec3 HINGE = new Vec3(0.5, 2, 0.5);
    private static final Vec3 HUB = new Vec3(0.5, RADIUS, 0.5);

    /** How a leg or a wheel is, now and a tick ago: how far out, how far pushed in, and how far it has rolled. */
    private static final class Moved {
        float out;
        float outBefore;
        double in;
        double inBefore;
        double rolled;
        double rolledBefore;
    }

    private final Long2ObjectMap<Moved> moved = new Long2ObjectOpenHashMap<>();

    /** A client tick of {@code ship}, seen from {@code camera}. */
    void tick(ClientShip ship, ClientLevel level, Vec3 camera) {
        ShipParts parts = ship.parts;
        if (parts.legs().isEmpty() && parts.landingWheels().isEmpty() || !ship.placed()) {
            moved.clear();
            return;
        }
        boolean near = !ship.berthed() && ship.frame().toWorld(ship.box().getCenter()).distanceToSqr(camera)
                < SEEN * SEEN;
        Vec3 down = ship.frame().turnToWorld(new Vec3(0, -1, 0));
        for (ShipParts.Leg leg : parts.legs()) {
            long key = ShipCells.pack(leg.x(), leg.y(), leg.z());
            Moved m = moved.get(key);
            if (m == null) {
                m = new Moved();
                m.out = leg.out() ? 1 : 0; // as it was when this client came
                moved.put(key, m);
            }
            m.outBefore = m.out;
            m.out = Mth.clamp(m.out + (leg.out() ? 1 : -1) / FOLDING, 0, 1);
            double reach = ShipParts.Leg.reach();
            push(m, near && leg.out() ? Math.min(ShipParts.LEG_GIVES, reach
                    - ground(level, ship.frame().toWorld(leg.overFoot()), down, reach)) : 0);
        }
        Vec3 speed = ship.frame().turnToShip(ship.velocity());
        for (ShipParts.LandingWheel wheel : parts.landingWheels()) {
            Moved m = moved.computeIfAbsent(ShipCells.pack(wheel.x(), wheel.y(), wheel.z()), k -> new Moved());
            double reach = ShipParts.LandingWheel.REACH;
            double in = near ? Math.min(ShipParts.WHEEL_GIVES, reach - ground(level, ship.frame().toWorld(
                    new Vec3(wheel.x() + 0.5, wheel.y() + 0.5, wheel.z() + 0.5)), down, reach)) : 0;
            push(m, in);
            m.rolledBefore = m.rolled % (2 * Math.PI);
            m.rolled = m.rolledBefore + (in > 0 ? speed.get(wheel.axis()) / 20 / RADIUS : 0);
        }
    }

    private static void push(Moved m, double in) {
        m.inBefore = m.in;
        m.in += (in - m.in) * SPRING;
    }

    /** How far below {@code from}, along {@code down}, the ground is; {@code reach} if it is farther. */
    private static double ground(ClientLevel level, Vec3 from, Vec3 down, double reach) {
        BlockHitResult hit = level.clip(new ClipContext(from, from.add(down.scale(reach)), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, CollisionContext.empty()));
        return hit.getType() == HitResult.Type.MISS ? reach : hit.getLocation().distanceTo(from);
    }

    /** Draws them all with {@code drawer}. */
    void draw(ClientShip ship, float partialTick, MovingParts.Drawer drawer) {
        for (ShipParts.Leg leg : ship.parts.legs()) {
            Moved m = moved.get(ShipCells.pack(leg.x(), leg.y(), leg.z()));
            float out = m == null ? leg.out() ? 1 : 0 : Mth.lerp(partialTick, m.outBefore, m.out);
            double in = m == null ? 0 : Mth.lerp(partialTick, m.inBefore, m.in);
            // From straight up along the wall, to where the foot is on the ground.
            double standing = Math.acos(Mth.clamp((ShipParts.Leg.reach() - in) / ShipParts.LEG, 0, 1));
            double eased = out * out * (3 - 2 * out);
            double angle = Mth.lerp(eased, Math.PI, standing);
            Vec3 facing = Vec3.atLowerCornerOf(leg.facing().getUnitVec3i());
            Vec3 about = new Vec3(0, -1, 0).cross(facing);
            Vec3 hinge = leg.hinge();
            Matrix4f to = new Matrix4f().translation((float) hinge.x, (float) hinge.y, (float) hinge.z)
                    .rotate((float) angle, (float) about.x, (float) about.y, (float) about.z)
                    .scale(1, (float) Mth.lerp(eased, FOLDED, 1), 1).translate((float) -HINGE.x, (float) -HINGE.y, (float) -HINGE.z);
            drawer.draw(WorldEngineBlocks.landingLeg().defaultBlockState().setValue(LandingLegBlock.FACING, leg.facing())
                    .setValue(PartShown.SHOWN, PartShown.MOVING), leg.x(), leg.y(), leg.z(), to);
        }
        for (ShipParts.LandingWheel wheel : ship.parts.landingWheels()) {
            Moved m = moved.get(ShipCells.pack(wheel.x(), wheel.y(), wheel.z()));
            double in = m == null ? 0 : Mth.lerp(partialTick, m.inBefore, m.in);
            double rolled = m == null ? 0 : Mth.lerp(partialTick, m.rolledBefore, m.rolled);
            boolean alongX = wheel.axis() == Direction.Axis.X;
            Matrix4f to = new Matrix4f().translation(wheel.x() + 0.5F, wheel.y() + (float) (RADIUS + in),
                    wheel.z() + 0.5F).rotate((float) rolled, alongX ? 0 : 1, 0, alongX ? -1 : 0)
                    .translate((float) -HUB.x, (float) -HUB.y, (float) -HUB.z);
            drawer.draw(WorldEngineBlocks.landingWheel().defaultBlockState().setValue(LandingWheelBlock.AXIS,
                    wheel.axis()).setValue(PartShown.SHOWN, PartShown.MOVING), wheel.x(), wheel.y(), wheel.z(), to);
        }
    }
}
