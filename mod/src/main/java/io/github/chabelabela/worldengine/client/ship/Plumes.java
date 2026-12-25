package io.github.chabelabela.worldengine.client.ship;

import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.joml.Matrix4f;

/** The flames of a ship's thrusters, with the smoke and dust they make, and the puffs of its gas jets. */
final class Plumes {
    /** Vanilla's lightning, but one layer of a flame doesn't hide another. */
    private static final RenderType FLAME = RenderType.create("worldengine_flame", RenderSetup.builder(
            RenderPipelines.register(RenderPipeline.builder(RenderPipelines.LIGHTNING_SNIPPET)
                    .withLocation(WorldEngineMod.id("pipeline/flame"))
                    .withColorTargetState(new ColorTargetState(BlendFunction.LIGHTNING))
                    .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false)).build()))
            .setOitPipelines(RenderPipelines.OIT_LIGHTNING).createRenderSetup());
    /** A flame's length at no power and at full power, in blocks. */
    private static final double SHORTEST = 0.8;
    private static final double LONGEST = 5.5;
    private static final int SIDES = 8;
    private static final float[] COS = new float[SIDES + 1];
    private static final float[] SIN = new float[SIDES + 1];
    /** Smoke puffs a ship makes per tick, at most. */
    private static final int PUFFS = 6;
    /** How far down a flame blows dust off the ground, in blocks. */
    private static final double DUST = 12;
    /** Ships this far away make no smoke. */
    private static final double SMOKE_DISTANCE = 128;

    static {
        for (int i = 0; i <= SIDES; i++) {
            double angle = 2 * Math.PI * i / SIDES;
            COS[i] = (float) Math.cos(angle);
            SIN[i] = (float) Math.sin(angle);
        }
    }

    /** One of a flame's shells: its radius at the nozzle and where it is widest, its length and its colour. */
    private record Shell(float radius, float widest, float length, int rgb, int alpha) {
    }

    /** They add up. */
    private static final Shell[] SHELLS = {
        new Shell(0.24F, 0.20F, 0.45F, 0xFFF6D8, 235),
        new Shell(0.33F, 0.36F, 0.75F, 0xFFB24A, 150),
        new Shell(0.38F, 0.55F, 1.00F, 0xFF5A1E, 70),
    };
    /** Of an engine for space. */
    private static final Shell[] PALE = {
        new Shell(0.26F, 0.22F, 0.35F, 0xF2F4FF, 190),
        new Shell(0.38F, 0.40F, 0.70F, 0xA9B8FF, 100),
        new Shell(0.44F, 0.62F, 1.00F, 0x5E6CFF, 50),
    };
    /** Of a gas jet. */
    private static final Shell[] PUFF = {
        new Shell(0.03F, 0.09F, 0.60F, 0xFFFFFF, 130),
        new Shell(0.05F, 0.17F, 1.00F, 0xDDE8FF, 60),
    };
    /** Where nothing holds a flame together, it is so much wider and longer, and so much of its glow is left. */
    private static final float SPREAD = 2.4F;
    private static final float STRETCH = 1.5F;
    private static final float GLOW = 0.55F;
    /** How long a jet's puff is, in blocks, and how far from the middle of its block it comes out. */
    private static final double PUFF_LENGTH = 1.3;
    private static final double PUFF_FROM = 0.15;

    private Plumes() {
    }

    static double length(double power) {
        return SHORTEST + (LONGEST - SHORTEST) * power;
    }

    /** Submits the flames of {@code ship}, whose frame {@code matrix} takes to where the camera sees it. */
    static void submit(ClientShip ship, Matrix4f matrix, float partialTick, SubmitNodeCollector collector) {
        List<ShipParts.Thruster> burning = burning(ship);
        boolean puffs = ship.fed() && !ship.parts.jets().isEmpty()
                && !(ship.command().equals(Vec3i.ZERO) && ship.push().equals(Vec3i.ZERO));
        if (burning.isEmpty() && !puffs) {
            return;
        }
        float throttle = ship.throttle();
        float space = (float) (1 - ship.airAround());
        ClientLevel level = Minecraft.getInstance().level;
        float time = level == null ? 0 : (level.getGameTime() % 24000) + partialTick;
        PoseStack poses = new PoseStack();
        poses.mulPose(matrix);
        collector.submitCustomGeometry(poses, FLAME, (pose, buffer) -> {
            for (ShipParts.Thruster thruster : burning) {
                Vec3 nozzle = Vec3.atLowerCornerOf(thruster.nozzle().getUnitVec3i());
                double power = thruster.power(throttle);
                // From just inside the nozzle.
                draw(pose, buffer, new Vec3(thruster.x() + 0.5, thruster.y() + 0.5, thruster.z() + 0.5)
                        .add(nozzle.scale(0.4)), nozzle, thruster.engine() == ShipParts.Engine.VACUUM ? PALE : SHELLS,
                        length(power), power, space, time);
            }
            if (puffs) {
                Vec3 middle = ship.box().getCenter();
                for (ShipParts.Jets jets : ship.parts.jets()) {
                    Vec3 at = new Vec3(jets.x() + 0.5, jets.y() + 0.5, jets.z() + 0.5);
                    // What it gives is what the pilot wants along each axis, and what turns the ship from here.
                    Vec3 push = Vec3.atLowerCornerOf(ship.push()).add(Vec3.atLowerCornerOf(ship.command())
                            .cross(at.subtract(middle).normalize()));
                    for (Direction out : Direction.values()) {
                        double power = -push.dot(Vec3.atLowerCornerOf(out.getUnitVec3i()));
                        if (power > 0.25 && out != jets.facing().getOpposite()) {
                            Vec3 way = Vec3.atLowerCornerOf(out.getUnitVec3i());
                            draw(pose, buffer, at.subtract(Vec3.atLowerCornerOf(jets.facing().getUnitVec3i())
                                    .scale(0.25)).add(way.scale(PUFF_FROM)), way, PUFF,
                                    PUFF_LENGTH * Math.min(1, power), 1, space, time);
                        }
                    }
                }
            }
        });
    }

    private static List<ShipParts.Thruster> burning(ClientShip ship) {
        List<ShipParts.Thruster> burning = new ArrayList<>();
        for (ShipParts.Thruster thruster : ship.parts.thrusters()) {
            if (ship.fed() && thruster.power(ship.throttle()) > 0) {
                burning.add(thruster);
            }
        }
        return burning;
    }

    /**
     * Draws a flame of {@code shells} from {@code from} along the unit vector {@code way}, which is along an axis;
     * {@code space} is 0 at the bottom of the air and 1 where there is none.
     */
    private static void draw(PoseStack.Pose pose, VertexConsumer buffer, Vec3 from, Vec3 way, Shell[] shells,
            double full, double power, float space, float time) {
        // No two flames flicker together.
        float phase = (float) (from.x * 7 + from.y * 13 + from.z * 29) * 1.7F;
        float flicker = 1 + 0.06F * Mth.sin(time * 2.9F + phase) + 0.04F * Mth.sin(time * 7.3F + 2 * phase);
        float length = (float) full * flicker * Mth.lerp(space, 1, STRETCH);
        // Two axes across the flame's, so that (a, b, way) is right-handed.
        float nx = (float) way.x;
        float ny = (float) way.y;
        float nz = (float) way.z;
        float ax = ny;
        float ay = nz;
        float az = nx;
        float bx = ny * az - nz * ay;
        float by = nz * ax - nx * az;
        float bz = nx * ay - ny * ax;
        float ox = (float) from.x;
        float oy = (float) from.y;
        float oz = (float) from.z;
        for (Shell shell : shells) {
            float end = shell.length * length;
            int alpha = (int) (shell.alpha * (0.55 + 0.45 * power) * Mth.lerp(space, 1, GLOW));
            float[] along = {0, 0.3F * end, end};
            float widest = shell.widest * (0.85F + 0.15F * flicker) * Mth.lerp(space, 1, SPREAD);
            // In the air it comes together again, in space it only thins out.
            float[] radius = {shell.radius, widest, Mth.lerp(space, 0.02F, 1.5F * widest)};
            int[] colour = {alpha << 24 | shell.rgb, (alpha * 3 / 4) << 24 | shell.rgb, shell.rgb};
            for (int ring = 0; ring < 2; ring++) {
                for (int i = 0; i < SIDES; i++) {
                    for (int corner = 0; corner < 4; corner++) {
                        // Seen from outside, the corners go round against the clock.
                        int j = corner == 1 || corner == 2 ? i + 1 : i;
                        int r = corner < 2 ? ring : ring + 1;
                        float a = COS[j] * radius[r];
                        float b = SIN[j] * radius[r];
                        buffer.addVertex(pose, ox + ax * a + bx * b + nx * along[r], oy + ay * a + by * b + ny * along[r],
                                oz + az * a + bz * b + nz * along[r]).setColor(colour[r]);
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ smoke and dust

    /** A client tick of {@code ship}'s smoke. */
    static void tick(ClientShip ship, ClientLevel level, Vec3 camera) {
        List<ShipParts.Thruster> burning = burning(ship);
        if (burning.isEmpty() || !ship.placed() || ship.frame().toWorld(ship.box().getCenter()).distanceToSqr(camera)
                > SMOKE_DISTANCE * SMOKE_DISTANCE) {
            return;
        }
        RandomSource random = level.getRandom();
        double air = ship.airAround();
        for (int i = 0; i < Math.min(PUFFS, burning.size()); i++) {
            ShipParts.Thruster thruster = burning.get(burning.size() <= PUFFS ? i : random.nextInt(burning.size()));
            double power = thruster.power(ship.throttle());
            Vec3 nozzle = new Vec3(thruster.nozzle().getStepX(), thruster.nozzle().getStepY(),
                    thruster.nozzle().getStepZ());
            Vec3 way = ship.frame().turnToWorld(nozzle);
            Vec3 from = ship.frame().toWorld(new Vec3(thruster.x() + 0.5, thruster.y() + 0.5, thruster.z() + 0.5)
                    .add(nozzle.scale(0.6)));
            BlockHitResult ground = level.clip(new ClipContext(from, from.add(way.scale(DUST)),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, CollisionContext.empty()));
            if (ground.getType() != HitResult.Type.MISS) {
                dust(level, random, ground, power, air > 0);
            } else if (random.nextFloat() < (0.3 + 0.4 * power) * Math.min(1, 3 * air)) {
                Vec3 at = from.add(way.scale(length(power) * (0.7 + 0.3 * random.nextDouble())));
                level.addParticle(ParticleTypes.CAMPFIRE_COSY_SMOKE, true, false, at.x, at.y, at.z,
                        way.x * 0.15 + 0.02 * random.nextGaussian(), way.y * 0.15 + 0.02 * random.nextGaussian(),
                        way.z * 0.15 + 0.02 * random.nextGaussian());
            }
        }
    }

    /** What a flame blows off the ground flies away along it, and where there is {@code air} hangs in that. */
    private static void dust(ClientLevel level, RandomSource random, BlockHitResult ground, double power,
            boolean air) {
        Vec3 up = new Vec3(ground.getDirection().getStepX(), ground.getDirection().getStepY(),
                ground.getDirection().getStepZ());
        for (int i = 0; i < 2; i++) {
            Vec3 way = new Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
            way = way.subtract(up.scale(way.dot(up))).normalize().scale(0.2 + 0.4 * power * random.nextDouble());
            Vec3 at = ground.getLocation().add(up.scale(0.15)).add(way);
            var state = level.getBlockState(ground.getBlockPos());
            if (i == 0 && air) {
                level.addParticle(ParticleTypes.CLOUD, true, false, at.x, at.y, at.z, way.x, way.y + 0.03, way.z);
            } else if (!state.isAir() && state.getFluidState().isEmpty()) {
                level.addParticle(new BlockParticleOption(ParticleTypes.BLOCK, state), at.x, at.y, at.z, way.x,
                        way.y + 0.1, way.z);
            }
        }
    }
}
