package io.github.chabelabela.worldengine.ship.ride;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * Where the eyes of an entity aboard a tilted ship are: it stands along the ship, so its eyes are over its feet the
 * way the ship is up, not the way the world is. Otherwise they could be inside a wall it stands next to.
 */
public final class RideEyes {
    private RideEyes() {
    }

    /** {@code eyes}, above {@code entity}'s feet as vanilla has them, moved to where it leans. */
    public static Vec3 lean(Entity entity, Vec3 eyes, float partialTick) {
        return lean(entity, eyes, entity.getEyeHeight(), partialTick);
    }

    /** As above, for eyes that are {@code height} above the feet. */
    public static Vec3 lean(Entity entity, Vec3 eyes, double height, float partialTick) {
        Riding riding = Riding.of(entity);
        if (riding == null || riding.upright() || ShipUse.seems(entity)) {
            return eyes;
        }
        Vec3 lean = riding.lean(partialTick);
        return new Vec3(eyes.x + lean.x * height, eyes.y + (lean.y - 1) * height, eyes.z + lean.z * height)
                .add(riding.aside(entity, partialTick));
    }

    /** The height {@code y} of vanilla's eyes, as low as {@code entity}'s are by its lean. */
    public static double lean(Entity entity, double y) {
        Riding riding = Riding.of(entity);
        return riding == null || riding.upright() || ShipUse.seems(entity) ? y
                : y + (riding.lean(1).y - 1) * entity.getEyeHeight() + riding.aside(entity, 1).y;
    }
}
