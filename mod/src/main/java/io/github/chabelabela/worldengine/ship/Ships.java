package io.github.chabelabela.worldengine.ship;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/** Saved with the universe level: its ships, and the next free ship id and plot. */
public final class Ships extends SavedData {
    public static final Codec<Ships> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("next_id").forGetter(s -> s.nextId),
            Codec.INT.fieldOf("next_plot").forGetter(s -> s.nextPlot),
            ShipRecord.CODEC.listOf().fieldOf("ships").forGetter(s -> List.copyOf(s.ships.values())))
            .apply(i, Ships::new));
    public static final SavedDataType<Ships> TYPE = new SavedDataType<>(WorldEngineMod.id("ships"), Ships::new, CODEC,
            null);

    private int nextId;
    private int nextPlot;
    private final Map<Integer, ShipRecord> ships = new TreeMap<>();
    private final Map<Integer, ShipRecord> byPlot = new HashMap<>();
    /** {@link #ships}' values, kept between changes: they are asked for many times a tick. */
    private List<ShipRecord> all;

    public Ships() {
        this(1, 0, List.of());
    }

    private Ships(int nextId, int nextPlot, List<ShipRecord> ships) {
        this.nextId = nextId;
        this.nextPlot = nextPlot;
        for (ShipRecord ship : ships) {
            this.ships.put(ship.id(), ship);
            byPlot.put(ship.plot(), ship);
        }
    }

    /**
     * An empty registry whose plots and ids start at {@code firstPlot} (over 0), kept apart from a level's own: for
     * GameTests.
     */
    public static Ships startingAt(int firstPlot) {
        return new Ships(firstPlot, firstPlot, List.of());
    }

    /** Registers a new ship with the next id and plot. */
    ShipRecord create(int anchorY, int[] min, int[] max, int blockCount, ShipMotion motion) {
        ShipRecord ship = new ShipRecord(nextId++, nextPlot++, anchorY, min, max, blockCount, motion);
        ships.put(ship.id(), ship);
        byPlot.put(ship.plot(), ship);
        all = null;
        setDirty();
        return ship;
    }

    /** Ship {@code id}, or null. */
    public ShipRecord get(int id) {
        return ships.get(id);
    }

    /** The ship whose plot is {@code plot}, or null. */
    ShipRecord inPlot(int plot) {
        return byPlot.get(plot);
    }

    /** Forgets ship {@code id}; returns it, or null if there was none. */
    ShipRecord remove(int id) {
        ShipRecord removed = ships.remove(id);
        if (removed != null) {
            byPlot.remove(removed.plot());
            all = null;
            setDirty();
        }
        return removed;
    }

    /** Every ship, by id. */
    public Collection<ShipRecord> all() {
        if (all == null) {
            all = List.copyOf(ships.values());
        }
        return all;
    }
}
