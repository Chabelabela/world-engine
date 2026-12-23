package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import io.github.chabelabela.worldengine.client.SeamView;
import io.github.chabelabela.worldengine.client.ship.ClientRiders;
import io.github.chabelabela.worldengine.ship.ride.Riding;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A teleport takes a player off their ship; the server puts them back aboard if that is where they are (M2d). */
@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin {
    @Inject(method = "handleMovePlayer", at = @At("HEAD"))
    private void worldengine$teleporting(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.isSameThread() && minecraft.player != null) {
            SeamView.teleportedFrom(minecraft.player.getX(), minecraft.player.getZ());
        }
    }

    @Inject(method = "handleMovePlayer", at = @At("TAIL"))
    private void worldengine$teleported(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null && !player.isPassenger()) {
            ClientRiders.teleported(player);
        }
    }

    /** As {@code EntityMixin} for the positions vanilla eases, for one too far from where it is shown to be eased. */
    @WrapWithCondition(method = "handleEntityPositionSync", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;snapTo(Lnet/minecraft/world/phys/Vec3;FF)V"))
    private boolean worldengine$keepPlaceInShip(Entity entity, Vec3 position, float yRot, float xRot) {
        Riding riding = Riding.of(entity);
        return riding == null || !riding.isTold();
    }
}
