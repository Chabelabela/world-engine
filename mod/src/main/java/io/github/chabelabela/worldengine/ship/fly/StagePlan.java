package io.github.chabelabela.worldengine.ship.fly;

import it.unimi.dsi.fastutil.longs.Long2DoubleMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * What the stages of a ship are good for (M5f): how much faster each can make it before it is dropped, if the pilot
 * burns all it has and then drops it. Worked out for a vacuum, by the rocket equation.
 */
public final class StagePlan {
    /** Of a ship that has nothing to burn. */
    public static final StagePlan NONE = new StagePlan(new int[0], List.of());

    /**
     * One stage: the {@code speed} it gives in m/s, the {@code seconds} it burns at full throttle, and what is left in
     * its tanks, in percent.
     */
    public record Stage(int speed, int seconds, int left) {
    }

    /**
     * The ship between two drops. By the number of the tanks, how hard the engines that draw from them push, in N, and what
     * they burn, in kg/s; and whether the next drop takes some of those tanks or engines away. What each part's tanks
     * feed, or -1 for parts that are gone; and what has been dropped until then, without what is in tanks, in kg.
     */
    private record Step(double[] push, double[] flow, boolean[] goes, int[] tanks, double dropped) {
    }

    /** The part that each of the ship's tanks is in, in their order. */
    private final int[] partOf;
    private final List<Step> steps;

    private StagePlan(int[] partOf, List<Step> steps) {
        this.partOf = partOf;
        this.steps = steps;
    }

