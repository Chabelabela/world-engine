package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import io.github.chabelabela.worldengine.content.PartShown;
import io.github.chabelabela.worldengine.content.PropellerBlock;
import io.github.chabelabela.worldengine.content.RudderBlock;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.ship.fly.Helm;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/** What moves on a ship: the blades of its propellers, with the bubbles they make, its rudders, legs and wheels. */
final class MovingParts {
    /** How far blades at full power turn in a tick, in radians. */
    static final double SPIN = 1.3;
    private static final int NO_OUTLINE = 0;
    private static final int[] NO_TINTS = new int[0];
    /** Propellers that make bubbles in a tick, at most, and how far away from the camera they still do. */
    private static final int BUBBLING = 6;
    private static final double BUBBLE_DISTANCE = 64;

    /** Draws a model of a ship's block (x, y, z), whose frame {@code to} takes to the ship's. */
    @FunctionalInterface
    interface Drawer {
        void draw(BlockState state, int x, int y, int z, Matrix4f to);
    }

    private MovingParts() {
    }

    /** What of {@code state} is part of a ship's mesh: all of it, but for what turns. Null for nothing. */
    static BlockState fixed(BlockState state) {
        if (state.is(WorldEngineBlocks.propeller()) || state.is(WorldEngineBlocks.landingLeg())
                || state.is(WorldEngineBlocks.landingWheel())) {
            return state.setValue(PartShown.SHOWN, PartShown.FIXED);
        }
        return state.is(WorldEngineBlocks.rudder()) ? null : state;
    }

    /** Submits what turns on {@code ship}, whose frame {@code matrix} takes to where the camera sees it. */
    static void submit(ClientShip ship, Matrix4f matrix, float partialTick, SubmitNodeCollector collector) {
        ShipLight light = ship.light();
        ShipParts parts = ship.parts;
        if (light == null || parts.propellers().isEmpty() && parts.rudders().isEmpty() && parts.legs().isEmpty()
                && parts.landingWheels().isEmpty()) {
            return;
        }
        PoseStack poses = new PoseStack();
        poses.mulPose(matrix);
        Drawer drawer = (state, x, y, z, to) -> {
            List<BlockStateModelPart> model = new ArrayList<>();
            Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state)
                    .collectParts(RandomSource.create(42), model);
            poses.pushPose();
            poses.mulPose(to);
            collector.submitBlockModel(poses, Sheets.cutoutBlockItemSheet(), model, NO_TINTS,
                    LightCoordsUtil.pack(light.block(x, y, z), light.sky(x, y, z)), OverlayTexture.NO_OVERLAY,
                    NO_OUTLINE);
            poses.popPose();
        };
        for (ShipParts.Propeller propeller : parts.propellers()) {
            BlockState blades = WorldEngineBlocks.propeller().defaultBlockState()
                    .setValue(PropellerBlock.FACING, propeller.blades()).setValue(PartShown.SHOWN, PartShown.MOVING);
            // Seen from behind the ship, they go round clockwise when it goes ahead.
            Direction axis = propeller.blades().getOpposite();
            drawer.draw(blades, propeller.x(), propeller.y(), propeller.z(), turned(propeller.x(), propeller.y(),
                    propeller.z(), Axis.of(axis.step()).rotation((float) ship.turned(propeller, partialTick))));
        }
        if (ship.box() == null) {
            return;
        }
        ship.undercarriage.draw(ship, partialTick, drawer);
        Vec3 middle = ship.box().getCenter();
        Helm before = ship.helmBefore();
        Helm now = ship.helm();
        for (ShipParts.Rudder rudder : parts.rudders()) {
            double angle = Mth.lerp(partialTick, rudder.angle(before, middle), rudder.angle(now, middle));
            Vec3 hinge = rudder.across().cross(Vec3.atLowerCornerOf(now.forward().getUnitVec3i()));
            drawer.draw(WorldEngineBlocks.rudder().defaultBlockState().setValue(RudderBlock.AXIS, rudder.axis()),
                    rudder.x(), rudder.y(), rudder.z(), turned(rudder.x(), rudder.y(), rudder.z(), new Quaternionf()
                            .rotationAxis((float) angle, (float) hinge.x, (float) hinge.y, (float) hinge.z)));
        }
    }

    /** To block (x, y, z), turned about its middle. */
    private static Matrix4f turned(int x, int y, int z, Quaternionf turn) {
        return new Matrix4f().translation(x + 0.5F, y + 0.5F, z + 0.5F).rotate(turn).translate(-0.5F, -0.5F, -0.5F);
    }

    /** A client tick of the bubbles behind {@code ship}'s propellers. They last only in water. */
    static void tick(ClientShip ship, ClientLevel level, Vec3 camera) {
        ship.undercarriage.tick(ship, level, camera);
        if (ship.parts.propellers().isEmpty() || !ship.placed()) {
            return;
        }
        RandomSource random = level.getRandom();
        List<ShipParts.Propeller> running = new ArrayList<>();
        for (ShipParts.Propeller propeller : ship.parts.propellers()) {
            if (propeller.power(ship.throttle()) != 0) {
                running.add(propeller);
            }
        }
        for (int i = 0; i < Math.min(BUBBLING, running.size()); i++) {
            ShipParts.Propeller propeller = running.get(running.size() <= BUBBLING ? i
                    : random.nextInt(running.size()));
            double power = propeller.power(ship.throttle());
            Vec3 blades = Vec3.atLowerCornerOf(propeller.blades().getUnitVec3i());
            Vec3 middle = new Vec3(propeller.x() + 0.5, propeller.y() + 0.5, propeller.z() + 0.5)
                    .add(blades.scale(0.3));
            if (ship.frame().toWorld(middle).distanceToSqr(camera) > BUBBLE_DISTANCE * BUBBLE_DISTANCE) {
                continue;
            }
            Vec3 wash = ship.frame().turnToWorld(blades).scale(0.5 * power);
            for (int n = 0; n < 1 + 3 * Math.abs(power); n++) {
                Vec3 off = new Vec3(random.nextDouble() - 0.5, random.nextDouble() - 0.5, random.nextDouble() - 0.5);
                Vec3 at = ship.frame().toWorld(middle.add(off.subtract(blades.scale(off.dot(blades)))
                        .scale(0.9)).add(blades.scale(0.35 * Math.signum(power))));
                level.addParticle(ParticleTypes.BUBBLE, at.x, at.y, at.z, wash.x + 0.03 * random.nextGaussian(),
                        wash.y + 0.03 * random.nextGaussian(), wash.z + 0.03 * random.nextGaussian());
            }
        }
    }
}
