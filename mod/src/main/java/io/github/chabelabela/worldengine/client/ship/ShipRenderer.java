package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import net.fabricmc.fabric.api.client.rendering.v1.FeatureRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.SubmitRenderPhases;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.FeatureRenderer;
import net.minecraft.client.renderer.feature.FeatureRendererType;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.feature.submit.TranslucentSubmit;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Draws the client's ships (ADR 0001's E3 renderer, made a feature renderer): each frame, every ship with meshes is
 * placed at its interpolated pose, its sections outside the view are dropped, and it is submitted to vanilla's solid
 * phase (solid and cutout layers) and, if it has translucent blocks, to a translucent phase ({@link #collect}). Its
 * block entities are submitted through their own renderers, at the ship's pose and in the ship's light.
 *
 * <p>Sections are drawn with vanilla's moving-block pipelines from their own GPU buffers ({@link ShipSectionMesh});
 * only a model-view transform per section is written each frame. Translucent sections are sorted again, nearest
 * first, at most {@link #RESORTS_PER_FRAME} a frame.
 */
public final class ShipRenderer implements FeatureRenderer<ShipRenderer.Submit> {
    public static final FeatureRendererType<Submit> TYPE = FeatureRendererType.create("World Engine ship");
    /** Translucent sections sorted again per frame, at most. */
    static final int RESORTS_PER_FRAME = 16;
    /** Half a section's diagonal: a section, however turned, fits in a cube this far around its centre. */
    private static final double SECTION_RADIUS = 8 * Math.sqrt(3);
    private static final ChunkSectionLayer[] OPAQUE_LAYERS = {ChunkSectionLayer.SOLID, ChunkSectionLayer.CUTOUT};
    private static final ChunkSectionLayer[] TRANSLUCENT_LAYERS = {ChunkSectionLayer.TRANSLUCENT};

    /**
     * One ship in one phase: its pose (the ship's frame to the world, relative to the camera), the camera in the
     * ship's frame, and its sections in view.
     */
    public record Submit(Matrix4f pose, Vector3f camera, List<ShipSectionMesh> sections, boolean translucent,
            float distanceToCameraSq) implements TranslucentSubmit {
        @Override
        public FeatureRendererType<Submit> featureType() {
            return TYPE;
        }
    }

    private record Draw(PreparedRenderType type, ShipSectionMesh mesh, ChunkSectionLayer layer) {
    }

    private final List<List<Draw>> groups = new ArrayList<>();
    private int resorts;

    /** Registers the renderer and its submissions. Call once, from the client initializer. */
    public static void register() {
        FeatureRendererRegistry.register(TYPE, ShipRenderer::new);
        LevelRenderEvents.COLLECT_SUBMITS.register(ShipRenderer::collect);
    }

    /**
     * Submits every ship in view, and its block entities. Translucent blocks hide the translucent things behind them
     * that are drawn later, so where a ship's are drawn matters:
     * <ul>
     *   <li>after the world's water, farthest ship first, so that the water is seen through them;</li>
     *   <li>but before it if the water's surface is between the camera and the ship, so that they are seen through
     *       the water;</li>
     *   <li>and with Improved Transparency, whose order doesn't matter, among the world's other translucent things.
     *       </li>
     * </ul>
     */
    private static void collect(LevelRenderContext context) {
        CameraRenderState camera = context.levelState().cameraRenderState;
        float partialTick = context.levelState().worldPartialTicks;
        Vec3 cam = camera.pos;
        SubmitNodeCollector collector = context.submitNodeCollector();
        boolean oit = Minecraft.getInstance().gameRenderer.useImprovedTransparency();
        boolean cameraInWater = inWater(cam.x, cam.y, cam.z);
        List<Submit> afterWater = new ArrayList<>();
        Vantage vantage = new Vantage(Minecraft.getInstance().level, cam, partialTick);
        for (ClientShip ship : ClientShips.all()) {
            ship.takeMeshes();
            PoseTrack.Pose pose = vantage.of(ship);
            if (pose == null || ship.meshes().isEmpty() && ship.blockEntities().isEmpty() && !ship.parting()) {
                continue;
            }
            Quaterniond rotation = new Quaterniond(pose.qx(), pose.qy(), pose.qz(), pose.qw());
            Matrix4f matrix = new Matrix4f()
                    .translate((float) (pose.x() - cam.x), (float) (pose.y() - cam.y), (float) (pose.z() - cam.z))
                    .rotate(new Quaternionf(rotation));
            Vector3d local = ClientShip.toShip(pose, new Vector3d(cam.x, cam.y, cam.z));
            Vector3f camLocal = new Vector3f((float) local.x, (float) local.y, (float) local.z);
            List<ShipSectionMesh> visible = new ArrayList<>();
            boolean translucent = false;
            Vector3d centre = new Vector3d();
            for (ShipSectionMesh mesh : ship.meshes()) {
                rotation.transform(centre.set(mesh.ox + 8, mesh.oy + 8, mesh.oz + 8)).add(pose.x(), pose.y(),
                        pose.z());
                if (camera.cullFrustum.isVisible(new AABB(centre.x - SECTION_RADIUS, centre.y - SECTION_RADIUS,
                        centre.z - SECTION_RADIUS, centre.x + SECTION_RADIUS, centre.y + SECTION_RADIUS,
                        centre.z + SECTION_RADIUS))) {
                    visible.add(mesh);
                    translucent |= mesh.has(ChunkSectionLayer.TRANSLUCENT);
                }
            }
            if (!visible.isEmpty()) {
                // Before what is drawn over blocks in the same phase: the cracks in them.
                collector.order(-1).submitCustom(SubmitRenderPhases.SOLID,
                        new Submit(matrix, camLocal, visible, false, 0));
                if (translucent) {
                    double[] box = ship.worldBox(pose);
                    double x = (box[0] + box[3]) / 2;
                    double y = (box[1] + box[4]) / 2;
                    double z = (box[2] + box[5]) / 2;
                    Submit submit = new Submit(matrix, camLocal, visible, true,
                            (float) cam.distanceToSqr(x, y, z));
                    if (oit || inWater(x, y, z) != cameraInWater) {
                        collector.submitCustom(SubmitRenderPhases.TRANSLUCENT_BLOCKS_AND_ITEMS, submit);
                    } else {
                        afterWater.add(submit);
                    }
                }
            }
            submitBlockEntities(ship, pose, rotation, matrix, local, camera, partialTick, collector);
            Plumes.submit(ship, matrix, partialTick, collector);
            HotAir.submit(ship, matrix, partialTick, collector);
            Canopies.submit(ship, matrix, partialTick, collector);
            if (!visible.isEmpty() || ship.parting()) {
                MovingParts.submit(ship, matrix, partialTick, collector);
                HoldView.submit(ship, pose, matrix, new Vec3(local.x, local.y, local.z), partialTick,
                        Minecraft.getInstance().level, collector);
            }
        }
        afterWater.sort(Comparator.comparingDouble(Submit::distanceToCameraSq).reversed());
        for (Submit submit : afterWater) {
            collector.submitCustom(SubmitRenderPhases.AFTER_TERRAIN, submit);
        }
    }

    /** Whether the client's world has water at (x, y, z). */
    private static boolean inWater(double x, double y, double z) {
        ClientLevel level = Minecraft.getInstance().level;
        return level != null && level.getFluidState(BlockPos.containing(x, y, z)).is(FluidTags.WATER);
    }

    private static void submitBlockEntities(ClientShip ship, PoseTrack.Pose pose, Quaterniond rotation,
            Matrix4f matrix, Vector3d camLocal, CameraRenderState camera, float partialTick,
            SubmitNodeCollector collector) {
        ShipLight light = ship.light();
        BlockPos anchor = ship.anchor();
        if (light == null || anchor == null || ship.blockEntities().isEmpty()) {
            return;
        }
        BlockEntityRenderDispatcher dispatcher = Minecraft.getInstance().getBlockEntityRenderDispatcher();
        // The camera where it is in the ship's frame, as if the ship were in its plot: for renderers' distance checks.
        Vec3 cameraAtPlot = new Vec3(anchor.getX() + camLocal.x, anchor.getY() + camLocal.y,
                anchor.getZ() + camLocal.z);
        PoseStack poseStack = new PoseStack();
        Vector3d centre = new Vector3d();
        for (BlockEntity be : ship.blockEntities().values()) {
            BlockPos at = be.getBlockPos();
            int x = at.getX() - anchor.getX();
            int y = at.getY() - anchor.getY();
            int z = at.getZ() - anchor.getZ();
            rotation.transform(centre.set(x + 0.5, y + 0.5, z + 0.5)).add(pose.x(), pose.y(), pose.z());
            if (!camera.cullFrustum.isVisible(new AABB(centre.x - 1, centre.y - 1, centre.z - 1, centre.x + 1,
                    centre.y + 1, centre.z + 1))) {
                continue;
            }
            poseStack.pushPose();
            poseStack.mulPose(matrix);
            poseStack.translate(x, y, z);
            BlockEntityRenderState state = extract(dispatcher, ship, be, partialTick, cameraAtPlot,
                    cracks(be, poseStack));
            if (state == null) {
                poseStack.popPose();
                continue;
            }
            int emission = be.getBlockState().getLightEmission();
            state.lightCoords = LightCoordsUtil.pack(Math.max(light.block(x, y, z), emission), light.sky(x, y, z));
            dispatcher.submit(state, poseStack, collector, camera);
            poseStack.popPose();
        }
    }

    /** The cracks in {@code be}'s block, which is drawn at {@code poseStack}, or null if nobody is breaking it. */
    private static ModelFeatureRenderer.CrumblingOverlay cracks(BlockEntity be, PoseStack poseStack) {
        ClientLevel level = Minecraft.getInstance().level;
        SortedSet<BlockDestructionProgress> progress = level == null ? null
                : level.destructionProgress().get(be.getBlockPos().asLong());
        return progress == null || progress.isEmpty() ? null
                : new ModelFeatureRenderer.CrumblingOverlay(progress.last().getProgress(), poseStack.last().copy());
    }

    /** {@code be}'s render state this frame, or null if it has no renderer or is too far to draw. */
    @SuppressWarnings("unchecked")
    private static <E extends BlockEntity, S extends BlockEntityRenderState> S extract(
            BlockEntityRenderDispatcher dispatcher, ClientShip ship, E be, float partialTick, Vec3 cameraAtPlot,
            ModelFeatureRenderer.CrumblingOverlay cracks) {
        BlockEntityRenderer<E, S> renderer = dispatcher.getRenderer(be);
        if (renderer == null || !be.getType().isValid(be.getBlockState()) || !renderer.shouldRender(be, cameraAtPlot)) {
            return null;
        }
        S state = (S) ship.renderState(be, renderer::createRenderState);
        renderer.extractRenderState(be, state, partialTick, cameraAtPlot, cracks);
        return state;
    }

    @Override
    public void beginPrepare(FeatureFrameContext context) {
        resorts = 0;
    }

    @Override
    public void prepareGroup(FeatureFrameContext context, List<Submit> submits, boolean strictlyOrdered) {
        Map<ChunkSectionLayer, PreparedRenderType> prepared = new EnumMap<>(ChunkSectionLayer.class);
        Matrix4f view = RenderSystem.getModelViewMatrixCopy();
        boolean oit = Minecraft.getInstance().gameRenderer.useImprovedTransparency();
        List<Draw> draws = new ArrayList<>();
        for (Submit submit : submits) {
            // The shader takes a vertex's distance in the fog from its position with the model offset, before the
            // matrix: so positions are from the camera, along the ship's axes, and the matrix only turns them.
            Matrix4f turn = new Matrix4f(view).mul(new Matrix4f(submit.pose).setTranslation(0, 0, 0));
            List<ShipSectionMesh> sections = submit.sections;
            if (submit.translucent) {
                sections = new ArrayList<>(sections);
                Vector3f camera = submit.camera;
                sections.sort(Comparator.comparingDouble((ShipSectionMesh mesh) -> mesh.distanceSquared(camera)));
                if (!oit) {
                    for (ShipSectionMesh mesh : sections) {
                        if (resorts < RESORTS_PER_FRAME && mesh.needsSort(camera)) {
                            mesh.sort(camera);
                            resorts++;
                        }
                    }
                }
                sections = sections.reversed(); // back to front
            }
            for (ShipSectionMesh mesh : sections) {
                for (ChunkSectionLayer layer : submit.translucent ? TRANSLUCENT_LAYERS : OPAQUE_LAYERS) {
                    if (!mesh.has(layer)) {
                        continue;
                    }
                    PreparedRenderType base = prepared.computeIfAbsent(layer, l -> renderType(l).prepare());
                    GpuBufferSlice transform = RenderSystem.getDynamicUniforms().writeTransform(turn,
                            new Vector4f(1, 1, 1, 1), new Vector3f(mesh.ox - submit.camera.x,
                                    mesh.oy - submit.camera.y, mesh.oz - submit.camera.z), new Matrix4f());
                    draws.add(new Draw(new PreparedRenderType(base.name(), base.pipeline(), base.oitPipelineSet(),
                            transform, base.scissorState(), base.textures()), mesh, layer));
                    RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).requestIndexCount(mesh.indexCount(layer));
                }
            }
        }
        groups.add(draws);
    }

    private static RenderType renderType(ChunkSectionLayer layer) {
        return switch (layer) {
            case SOLID -> RenderTypes.solidMovingBlock();
            case CUTOUT -> RenderTypes.cutoutMovingBlock();
            case TRANSLUCENT -> RenderTypes.translucentMovingBlock();
        };
    }

    @Override
    public void executeGroup(FeatureFrameContext context, OitStage stage, RenderPass renderPass, int groupIndex,
            List<Submit> submits, boolean strictlyOrdered) {
        for (Draw draw : groups.get(groupIndex)) {
            if (stage != null) {
                draw.type.drawFromBufferOit(draw.mesh.info(draw.layer), stage, renderPass);
            } else {
                draw.type.drawFromBuffer(draw.mesh.info(draw.layer), renderPass);
            }
        }
    }

    @Override
    public void finishExecute(FeatureFrameContext context) {
        groups.clear();
    }
}
