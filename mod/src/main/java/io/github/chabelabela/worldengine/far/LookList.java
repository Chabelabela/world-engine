package io.github.chabelabela.worldengine.far;

import io.github.chabelabela.worldengine.far.FarTile.Look;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.material.MapColor;

/** The different looks of a tile's columns, as many as it has room for (M4). Columns name them by their index. */
public final class LookList {
    private final List<Look> looks = new ArrayList<>();
    private final Object2IntOpenHashMap<Look> known = new Object2IntOpenHashMap<>();

    public LookList() {
        known.defaultReturnValue(-1);
    }

    public LookList(List<Look> looks) {
        this();
        looks.forEach(this::add);
    }

    private int add(Look look) {
        int index = looks.size();
        looks.add(look);
        known.putIfAbsent(look, index);
        return index;
    }

    /** The index of {@code look}, or of one much like it if there is no room for more. */
    public int index(Look look) {
        int index = known.getInt(look);
        if (index >= 0) {
            return index;
        }
        if (looks.size() < FarTile.MOST_LOOKS) {
            return add(look);
        }
        index = like(look);
        known.put(look, index);
        return index;
    }

    /** Whether {@code look} is or can be among them as it is. */
    public boolean hasRoomFor(Look look) {
        return looks.size() < FarTile.MOST_LOOKS || known.containsKey(look);
    }

    /** The same block, or else one that maps show in the same colour. */
    private int like(Look look) {
        MapColor color = color(look);
        int best = 0;
        for (int i = 0; i < looks.size(); i++) {
            Look other = looks.get(i);
            if (other.top().is(look.top().getBlock())) {
                return i;
            }
            if (color(other) == color) {
                best = i;
            }
        }
        return best;
    }

    private static MapColor color(Look look) {
        return look.top().getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    public Look get(int index) {
        return looks.get(index);
    }

    public List<Look> all() {
        return looks;
    }
}
