package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.chabelabela.worldengine.level.FarTiles;
import io.github.chabelabela.worldengine.level.Outside;
import io.github.chabelabela.worldengine.level.SeamMirror;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ride.AheadOfLand;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Every block change vanilla sends to clients passes through {@code ServerLevel.sendBlockUpdated}; edits in an
 * overlap band or the face strip it copies are mirrored to the other side from here (M1e-2), and ship hosts hear which
 * terrain changed (M2b). What happens in ships' plots happens where the ships are (M2d, {@link Plots}). Whoever is far
 * away sees what is built, and no snow falls above the clouds (M4). The server doesn't wait for the land around those
 * aboard ships (M5h).
 */
@Mixin(ServerLevel.class)
abstract class ServerLevelMixin {
    @Inject(method = "sendBlockUpdated", at = @At("HEAD"))
    private void worldengine$mirrorSeamEdits(BlockPos pos, BlockState old, BlockState current, int flags,
            CallbackInfo ci) {
        SeamMirror.onBlockUpdated((ServerLevel) (Object) this, pos, current);
        ShipHost.onBlockUpdated((ServerLevel) (Object) this, pos);
    }

    /** Vanilla calls this for every block it sets, whoever is told of it. */
    @Inject(method = "updatePOIOnBlockStateChange", at = @At("HEAD"))
    private void worldengine$changes(BlockPos pos, BlockState old, BlockState now, CallbackInfo ci) {
        ShipHost.onBlockChanged((ServerLevel) (Object) this, pos, old, now);
        FarTiles.onBlockChanged((ServerLevel) (Object) this, pos);
    }

    @ModifyExpressionValue(method = "tickPrecipitation", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;isRaining()Z"))
    private boolean worldengine$noSnowAboveTheClouds(boolean raining, BlockPos pos) {
        ServerLevel self = (ServerLevel) (Object) this;
        return raining && Outside.isBelowTheClouds(self, self.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, pos));
    }

    @WrapMethod(method = "tickNonPassenger")
    private void worldengine$aheadOfLand(Entity entity, Operation<Void> original) {
        AheadOfLand.during(entity, () -> original.call(entity));
    }

    @Inject(method = "addEntity", at = @At("HEAD"))
    private void worldengine$appearAtShip(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        Plots.appear((ServerLevel) (Object) this, entity);
    }

    /** Who sees a particle is who is near the ship; it keeps its place in the plot, as in {@code PlayerListMixin}. */
    @WrapMethod(method = "sendParticles(Lnet/minecraft/server/level/ServerPlayer;ZDDDLnet/minecraft/network/protocol/Packet;)Z")
    private boolean worldengine$particlesAtShip(ServerPlayer player, boolean far, double x, double y, double z,
            Packet<?> packet, Operation<Boolean> original) {
        Vec3 at = Plots.toWorld((ServerLevel) (Object) this, new Vec3(x, y, z));
        return original.call(player, far, at.x, at.y, at.z, packet);
    }

    /** Vanilla shows the cracks in a block to the players around it. */
    @Inject(method = "destroyBlockProgress", at = @At("HEAD"), cancellable = true)
    private void worldengine$cracksInShip(int id, BlockPos pos, int progress, CallbackInfo ci) {
        ServerLevel self = (ServerLevel) (Object) this;
        if (Plots.at(self, pos) == null) {
            return;
        }
        Vec3 at = Plots.toWorld(self, Vec3.atCenterOf(pos));
        for (ServerPlayer player : self.players()) {
            if (player.getId() != id && player.position().distanceToSqr(at) < 1024) {
                player.connection.send(new ClientboundBlockDestructionPacket(id, pos, progress));
            }
        }
        ci.cancel();
    }
}
