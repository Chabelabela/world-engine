package io.github.chabelabela.worldengine.ship.ride;

import io.github.chabelabela.worldengine.nativebridge.ShipBlocks;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CushionItem;
import net.minecraft.world.item.HangingEntityItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Using ships' blocks and building on them (M2d). While vanilla uses a block of a ship, the player seems to be in the
 * ship's plot, where and turned as they are in the ship: so furnaces face them, slabs go where they point, and so on,
 * however the ship is turned.
 */
public final class ShipUse {
    /** An entity that can seem to be somewhere else for a while: every entity, by {@code EntityMixin}. */
    public interface Guest {
        /** Seems to be at {@code position}, looking that way, for everyone who asks, without having moved there. */
        void worldengine$seem(Vec3 position, float yRot, float xRot);

        /** Is where it was again; or, if it was moved meanwhile, where that is in the world. */
        void worldengine$beBack();

        /** Where it really is while it seems to be somewhere else; null while it doesn't. */
        Vec3 worldengine$really();
    }

    private ShipUse() {
    }

    /** True while {@code entity} seems to be in a ship's plot. */
    public static boolean seems(Entity entity) {
        return ((Guest) entity).worldengine$really() != null;
    }

    /** Where {@code entity} really is, though it may seem to be in a plot. */
    private static Vec3 position(Entity entity) {
        Vec3 really = ((Guest) entity).worldengine$really();
        return really == null ? entity.position() : really;
    }

    /** {@code vanilla}'s use of the block {@code hit} by {@code player}, who holds {@code stack}. */
    public static InteractionResult use(Player player, ItemStack stack, BlockHitResult hit,
            Supplier<InteractionResult> vanilla) {
        RideShip ship = Plots.at(player.level(), hit.getBlockPos());
        if (ship == null || seems(player)) {
            return vanilla.get();
        }
        String refusal = refusal(player, stack, player.level().getBlockState(hit.getBlockPos()));
        if (refusal != null) {
            player.sendOverlayMessage(Component.literal(refusal));
            return InteractionResult.FAIL;
        }
        ShipFrame frame = ShipRides.aimFrame(player, ship);
        Vec3 eyes = ship.toPlot(frame.toShip(player.getEyePosition()));
        float[] look = look(frame, player.getYRot(), player.getXRot());
        Guest guest = (Guest) player;
        guest.worldengine$seem(eyes.subtract(0, player.getEyeHeight(), 0), look[0], look[1]);
        try {
            return vanilla.get();
        } finally {
            guest.worldengine$beBack();
        }
    }

    /** Why {@code player} can't do this aboard a ship, or null if they can. */
    private static String refusal(Player player, ItemStack stack, BlockState state) {
        boolean usesBlock = !player.isSecondaryUseActive()
                || player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty();
        if (usesBlock && !player.isSpectator()) {
            if (state.getBlock() instanceof AbstractBedBlock) {
                return "You can't sleep aboard a ship yet";
            }
            if (state.getBlock() instanceof RespawnAnchorBlock) {
                return "Respawn anchors don't work aboard ships yet";
            }
        }
        if (stack.getItem() instanceof HangingEntityItem || stack.getItem() instanceof CushionItem) {
            return "That can't be put up aboard a ship yet";
        }
        return null;
    }

    /** The yaw and pitch in the ship's frame of a look that has these in the world. */
    static float[] look(ShipFrame frame, float yRot, float xRot) {
        Vec3 look = frame.turnToShip(Vec3.directionFromRotation(xRot, yRot));
        Vec3 heading = look;
        if (look.horizontalDistanceSqr() < 1.0E-4) {
            // Straight up or down: the heading is where the top of the view points, or the bottom.
            heading = frame.turnToShip(Vec3.directionFromRotation(xRot - 90, yRot)).scale(look.y < 0 ? 1 : -1);
        }
        return new float[] {(float) Math.toDegrees(Mth.atan2(-heading.x, heading.z)),
            (float) -Math.toDegrees(Math.asin(Mth.clamp(look.y, -1, 1)))};
    }

    /** Whether {@code player} reaches the block {@code pos} of {@code ship}'s plot from {@code range} away. */
    public static boolean reaches(Player player, RideShip ship, BlockPos pos, double range) {
        Vec3 eyes = ship.toPlot(ShipRides.aimFrame(player, ship).toShip(player.getEyePosition()));
        return new AABB(pos).distanceToSqr(eyes) < range * range;
    }

    /**
     * Whether {@code state} can be put at {@code pos}: false if that is in the plot of a ship that is as big as it may
     * get, outside the plot of the ship it is built on, or if someone or something stands in the way there.
     */
    public static boolean unobstructed(Level level, BlockState state, BlockPos pos, CollisionContext context) {
        RideShip ship = Plots.at(level, pos);
        if (ship == null) {
            // Whoever builds a ship can't build past the edge of its plot.
            return !(context instanceof EntityCollisionContext by) || by.getEntity() == null || !seems(by.getEntity());
        }
        if (ship instanceof ShipRecord record && record.blockCount() >= ShipBlocks.MAX_BLOCKS
                && level.getBlockState(pos).isAir()) {
            return false;
        }
        VoxelShape shape = state.getCollisionShape(level, pos, context);
        if (shape.isEmpty()) {
            return true;
        }
        BlockPos at = pos.subtract(ship.anchor());
        // Whoever stands in the way may not have moved with the ship yet; and they stand along it, so their own box may
        // reach less far than they do.
        AABB bounds = shape.bounds().move(at);
        AABB world = ship.frame().worldBox(bounds).minmax(ship.before().worldBox(bounds));
        for (Entity entity : level.getEntities((Entity) null, world.inflate(2),
                other -> !other.isRemoved() && other.blocksBuilding)) {
            ShipFrame frame = ShipRides.aimFrame(entity, ship);
            Riding riding = Riding.of(entity);
            Direction up = riding != null && riding.ship == ship.id() ? riding.up : frame.up(null);
            AABB box = ShipRides.aboveFeet(frame.toShip(position(entity)), up, entity.getBbWidth(),
                    entity.getBbHeight()).deflate(1.0E-4);
            for (AABB part : shape.toAabbs()) {
                if (part.move(at).intersects(box)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Whether a liquid may be poured at {@code pos}: ships have none yet. Tells {@code user} if not. */
    public static boolean pours(Level level, BlockPos pos, Entity user) {
        if (Plots.at(level, pos) == null) {
            return true;
        }
        if (user instanceof Player player) {
            player.sendOverlayMessage(Component.literal("Liquids can't be poured aboard a ship yet"));
        }
        return false;
    }

    /** The plot block that {@code entity}, which has fallen on a ship, is in; null if it lies on none. */
    public static BlockPos landedIn(Entity entity) {
        Riding riding = Riding.of(entity);
        RideShip ship = ShipRides.shipOf(entity);
        if (ship == null || !riding.standing) {
            return null;
        }
        Vec3 place = ShipRides.frame(riding, ship).toShip(entity.position());
        // A little above its feet, which may be a little in the block below.
        return BlockPos.containing(ship.toPlot(place.add(ShipRides.up(riding.up).scale(0.1))));
    }
}
