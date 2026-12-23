package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.ship.ride.RideShip;
import io.github.chabelabela.worldengine.ship.ride.ShipFrame;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import io.github.chabelabela.worldengine.ship.sync.ShipCopy;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.Util;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * One ship as a client sees it: its copy of the ship's blocks (filled by the server's start, sections and edits), where
 * the server says it is ({@link PoseTrack}), its meshes on the GPU, and its block entities. Meshing runs off the render
 * thread, one job at a time per ship ({@link ShipMesher}); everything else is on the render thread.
 */
final class ClientShip implements RideShip, AutoCloseable {
    /**
     * The world's light around the ship is sampled this often, and a new ship's first meshes wait at most this long for
     * the world's light to be known there.
     */
    static final int LIGHT_TICKS = 10;

    final int id;
    private BlockPos anchor;
    private int[] min;
    private int[] max;
    final ShipCopy copy = new ShipCopy();
    final PoseTrack track = new PoseTrack();
    private final PlotChunks plots;
    private ShipFrame frame;
    private ShipFrame before;
    private int expectedSections;
    private long expectedHash;
    /** The hash the server last said the ship's blocks have: from its start, then from each edit. */
    private long serverHash;
    private int receivedSections;
    private boolean complete;
    private final Long2ObjectMap<ShipSectionMesh> meshes = new Long2ObjectOpenHashMap<>();
    private final LongSet dirty = new LongOpenHashSet();
    private boolean remeshAll = true;
    private boolean lightChanged;
    private CompletableFuture<ShipMesher.Output> job;
    private boolean jobWasAll;
    private Vector3f jobCamera;
    private ShipLight light;
    private int skyMax = 15;
    private int outsideBlock;
    private boolean lightSampled;
    private int unlitTicks;
    private boolean failed;
    private final Long2ObjectMap<BlockEntity> blockEntities = new Long2ObjectOpenHashMap<>();
    private final Map<BlockEntity, BlockEntityRenderState> renderStates = new IdentityHashMap<>();

    /** Ship {@code id}, whose blocks are also kept in {@code plots}. */
    ClientShip(int id, PlotChunks plots) {
        this.id = id;
        this.plots = plots;
    }

    /** One client tick begins: the ship goes on to its next pose, and whoever is aboard with it. */
    void advance() {
        track.tick();
        PoseTrack.Pose pose = track.at(1.0F);
        if (pose == null) {
            return;
        }
        before = frame;
        ShipFrame now = new ShipFrame(pose.x(), pose.y(), pose.z(), pose.qx(), pose.qy(), pose.qz(), pose.qw());
        if (frame == null || !now.samePlace(frame)) {
            frame = now;
        }
        if (before == null) {
            before = frame;
        }
    }

    /** True once the ship is somewhere, and can stop, carry and push. */
    boolean placed() {
        return frame != null && anchor != null;
    }

    @Override
    public int id() {
        return id;
    }

    @Override
    public ShipFrame frame() {
        return frame;
    }

    @Override
    public ShipFrame before() {
        return before;
    }

    @Override
    public AABB box() {
        return new AABB(min[0], min[1], min[2], max[0] + 1, max[1] + 1, max[2] + 1);
    }

    @Override
    public boolean known() {
        return complete;
    }

    /** The server starts sending the ship (again): its copy is refilled; its meshes stay until the new ones are ready. */
    void start(ShipPayloads.Start start) {
        forgetPlot();
        anchor = start.anchor();
        min = start.min().clone();
        max = start.max().clone();
        expectedSections = start.sections();
        expectedHash = start.hash();
        serverHash = start.hash();
        receivedSections = 0;
        copy.clear();
        blockEntities.clear();
        renderStates.clear();
        complete = expectedSections == 0;
        remeshAll = true;
        failed = false;
    }

