package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.chabelabela.worldengine.ship.ride.AheadOfLand;
import io.github.chabelabela.worldengine.ship.ride.HostRiders;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import io.github.chabelabela.worldengine.ship.ride.ShipJump;
import java.util.Set;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Moves of players aboard ships are taken, and checked, relative to the ship (M2d, {@link HostRiders}). */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerImplMixin implements HostRiders.Listener {
    @Shadow
    public ServerPlayer player;
    @Shadow
    private Vec3 awaitingPositionFromClient;

    @Override
    public void worldengine$movedAlong() {
        if (awaitingPositionFromClient != null) {
            awaitingPositionFromClient = player.position();
        }
    }

    @WrapMethod(method = "handlePlayerPositionChange")
    private void worldengine$moveInShip(double x, double y, double z, float yRot, float xRot, boolean onGround,
            boolean horizontalCollision, Operation<Void> original) {
        ShipJump.Look look = HostRiders.look(player, new ShipJump.Look(yRot, xRot));
        AheadOfLand.during(player, () -> HostRiders.move(player, x, y, z, (toX, toY, toZ) -> original.call(toX, toY, toZ,
                look.yaw(), look.pitch(), onGround, horizontalCollision)));
    }

    @Inject(method = "teleport(Lnet/minecraft/world/entity/PositionMoveRotation;Ljava/util/Set;)V", at = @At("TAIL"))
    private void worldengine$teleported(PositionMoveRotation destination, Set<Relative> relatives, CallbackInfo ci) {
        HostRiders.teleported(player);
    }

    /** A ship's deck is something to stand on, though not where vanilla looks for it. */
    @ModifyReturnValue(method = "noBlocksAround", at = @At("RETURN"))
    private boolean worldengine$deckBelow(boolean none, Entity entity) {
        return none && Riding.ship(entity) == 0;
    }

    /** The world around a ship was somewhere else when the client moved. */
    @ModifyReturnValue(method = "isEntityCollidingWithAnythingNew", at = @At("RETURN"))
    private boolean worldengine$onlyTheShip(boolean colliding, LevelReader level, Entity entity, AABB oldBox, double x,
            double y, double z) {
        return colliding && Riding.ship(entity) == 0;
    }
}
