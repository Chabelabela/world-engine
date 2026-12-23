package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.chabelabela.worldengine.ship.ride.ShipHit;
import io.github.chabelabela.worldengine.ship.ride.ShipUse;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;

/** The client's player uses ships' blocks as they are in the ship, and says so to the server (M2d, {@link ShipUse}). */
@Mixin(MultiPlayerGameMode.class)
abstract class MultiPlayerGameModeMixin {
    @WrapMethod(method = "useItemOn")
    private InteractionResult worldengine$hitInPlot(LocalPlayer player, InteractionHand hand, BlockHitResult hit,
            Operation<InteractionResult> original) {
        return original.call(player, hand, ShipHit.toUse(hit));
    }

    @WrapMethod(method = "performUseItemOn")
    private InteractionResult worldengine$useInShip(LocalPlayer player, InteractionHand hand, BlockHitResult hit,
            Operation<InteractionResult> original) {
        return ShipUse.use(player, player.getItemInHand(hand), hit, () -> original.call(player, hand, hit));
    }
}
