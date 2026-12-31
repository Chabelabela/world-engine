package io.github.chabelabela.worldengine.ship.fly;

import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.Long2DoubleMap;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * What is in a ship's propellant tanks, as the physics world last told: it is that which empties them. A tank nothing is
 * known of is full.
 */
public final class PropellantAboard {
    /** What engines burn: so much of it is oxidizer. */
    static final double OXIDIZER_SHARE = ShipParts.OXIDIZER / (ShipParts.OXIDIZER + ShipParts.FUEL);
    static final double FUEL_SHARE = 1 - OXIDIZER_SHARE;

    /** What is in each tank, in kg, by {@link ShipParts.Tank#key}. */
    private final Long2DoubleMap amounts = new Long2DoubleOpenHashMap();
    /** The tanks the physics world has, in its order, and how many ticks had been queued when it was told. */
    private List<ShipParts.Tank> order = List.of();
    private long since = -1;
    /** The number of each of these tanks, and how much of each kind there is in those with each number. */
    private int[] numbers = {};
    private double[] fuel = {};
    private double[] oxidizer = {};
    /** Tanks that were filled, or are new: the physics world is still to be told what is in them. */
    private final LongSet filled = new LongOpenHashSet();
    /** Whether the gauges of the tanks may show something else than what is in them. */
    private boolean stale = true;

    /** What is in {@code tank}, in kg. */
    public double in(ShipParts.Tank tank) {
        return Math.min(tank.capacity(), amounts.getOrDefault(tank.key(), tank.capacity()));
    }

    /** There is a tank at {@code key} with {@code amount} in it, in kg, unless more is known of it. */
    public void found(long key, double amount) {
        amounts.putIfAbsent(key, amount);
        stale = true;
    }

    /** From now on {@code amount} is in the tank at {@code key}, in kg, whatever the physics world has there. */
    public void fill(long key, double amount) {
        amounts.put(key, amount);
        filled.add(key);
        stale = true;
    }

    /** There is no tank at {@code key} any more. */
    public void forget(long key) {
        amounts.remove(key);
        filled.remove(key);
    }

    /** The tanks filled since the physics world was last told. */
    LongSet filled() {
        return filled;
    }

    /** True once after what is in the tanks has changed. */
    public boolean takeStale() {
        boolean was = stale;
        stale = false;
        return was;
    }

    /** What was in {@code other}'s tanks at {@code cells} is in this ship's from now on, at the same places. */
    public void takeOver(PropellantAboard other, LongSet cells) {
        for (long cell : cells) {
            if (other.amounts.containsKey(cell)) {
                amounts.put(cell, other.amounts.remove(cell));
            }
        }
    }

    /** The physics world is told to have the tanks of {@code parts} from its tick {@code tick} on. */
    void told(ShipParts parts, long tick) {
        order = List.copyOf(parts.tanks());
        numbers = order.stream().mapToInt(tank -> parts.stages().number(tank.key())).toArray();
        since = tick;
        double[] now = new double[order.size()];
        for (int i = 0; i < now.length; i++) {
            now[i] = in(order.get(i));
        }
        amounts.clear();
        filled.clear();
        int most = Arrays.stream(numbers).max().orElse(-1) + 1;
        fuel = new double[most];
        oxidizer = new double[most];
        take(now);
    }

    /** After tick {@code tick} the physics world has so much in each tank; true if that is less, or more. */
    public boolean take(double[] now, long tick) {
        if (tick <= since || now.length != order.size()) {
            return false;
        }
        double before = all();
        take(now);
        return all() != before;
    }

    private double all() {
        return Arrays.stream(fuel).sum() + Arrays.stream(oxidizer).sum();
    }

    private void take(double[] now) {
        Arrays.fill(fuel, 0);
        Arrays.fill(oxidizer, 0);
        for (int i = 0; i < now.length; i++) {
            ShipParts.Tank tank = order.get(i);
            if (!filled.contains(tank.key())) {
                stale |= amounts.put(tank.key(), now[i]) != now[i];
            }
            (tank.oxidizer() ? oxidizer : fuel)[numbers[i]] += now[i];
        }
    }

    /** What can still be burnt, in kg: when either is used up, the rest is only weight. */
    public double usable() {
        return usable(ShipParts.ALL_FED);
    }

    /** As {@link #usable()}, of the tanks whose number has its {@link ShipParts#bit} in {@code from}. */
    public double usable(int from) {
        double usable = 0;
        for (int i = 0; i < fuel.length; i++) {
            usable += (from & ShipParts.bit(i)) == 0 ? 0 : usable(fuel[i], oxidizer[i]);
        }
        return usable;
    }

    /** The tanks that something can be burnt from, a {@link ShipParts#bit} for each number. */
    public int fed() {
        int fed = 0;
        for (int i = 0; i < fuel.length; i++) {
            fed |= usable(fuel[i], oxidizer[i]) > 0 ? ShipParts.bit(i) : 0;
        }
        return fed;
    }

    static double usable(double fuel, double oxidizer) {
        return Math.min(fuel / FUEL_SHARE, oxidizer / OXIDIZER_SHARE);
    }

    /** What could be burnt from those tanks of {@code parts} that are in {@code from}, all full: see {@link #usable(int)}. */
    public static double usableIn(ShipParts parts, int from) {
        double[] fuel = new double[32];
        double[] oxidizer = new double[32];
        for (ShipParts.Tank tank : parts.tanks()) {
            int number = parts.stages().number(tank.key());
            if ((from & ShipParts.bit(number)) != 0) {
                (tank.oxidizer() ? oxidizer : fuel)[Math.min(number, 31)] += tank.capacity();
            }
        }
        double usable = 0;
        for (int i = 0; i < fuel.length; i++) {
            usable += usable(fuel[i], oxidizer[i]);
        }
        return usable;
    }

    /** To save: four numbers for each tank that isn't full, its place in the ship and what is in it. */
    public List<Double> save() {
        List<Double> all = new ArrayList<>();
        for (Long2DoubleMap.Entry entry : amounts.long2DoubleEntrySet()) {
            double amount = entry.getDoubleValue();
            if (amount != ShipParts.FUEL && amount != ShipParts.OXIDIZER) {
                long key = entry.getLongKey();
                all.addAll(List.of((double) ShipCells.x(key), (double) ShipCells.y(key), (double) ShipCells.z(key),
                        amount));
            }
        }
        return all;
    }

    public void load(List<Double> saved) {
        for (int i = 0; i + 3 < saved.size(); i += 4) {
            double amount = saved.get(i + 3);
            if (amount >= 0) {
                amounts.put(ShipCells.pack(saved.get(i).intValue(),
                        saved.get(i + 1).intValue(), saved.get(i + 2).intValue()), amount);
            }
        }
    }
}
