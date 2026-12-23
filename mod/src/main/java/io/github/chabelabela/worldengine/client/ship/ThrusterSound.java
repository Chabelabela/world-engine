package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.ship.fly.ShipParts;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** The roar of one ship's thrusters, from the middle of those that burn. */
final class ThrusterSound extends AbstractTickableSoundInstance {
    private static final SoundEvent EVENT = SoundEvent.createVariableRangeEvent(WorldEngineMod.id("thruster"));
    /** It gets louder and quieter by at most this much per tick. */
    private static final float STEP = 0.08F;

    private final ClientShip ship;

    ThrusterSound(ClientShip ship) {
        super(EVENT, SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
        this.ship = ship;
        looping = true;
        delay = 0;
        volume = 0.01F;
        follow();
    }

    /** How hard {@code ship}'s thrusters burn, all together: 1 for one at full power. */
    static double power(ClientShip ship) {
        double power = 0;
        for (ShipParts.Thruster thruster : ship.parts.thrusters()) {
            power += thruster.power(ship.throttle());
        }
        return power;
    }

    /** Goes where the burning thrusters are, and returns how hard they burn. */
    private double follow() {
        double power = 0;
        Vec3 middle = Vec3.ZERO;
        for (ShipParts.Thruster thruster : ship.parts.thrusters()) {
            double p = thruster.power(ship.throttle());
            power += p;
            middle = middle.add(new Vec3(thruster.x() + 0.5, thruster.y() + 0.5, thruster.z() + 0.5).scale(p));
        }
        if (power > 0 && ship.placed()) {
            Vec3 at = ship.frame().toWorld(middle.scale(1 / power));
            x = at.x;
            y = at.y;
            z = at.z;
        }
        return power;
    }

    @Override
    public void tick() {
        double power = ship.closed() ? 0 : follow();
        float wanted = power <= 0 ? 0 : (float) Math.min(1, 0.35 + 0.2 * Math.log1p(power));
        volume += Math.clamp(wanted - volume, -STEP, STEP);
        pitch = (float) (0.75 + 0.35 * Math.min(1, power / Math.max(1, ship.parts.thrusters().size())));
        if (power <= 0 && volume <= 0.01F) {
            stop();
        }
    }

    @Override
    public boolean canStartSilent() {
        return true;
    }
}