    /** That of a ship with {@code parts}, all of whose blocks weigh as {@code masses} says, by their packed places. */
    public static StagePlan of(ShipParts parts, Long2DoubleMap masses) {
        if (parts.tanks().isEmpty() || parts.thrusters().isEmpty() || parts.endless()) {
            return NONE;
        }
        ShipStages stages = parts.stages();
        List<ShipStages.Step> all = stages.steps();
        double[] mass = new double[all.getFirst().tanks().length];
        for (Long2DoubleMap.Entry entry : masses.long2DoubleEntrySet()) {
            mass[stages.part(entry.getLongKey())] += entry.getDoubleValue();
        }
        List<Step> steps = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            ShipStages.Step now = all.get(i);
            ShipStages.Step next = i + 1 < all.size() ? all.get(i + 1) : null;
            int count = 0;
            double dropped = 0;
            for (int part = 0; part < mass.length; part++) {
                count = Math.max(count, now.tanks()[part] + 1);
                dropped += now.has(part) ? 0 : mass[part];
            }
            Step step = new Step(new double[count], new double[count], new boolean[count], now.tanks(), dropped);
            for (ShipParts.Thruster thruster : parts.thrusters()) {
                int part = stages.part(thruster.key());
                if (now.has(part) && !now.waits(part, thruster.nozzle())) {
                    int tanks = now.tanks()[part];
                    step.push[tanks] += thruster.engine().push;
                    step.flow[tanks] += thruster.engine().flow();
                    step.goes[tanks] |= next != null && !next.has(part);
                }
            }
            for (ShipParts.Tank tank : parts.tanks()) {
                int part = stages.part(tank.key());
                if (now.has(part) && next != null && !next.has(part)) {
                    step.goes[now.tanks()[part]] = true;
                }
            }
            steps.add(step);
        }
        return new StagePlan(parts.tanks().stream().mapToInt(tank -> stages.part(tank.key())).toArray(), steps);
    }

    /**
     * What there is to get from each stage, the present one first, of a ship that weighs {@code mass} kg now. {@code in}
     * tells how much is in each of the {@code tanks}, in kg, which are those that this was made for.
     */
    public List<Stage> stages(double mass, Collection<ShipParts.Tank> tanks, ToDoubleFunction<ShipParts.Tank> in) {
        if (steps.isEmpty() || tanks.size() != partOf.length) {
            return List.of(); // it is being rebuilt
        }
        int parts = steps.getFirst().tanks.length;
        double[] fuel = new double[parts];
        double[] oxidizer = new double[parts];
        double[] fuelFits = new double[parts];
        double[] oxidizerFits = new double[parts];
        int i = 0;
        for (ShipParts.Tank tank : tanks) {
            int part = partOf[i++];
            (tank.oxidizer() ? oxidizer : fuel)[part] += in.applyAsDouble(tank);
            (tank.oxidizer() ? oxidizerFits : fuelFits)[part] += tank.capacity();
        }
        // What is there now, before any of it is burnt by earlier stages.
        double[] fuelNow = fuel.clone();
        double[] oxidizerNow = oxidizer.clone();
        List<Stage> stages = new ArrayList<>();
        double dropped = 0;
        for (Step step : steps) {
            for (int part = 0; part < parts; part++) {
                if (step.tanks[part] < 0) {
                    mass -= fuel[part] + oxidizer[part];
                    fuel[part] = 0;
                    oxidizer[part] = 0;
                }
            }
            mass -= step.dropped - dropped;
            dropped = step.dropped;
            Burnt burnt = burn(step, mass, fuel, oxidizer, step == steps.getLast());
            mass -= burnt.kg;
            double now = 0;
            double most = 0;
            for (int tank = 0; tank < step.flow.length; tank++) {
                if (step.flow[tank] > 0) {
                    now += usable(step, tank, fuelNow, oxidizerNow);
                    most += usable(step, tank, fuelFits, oxidizerFits);
                }
            }
            stages.add(new Stage((int) Math.round(burnt.speed), (int) Math.round(burnt.seconds),
                    most > 0 ? (int) Math.round(100 * now / most) : 0));
        }
        return stages;
    }

    private record Burnt(double speed, double seconds, double kg) {
    }

    /** Burns what {@code step} has until all is used up that the next drop takes away, or the {@code last} of it. */
    private static Burnt burn(Step step, double mass, double[] fuel, double[] oxidizer, boolean last) {
        int count = step.flow.length;
        double[] left = new double[count];
        for (int tank = 0; tank < count; tank++) {
            left[tank] = usable(step, tank, fuel, oxidizer);
        }
        double[] all = left.clone();
        double speed = 0;
        double seconds = 0;
        double kg = 0;
        while (true) {
            double push = 0;
            double flow = 0;
            double time = Double.POSITIVE_INFINITY;
            boolean goesOn = false;
            for (int tank = 0; tank < count; tank++) {
                if (step.flow[tank] > 0 && left[tank] > 1.0e-6) {
                    push += step.push[tank];
                    flow += step.flow[tank];
                    time = Math.min(time, left[tank] / step.flow[tank]);
                    goesOn |= last || step.goes[tank];
                }
            }
            double burnt = flow * time;
            if (!goesOn || burnt >= mass - kg) {
                break;
            }
            speed += push / flow * Math.log((mass - kg) / (mass - kg - burnt));
            seconds += time;
            kg += burnt;
            for (int tank = 0; tank < count; tank++) {
                if (step.flow[tank] > 0 && left[tank] > 1.0e-6) {
                    left[tank] = Math.max(0, left[tank] - step.flow[tank] * time);
                }
            }
        }
        for (int part = 0; part < fuel.length; part++) {
            int tank = step.tanks[part];
            if (tank >= 0 && all[tank] > left[tank]) {
                // From all tanks that feed the same engines alike, each kind by its share.
                double used = all[tank] - left[tank];
                double fuels = sum(step, tank, fuel);
                double oxidizers = sum(step, tank, oxidizer);
                fuel[part] -= fuels > 0 ? fuel[part] / fuels * used * PropellantAboard.FUEL_SHARE : 0;
                oxidizer[part] -= oxidizers > 0 ? oxidizer[part] / oxidizers * used * PropellantAboard.OXIDIZER_SHARE : 0;
            }
        }
        return new Burnt(speed, seconds, kg);
    }

    private static double usable(Step step, int tank, double[] fuel, double[] oxidizer) {
        return PropellantAboard.usable(sum(step, tank, fuel), sum(step, tank, oxidizer));
    }

    private static double sum(Step step, int tank, double[] amounts) {
        double sum = 0;
        for (int part = 0; part < amounts.length; part++) {
            sum += step.tanks[part] == tank ? amounts[part] : 0;
        }
        return sum;
    }
}
