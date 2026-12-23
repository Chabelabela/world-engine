package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * What a ship's block sounds or looks like is told to the players near the ship, not near its plot (M2d). It is still
 * told with its place in the plot: their clients know where that is, and go on knowing as the ship moves.
 */
@Mixin(PlayerList.class)
abstract class PlayerListMixin {
    @Shadow
    @Final
    private MinecraftServer server;

    @WrapMethod(method = "broadcast")
    private void worldengine$aroundShip(Player except, double x, double y, double z, double range,
            ResourceKey<Level> dimension, Packet<?> packet, Operation<Void> original) {
        Vec3 at = Plots.toWorld(server.getLevel(dimension), new Vec3(x, y, z));
        original.call(except, at.x, at.y, at.z, range, dimension, packet);
    }
}
