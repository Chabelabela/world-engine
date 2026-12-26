package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.Vec3i;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** The noise of those of one ship's parts that run, all of a {@link Kind}, from the middle of them. */
final class PartSound extends AbstractTickableSoundInstance {
    /** It gets louder and quieter by at most this much per tick. */
    private static final float STEP = 0.08F;
    /** Air that glows as brightly as it can roars like so many thrusters. */
    private static final int LOUDEST = 12;

    enum Kind {
        THRUSTERS("thruster"), PROPELLERS("propeller"), JETS("gas_jets"), AIR("hot_air");

        private final SoundEvent event;

        Kind(String name) {
            event = SoundEvent.createVariableRangeEvent(WorldEngineMod.id(name));
        }

        /** How many {@code ship} has. */
        private int count(ClientShip ship) {
            return switch (this) {
                case THRUSTERS -> ship.parts.thrusters().size();
                case PROPELLERS -> ship.parts.propellers().size();
                case JETS -> ship.parts.jets().size();
                case AIR -> LOUDEST;
            };
        }

        /** Adds up how hard they run, and where. */
        private Running of(ClientShip ship) {
            Running running = new Running();
            switch (this) {
                case THRUSTERS -> {
                    for (ShipParts.Thruster t : ship.parts.thrusters()) {
                        running.add(t.x(), t.y(), t.z(), ship.power(t));
                    }
                }
                case PROPELLERS -> {
                    for (ShipParts.Propeller p : ship.parts.propellers()) {
                        running.add(p.x(), p.y(), p.z(), Math.abs(p.power(ship.throttle())));
                    }
                }
                case JETS -> {
                    for (ShipParts.Jets j : ship.parts.jets()) {
                        running.add(j.x(), j.y(), j.z(), ship.hisses(j) ? 1 : 0);
                    }
                }
                case AIR -> {
                    if (ship.air.glow() > 0.02 && ship.box() != null) {
                        Vec3 middle = ship.box().getCenter();
                        running.add((int) middle.x, (int) middle.y, (int) middle.z, LOUDEST * ship.air.glow());
                    }
                }
            }
            return running;
        }
    }

    /** 1 is one part at full power; the place is that of each part, times its power. */
    private static final class Running {
        double power;
        double x;
        double y;
        double z;

        void add(int x, int y, int z, double power) {
            this.power += power;
            this.x += power * (x + 0.5);
            this.y += power * (y + 0.5);
            this.z += power * (z + 0.5);
        }
    }

    private final ClientShip ship;
    private final Kind kind;

    PartSound(ClientShip ship, Kind kind) {
        super(kind.event, SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
        this.ship = ship;
        this.kind = kind;
        looping = true;
        delay = 0;
        volume = 0.01F;
        follow();
    }

    static boolean runs(ClientShip ship, Kind kind) {
        return kind.of(ship).power > 0;
    }

    /** Goes where the running parts are, and returns how hard they run. */
    private double follow() {
        Running running = kind.of(ship);
        if (running.power > 0 && ship.placed()) {
            Vec3 at = ship.frame().toWorld(new Vec3(running.x, running.y, running.z).scale(1 / running.power));
            x = at.x;
            y = at.y;
            z = at.z;
        }
        return running.power;
    }

    @Override
    public void tick() {
        double power = ship.closed() ? 0 : follow();
        float wanted = power <= 0 ? 0 : (float) Math.min(1, 0.35 + 0.2 * Math.log1p(power));
        volume += Math.clamp(wanted - volume, -STEP, STEP);
        pitch = (float) (0.75 + 0.35 * Math.min(1, power / Math.max(1, kind.count(ship))));
        if (power <= 0 && volume <= 0.01F) {
            stop();
        }
    }

    @Override
    public boolean canStartSilent() {
        return true;
    }
}
