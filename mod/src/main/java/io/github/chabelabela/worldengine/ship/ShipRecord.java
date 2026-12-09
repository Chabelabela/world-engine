package io.github.chabelabela.worldengine.ship;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.chabelabela.worldengine.nativebridge.ShipMass;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import java.util.List;
import net.minecraft.core.BlockPos;

/**
 * One ship as the server keeps it: its id, its {@link Shipyard} plot, the box its blocks fill around the plot's
 * anchor, and how it moves.
 *
 * <p>The ship's frame is its plot's: block (x, y, z) of the ship is the plot block {@code anchor + (x, y, z)}, and the
 * motion places the anchor block's corner in the world. The motion is updated by the server thread from the physics
 * thread's snapshots; the mass is set by the physics thread when the ship is added.
 */
public final class ShipRecord {
    public static final Codec<ShipRecord> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("id").forGetter(ShipRecord::id),
            Codec.INT.fieldOf("plot").forGetter(ShipRecord::plot),
            Codec.INT.fieldOf("anchor_y").forGetter(ShipRecord::anchorY),
            Codec.INT.listOf(3, 3).fieldOf("min").forGetter(s -> List.of(s.min[0], s.min[1], s.min[2])),
            Codec.INT.listOf(3, 3).fieldOf("max").forGetter(s -> List.of(s.max[0], s.max[1], s.max[2])),
            Codec.INT.fieldOf("blocks").forGetter(ShipRecord::blockCount),
            Codec.DOUBLE.listOf(13, 13).fieldOf("motion").forGetter(s -> motionList(s.motion)))
            .apply(i, (id, plot, anchorY, min, max, blocks, motion) -> new ShipRecord(id, plot, anchorY,
                    new int[] {min.get(0), min.get(1), min.get(2)}, new int[] {max.get(0), max.get(1), max.get(2)},
                    blocks, motionOf(motion))));

    private final int id;
    private final int plot;
    private final int anchorY;
    private final int[] min;
    private final int[] max;
    private final int blockCount;
    private volatile ShipMotion motion;
    private volatile ShipMass mass;

    ShipRecord(int id, int plot, int anchorY, int[] min, int[] max, int blockCount, ShipMotion motion) {
        this.id = id;
        this.plot = plot;
        this.anchorY = anchorY;
        this.min = min.clone();
        this.max = max.clone();
        this.blockCount = blockCount;
        this.motion = motion;
    }

    public int id() {
        return id;
    }

    public int plot() {
        return plot;
    }

    public int anchorY() {
        return anchorY;
    }

    /** The plot block that is the ship's (0, 0, 0). */
    public BlockPos anchor() {
        return new BlockPos(Shipyard.anchorX(plot), anchorY, Shipyard.anchorZ(plot));
    }

    /** The lowest corner of the ship's blocks' box, in the ship's frame. */
    public int[] min() {
        return min.clone();
    }

    /** The highest corner of the ship's blocks' box, in the ship's frame (inclusive). */
    public int[] max() {
        return max.clone();
    }

    public int blockCount() {
        return blockCount;
    }

    public ShipMotion motion() {
        return motion;
    }

    void setMotion(ShipMotion motion) {
        this.motion = motion;
    }

    /** The ship's mass properties, or null until the physics thread has added it. */
    public ShipMass mass() {
        return mass;
    }

    void setMass(ShipMass mass) {
        this.mass = mass;
    }

    private static List<Double> motionList(ShipMotion m) {
        return List.of(m.x(), m.y(), m.z(), m.qx(), m.qy(), m.qz(), m.qw(), m.vx(), m.vy(), m.vz(), m.wx(), m.wy(),
                m.wz());
    }

    private static ShipMotion motionOf(List<Double> v) {
        return new ShipMotion(v.get(0), v.get(1), v.get(2), v.get(3), v.get(4), v.get(5), v.get(6), v.get(7), v.get(8),
                v.get(9), v.get(10), v.get(11), v.get(12));
    }
}
