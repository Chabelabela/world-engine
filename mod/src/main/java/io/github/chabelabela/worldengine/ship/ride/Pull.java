package io.github.chabelabela.worldengine.ship.ride;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * What pulls on those aboard a ship in orbit (M3c). They fall round the planet just as their ship does, so by itself
 * nothing does. {@code aft} is where they stay behind while the ship's engines push it, in the ship's frame and in
 * times the weight they have on home. With {@code gravity}, everything near the ship's blocks has its usual weight
 * towards the ship's floor, whatever the engines do.
 */
public record Pull(boolean gravity, Vec3 aft) {
    public static final Pull NONE = new Pull(false, Vec3.ZERO);
    private static final Vec3 DOWN = new Vec3(0, -1, 0);

    /** What pulls at {@code place} of a ship whose blocks fill {@code box}. */
    public Vec3 at(AABB box, Vec3 place) {
        return gravity && box.inflate(ShipRides.REACH).contains(place) ? DOWN : aft;
    }
}
