package io.github.chabelabela.worldengine.ship.fly;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.chabelabela.worldengine.nativebridge.Heading;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/**
 * What a ship holds its nose to while its pilot doesn't turn it (M5f): {@code heading}, which is {@link Heading#NONE} for
 * the way it points anyway. {@code way} is the unit vector of {@link Heading#FIXED}, along axes that don't turn.
 */
public record Hold(Heading heading, Vec3 way) {
    private static final Vec3 UP = new Vec3(0, 1, 0);
    /** The ship just stays as it is turned. */
    public static final Hold STEADY = new Hold(Heading.NONE, UP);

    private static final Codec<Vec3> VECTOR = Codec.DOUBLE.listOf(3, 3).xmap(v -> new Vec3(v.get(0), v.get(1), v.get(2)),
            v -> List.of(v.x, v.y, v.z));

    /** What is saved of a ship: what it holds, and its {@code nose} ({@link ShipParts#nose}). */
    public record Saved(int heading, Vec3 way, Vec3 nose) {
        public static final Codec<Saved> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.intRange(0, Heading.values().length - 1).fieldOf("heading").forGetter(Saved::heading),
                VECTOR.fieldOf("way").forGetter(Saved::way),
                VECTOR.fieldOf("nose").forGetter(Saved::nose)).apply(i, Saved::new));

        public Hold hold() {
            return Hold.of(Heading.values()[heading], way);
        }
    }

    /** As told by someone who may be wrong: a {@code way} that is none holds nothing. */
    public static Hold of(Heading heading, Vec3 way) {
        if (heading != Heading.FIXED) {
            return heading == Heading.NONE ? STEADY : new Hold(heading, UP);
        }
        double length = way.length();
        return length > 0.5 && length < 2 ? new Hold(heading, way.scale(1 / length)) : STEADY;
    }

    public boolean steady() {
        return heading == Heading.NONE;
    }
}
