package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.chabelabela.worldengine.level.Outside;
import io.github.chabelabela.worldengine.ship.ride.AheadOfLand;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import io.github.chabelabela.worldengine.ship.ride.ShipAim;
import io.github.chabelabela.worldengine.ship.ride.ShipUse;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Rays hit ships, those near a ship's block are found where the ship is, and nothing is built into them (M2d). It rains
 * below the clouds only (M4). No one aboard a ship keeps the server waiting for land (M5h). */
@Mixin(Level.class)
abstract class LevelMixin implements LevelAccessor {
    @Override
    public BlockHitResult clip(ClipContext context) {
        return ShipAim.clip((Level) (Object) this, context, LevelAccessor.super.clip(context));
    }

    @Override
    public boolean isUnobstructed(BlockState state, BlockPos pos, CollisionContext context) {
        return LevelAccessor.super.isUnobstructed(state, pos, context)
                && ShipUse.unobstructed((Level) (Object) this, state, pos, context);
    }

    /** This is asked for every block: an {@code Inject}, which makes an object each time, would make that a tenth slower. */
    @ModifyExpressionValue(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/Level;getChunkSource()Lnet/minecraft/world/level/chunk/ChunkSource;"))
    private ChunkSource worldengine$aheadOfLand(ChunkSource usual, int x, int z, ChunkStatus status, boolean load) {
        return AheadOfLand.isAboard() ? AheadOfLand.source(usual, x, z, status, load) : usual;
    }

    /** Hoppers, chests and beacons look for things around them in their plot. */
    @ModifyVariable(method = {
        "getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;",
        "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;Ljava/util/List;I)V"},
            at = @At("HEAD"), argsOnly = true)
    private AABB worldengine$aroundShip(AABB box) {
        return Plots.toWorld((Level) (Object) this, box);
    }

    @Inject(method = "precipitationAt", at = @At("HEAD"), cancellable = true)
    private void worldengine$dryAboveTheClouds(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> cir) {
        if (!Outside.isBelowTheClouds((Level) (Object) this, pos)) {
            cir.setReturnValue(Biome.Precipitation.NONE);
        }
    }

    /** Enchanting tables and spawners look for whoever is near them. */
    @Override
    public Player getNearestPlayer(double x, double y, double z, double range, Predicate<Entity> predicate) {
        Vec3 at = Plots.toWorld((Level) (Object) this, new Vec3(x, y, z));
        return LevelAccessor.super.getNearestPlayer(at.x, at.y, at.z, range, predicate);
    }

    @Override
    public boolean hasNearbyAlivePlayer(double x, double y, double z, double range) {
        Vec3 at = Plots.toWorld((Level) (Object) this, new Vec3(x, y, z));
        return LevelAccessor.super.hasNearbyAlivePlayer(at.x, at.y, at.z, range);
    }
}