    /** Some of the ship's sections; true if the copy is complete but doesn't match the server's hash. */
    boolean sections(ShipPayloads.Sections sections, ClientLevel level) {
        for (ShipPayloads.Section section : sections.sections()) {
            copy.apply(section);
            receivedSections++;
            int ox = ShipCells.x(section.key()) << 4;
            int oy = ShipCells.y(section.key()) << 4;
            int oz = ShipCells.z(section.key()) << 4;
            BlockState[] states = section.states();
            for (int i = 0; i < states.length && level != null; i++) {
                if (!states[i].isAir()) {
                    plots.setBlock(level, anchor.offset(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15)), states[i]);
                }
            }
            for (ShipPayloads.BlockEntityTag be : section.blockEntities()) {
                int i = be.index();
                refreshBlockEntity(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15), level);
            }
        }
        remeshAll = true;
        failed = false;
        if (!complete && receivedSections >= expectedSections) {
            complete = true;
            return copy.hash() != expectedHash;
        }
        return false;
    }

    /** Blocks of the ship changed; true if the copy no longer matches the server's hash. */
    boolean edits(ShipPayloads.Edits edits, ClientLevel level) {
        copy.apply(edits);
        serverHash = edits.hash();
        for (long pos : edits.positions()) {
            int x = ShipCells.x(pos);
            int y = ShipCells.y(pos);
            int z = ShipCells.z(pos);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        dirty.add(ShipCells.sectionOf(x + dx, y + dy, z + dz));
                    }
                }
            }
            if (level != null) {
                plots.setBlock(level, anchor.offset(x, y, z), copy.get(x, y, z));
            }
            refreshBlockEntity(x, y, z, level);
        }
        failed = false;
        return complete && copy.hash() != edits.hash();
    }

    /** Makes the client block entity at (x, y, z) of the ship's frame match the copy's block and tag. */
    private void refreshBlockEntity(int x, int y, int z, ClientLevel level) {
        long key = ShipCells.pack(x, y, z);
        BlockEntity old = blockEntities.remove(key);
        if (old != null) {
            renderStates.remove(old);
            plots.setBlockEntity(old.getBlockPos(), null);
        }
        BlockState state = copy.get(x, y, z);
        CompoundTag tag = copy.blockEntity(key);
        if (level == null || anchor == null || !state.hasBlockEntity()
                || !(state.getBlock() instanceof EntityBlock block)) {
            return;
        }
        // At its plot position, so that renderers which look at neighbours (a double chest) find the plot's.
        BlockEntity be = block.newBlockEntity(anchor.offset(x, y, z), state);
        if (be == null) {
            return;
        }
        be.setLevel(level);
        if (tag != null) {
            try {
                be.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
            } catch (RuntimeException e) {
                WorldEngineMod.LOGGER.warn("Ship {}: could not load the block entity at {} {} {}", id, x, y, z, e);
            }
        }
        blockEntities.put(key, be);
        plots.setBlockEntity(be.getBlockPos(), be);
    }

    /** One client tick: the world's light, and meshing. */
    void tick(ClientLevel level, long tick, ShipMesher.Settings settings, Vector3d camera) {
        if (!lightSampled || tick % LIGHT_TICKS == 0) {
            sampleLight(level);
        }
        if (job != null && job.isDone()) {
            try {
                take(job.join());
            } catch (RuntimeException e) {
                WorldEngineMod.LOGGER.error("Ship {}: meshing failed; it is meshed again when it changes", id, e);
                failed = true;
                remeshAll = true;
            }
            job = null;
        }
        boolean lightKnown = lightSampled || ++unlitTicks > LIGHT_TICKS;
        if (job == null && lightKnown && complete && !failed && track.hasPose()
                && (remeshAll || lightChanged || !dirty.isEmpty())) {
            startJob(level, settings, camera);
        }
    }

    /**
     * The world's sky light just above the ship's box, and its block light around it, as the ship's light outside. Only
     * chunks whose light the client has count (it gets a chunk's light just after the chunk); with none, the last light
     * stays.
     */
    private void sampleLight(ClientLevel level) {
        PoseTrack.Pose pose = track.at(1.0F);
        if (pose == null || min == null) {
            return;
        }
        double[] box = worldBox(pose);
        int sky = -1;
        int block = -1;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i <= 2; i++) {
            for (int k = 0; k <= 2; k++) {
                double x = box[0] + (box[3] - box[0]) * i / 2;
                double z = box[2] + (box[5] - box[2]) * k / 2;
                pos.set(x, box[4] + 1, z);
                if (lit(level, pos)) {
                    sky = Math.max(sky, level.getBrightness(LightLayer.SKY, pos));
                }
                for (int j = 0; j <= 2; j++) {
                    pos.set(x, box[1] + (box[4] - box[1]) * j / 2, z);
                    if (lit(level, pos)) {
                        block = Math.max(block, level.getBrightness(LightLayer.BLOCK, pos));
                    }
                }
            }
        }
        if (sky >= 0) {
            lightSampled = true;
        }
        if (sky >= 0 && sky != skyMax) {
            skyMax = sky;
            lightChanged = true;
        }
        if (block >= 0 && block != outsideBlock) {
            outsideBlock = block;
            lightChanged = true;
        }
    }

    /** Whether the client has the world's light at {@code pos}. */
    private static boolean lit(ClientLevel level, BlockPos pos) {
        int x = SectionPos.blockToSectionCoord(pos.getX());
        int z = SectionPos.blockToSectionCoord(pos.getZ());
        return level.getChunkSource().hasChunk(x, z)
                && level.getLightEngine().lightOnInColumn(SectionPos.getZeroNode(x, z));
    }

    /** The world box (min x, y, z, max x, y, z) of the ship's blocks at {@code pose}. */
    double[] worldBox(PoseTrack.Pose pose) {
        Quaterniond q = new Quaterniond(pose.qx(), pose.qy(), pose.qz(), pose.qw());
        double[] box = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE,
            -Double.MAX_VALUE};
        Vector3d corner = new Vector3d();
        for (int c = 0; c < 8; c++) {
            corner.set((c & 1) == 0 ? min[0] : max[0] + 1, (c & 2) == 0 ? min[1] : max[1] + 1,
                    (c & 4) == 0 ? min[2] : max[2] + 1);
            q.transform(corner).add(pose.x(), pose.y(), pose.z());
            box[0] = Math.min(box[0], corner.x);
            box[1] = Math.min(box[1], corner.y);
            box[2] = Math.min(box[2], corner.z);
            box[3] = Math.max(box[3], corner.x);
            box[4] = Math.max(box[4], corner.y);
            box[5] = Math.max(box[5], corner.z);
        }
        return box;
    }

    /** Where {@code world} is in the ship's frame at {@code pose}. */
    static Vector3d toShip(PoseTrack.Pose pose, Vector3d world) {
        Vector3d local = new Vector3d(world).sub(pose.x(), pose.y(), pose.z());
        return new Quaterniond(pose.qx(), pose.qy(), pose.qz(), pose.qw()).conjugate().transform(local);
    }

    private void startJob(ClientLevel level, ShipMesher.Settings settings, Vector3d camera) {
        PoseTrack.Pose pose = track.at(1.0F);
        Vector3d local = toShip(pose, camera);
        double[] box = worldBox(pose);
        BlockPos tintAt = BlockPos.containing((box[0] + box[3]) / 2, (box[1] + box[4]) / 2, (box[2] + box[5]) / 2);
        int minY = (Math.floorDiv(min[1], 16) - 1) * 16;
        int height = (Math.floorDiv(max[1], 16) + 2) * 16 - minY;
        jobCamera = new Vector3f((float) local.x, (float) local.y, (float) local.z);
        jobWasAll = remeshAll;
        ShipMesher.Input input = new ShipMesher.Input(copy.sections(), new LongOpenHashSet(dirty), remeshAll, skyMax,
                outsideBlock, light, jobCamera, level, tintAt, minY, height, settings);
        dirty.clear();
        remeshAll = false;
        lightChanged = false;
        job = CompletableFuture.supplyAsync(() -> ShipMesher.run(input), Util.backgroundExecutor());
    }

    /** Uploads a finished job's meshes, replacing the sections it meshed (all of them, if it meshed all). */
    private void take(ShipMesher.Output output) {
        try (output) {
            if (jobWasAll) {
                meshes.long2ObjectEntrySet().removeIf(entry -> {
                    if (output.sections().containsKey(entry.getLongKey())) {
                        return false;
                    }
                    entry.getValue().close();
                    return true;
                });
            }
            for (Long2ObjectMap.Entry<ShipMesher.Built> entry : output.sections().long2ObjectEntrySet()) {
                ShipSectionMesh old = meshes.remove(entry.getLongKey());
                if (old != null) {
                    old.close();
                }
                ShipSectionMesh mesh = ShipSectionMesh.upload(entry.getLongKey(), entry.getValue(), jobCamera);
                if (mesh != null) {
                    meshes.put(entry.getLongKey(), mesh);
                }
            }
            light = output.light();
        }
    }

    /** Every model, colour and option is to be meshed again with. */
    void remeshAll() {
        remeshAll = true;
        failed = false;
    }

    private void forgetPlot() {
        if (anchor != null) {
            plots.forget((anchor.getX() + min[0]) >> 4, (anchor.getZ() + min[2]) >> 4, (anchor.getX() + max[0]) >> 4,
                    (anchor.getZ() + max[2]) >> 4);
        }
    }

    @Override
    public BlockPos anchor() {
        return anchor;
    }

    boolean complete() {
        return complete;
    }

    /** True if the copy is complete but doesn't match the hash the server last gave: it is to be asked for again. */
    boolean wrong() {
        return complete && copy.hash() != serverHash;
    }

    /** The ship's light from the last finished mesh, or null before it. */
    ShipLight light() {
        return light;
    }

    Collection<ShipSectionMesh> meshes() {
        return meshes.values();
    }

    /** True while a meshing job runs or is waiting to start. */
    boolean meshing() {
        return job != null || remeshAll || lightChanged || !dirty.isEmpty();
    }

    Long2ObjectMap<BlockEntity> blockEntities() {
        return blockEntities;
    }

    /** The render state kept for {@code be}, made with {@code create} the first time. */
    BlockEntityRenderState renderState(BlockEntity be, java.util.function.Supplier<BlockEntityRenderState> create) {
        return renderStates.computeIfAbsent(be, b -> create.get());
    }

    @Override
    public void close() {
        meshes.values().forEach(ShipSectionMesh::close);
        meshes.clear();
        if (job != null) {
            job.thenAccept(ShipMesher.Output::close);
            job = null;
        }
        blockEntities.clear();
        renderStates.clear();
        forgetPlot();
    }
}
