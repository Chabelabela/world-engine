package io.github.chabelabela.worldengine.ship.fly;

import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.Long2DoubleMap;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * What is in a ship's propellant tanks, as the physics world last told: it is that which empties them. A tank nothing is
 * known of is full.
 */
public final class PropellantAboard {
    /** What engines burn: so much of it is oxidizer. */
    private static final double OXIDIZER_SHARE = ShipParts.OXIDIZER / (ShipParts.OXIDIZER + ShipParts.FUEL);

    /** What is in each tank, in kg, by {@link ShipParts.Tank#key}. */
    private final Long2DoubleMap amounts = new Long2DoubleOpenHashMap();
    /** The tanks the physics world has, in its order, and how many ticks had been queued when it was told. */
    private List<ShipParts.Tank> order = List.of();
    private long since = -1;
    private double fuel;
    private double oxidizer;

    /** What is in {@code tank}, in kg. */
    public double in(ShipParts.Tank tank) {
        return Math.min(tank.capacity(), amounts.getOrDefault(tank.key(), tank.capacity()));
    }

    /** The physics world is told to have {@code tanks} from its tick {@code tick} on. */
    void told(Collection<ShipParts.Tank> tanks, long tick) {
        order = List.copyOf(tanks);
        since = tick;
        double[] now = new double[order.size()];
        for (int i = 0; i < now.length; i++) {
            now[i] = in(order.get(i));
        }
        amounts.clear();
        take(now);
    }

    /** After tick {@code tick} the physics world has so much in each tank; true if that is less, or more. */
    public boolean take(double[] now, long tick) {
        if (tick <= since || now.length != order.size()) {
            return false;
        }
        double before = fuel + oxidizer;
        take(now);
        return fuel + oxidizer != before;
    }

    private void take(double[] now) {
        fuel = 0;
        oxidizer = 0;
        for (int i = 0; i < now.length; i++) {
            ShipParts.Tank tank = order.get(i);
            amounts.put(tank.key(), now[i]);
            if (tank.oxidizer()) {
                oxidizer += now[i];
            } else {
                fuel += now[i];
            }
        }
    }

    /** What can still be burnt, in kg: when either is used up, the rest is only weight. */
    public double usable() {
        return usable(fuel, oxidizer);
    }

    static double usable(double fuel, double oxidizer) {
        return Math.min(fuel / (1 - OXIDIZER_SHARE), oxidizer / OXIDIZER_SHARE);
    }

    /** What could be burnt with all of {@code tanks} full, in kg. */
    public static double usableIn(Collection<ShipParts.Tank> tanks) {
        double fuel = 0;
        double oxidizer = 0;
        for (ShipParts.Tank tank : tanks) {
            if (tank.oxidizer()) {
                oxidizer += tank.capacity();
            } else {
                fuel += tank.capacity();
            }
        }
        return usable(fuel, oxidizer);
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
