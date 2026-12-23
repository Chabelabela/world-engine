package io.github.chabelabela.worldengine.ship.ride;

import io.github.chabelabela.worldengine.ship.Shipyard;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * What happens at a ship's blocks happens in its plot, as far as vanilla knows: that is where it plays their sounds,
 * drops what they drop and looks for whoever has them open. These turn such places into the ones in the world where the
 * ship is. Places that are in no ship's plot stay as they are.
 */
public final class Plots {
    /** Whatever appears this near to someone aboard, in blocks, is aboard with them: what they drop or throw. */
    private static final double BESIDE = 1;
    private static final ShipFrame UNTURNED = new ShipFrame(0, 0, 0, 0, 0, 0, 1);

    private Plots() {
    }

    /** The ship of {@code level} whose plot has the column (x, z), or null. */
    public static RideShip at(Level level, double x, double z) {
        if (level == null || x < Shipyard.ORIGIN_X || !(x < Integer.MAX_VALUE) || !(z >= Shipyard.ORIGIN_Z)
                || !(z < Integer.MAX_VALUE)) {
            return null;
        }
        int plot = Shipyard.plotAt((int) x, (int) z);
        if (plot >= 0) {
            for (RideShip ship : RideShips.in(level)) {
                BlockPos anchor = ship.anchor();
                if (Shipyard.plotAt(anchor.getX(), anchor.getZ()) == plot) {
                    return ship;
                }
            }
        }
        return null;
    }

    /** The ship of {@code level} whose plot has {@code pos}, or null. */
    public static RideShip at(Level level, BlockPos pos) {
        return at(level, pos.getX(), pos.getZ());
    }

    /** The place in {@code ship} of a place in its plot. */
    public static Vec3 toShip(RideShip ship, Vec3 plot) {
        BlockPos anchor = ship.anchor();
        return new Vec3(plot.x - anchor.getX(), plot.y - anchor.getY(), plot.z - anchor.getZ());
    }

    /** Where {@code at} is in the world, if it is in a ship's plot; otherwise {@code at} itself. */
    public static Vec3 toWorld(Level level, Vec3 at) {
        RideShip ship = at(level, at.x, at.z);
        return ship == null ? at : ship.frame().toWorld(toShip(ship, at));
    }

    /** The world box around {@code box}, if it is in a ship's plot; otherwise {@code box} itself. */
    public static AABB toWorld(Level level, AABB box) {
        Vec3 centre = box.getCenter();
        RideShip ship = at(level, centre.x, centre.z);
        if (ship == null) {
            return box;
        }
        BlockPos anchor = ship.anchor();
        return ship.frame().worldBox(box.move(-anchor.getX(), -anchor.getY(), -anchor.getZ()));
    }

    /**
     * {@code entity} is about to appear in the level. In a ship's plot (dropped by a block, put down by an item, shot by
     * a dispenser), it appears at the ship instead, moving with it. In the world, beside someone aboard (what they drop
     * or shoot), it has the ship's speed as they do.
     */
    public static void appear(Level level, Entity entity) {
        if (entity instanceof Player) {
            return;
        }
        RideShip ship = at(level, entity.getX(), entity.getZ());
        if (ship == null) {
            ship = besideSomeoneAboard(level, entity);
            if (ship != null) {
                goAlong(entity, ship);
            }
            return;
        }
        ShipFrame frame = ship.frame();
        entity.setPos(frame.toWorld(toShip(ship, entity.position())));
        entity.setDeltaMovement(frame.turnToWorld(entity.getDeltaMovement()));
        float turn = UNTURNED.yawTo(frame);
        entity.setYRot(entity.getYRot() + turn);
        if (entity instanceof LivingEntity living) {
            living.yBodyRot += turn;
            living.yHeadRot += turn;
        }
        entity.setOldPosAndRot();
        goAlong(entity, ship);
    }

    private static RideShip besideSomeoneAboard(Level level, Entity entity) {
        AABB box = null;
        for (RideShip ship : RideShips.in(level)) {
            if (ship.worldBox().inflate(ShipRides.REACH).contains(entity.position())) {
                box = box == null ? entity.getBoundingBox().inflate(BESIDE) : box;
                List<Entity> aboard = level.getEntities(entity, box, other -> Riding.ship(other) == ship.id());
                if (!aboard.isEmpty()) {
                    return ship;
                }
            }
        }
        return null;
    }

    /**
     * {@code entity}, whose velocity is relative to {@code ship}, goes along with it: aboard it or, if that can't be,
     * with its speed.
     */
    private static void goAlong(Entity entity, RideShip ship) {
        if (ShipRides.takesPart(entity)) {
            ShipRides.board(entity, ship);
        } else {
            entity.setDeltaMovement(entity.getDeltaMovement().add(ship.velocityAt(entity.position())));
        }
    }
}
