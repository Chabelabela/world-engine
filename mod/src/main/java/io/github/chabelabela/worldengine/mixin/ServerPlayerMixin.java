package io.github.chabelabela.worldengine.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.chabelabela.worldengine.ship.fly.SeatEntity;
import io.github.chabelabela.worldengine.ship.ride.AheadOfLand;
import io.github.chabelabela.worldengine.ship.ride.HostRiders;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A player who leaves the game aboard a ship comes back aboard it, wherever it has gone since (M2d). The server doesn't
 * wait for the land around those aboard (M5h).
 */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin implements HostRiders.Sleeper {
    @Unique
    private static final String WORLDENGINE$BERTH = "worldengine:aboard";
    @Unique
    private HostRiders.Berth worldengine$berth;

    @Override
    public HostRiders.Berth worldengine$takeBerth() {
        HostRiders.Berth berth = worldengine$berth;
        worldengine$berth = null;
        return berth;
    }

    @WrapMethod(method = "doTick")
    private void worldengine$aheadOfLand(Operation<Void> original) {
        AheadOfLand.during((ServerPlayer) (Object) this, original::call);
    }

    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
    private void worldengine$saveBerth(ValueOutput output, CallbackInfo ci) {
        output.storeNullable(WORLDENGINE$BERTH, HostRiders.Berth.CODEC, HostRiders.berth((ServerPlayer) (Object) this));
    }

    /** What one sits on in a seat isn't saved: the berth says which seat it was, and one sits down in it again. */
    @Inject(method = "saveParentVehicle", at = @At("HEAD"), cancellable = true)
    private void worldengine$noSeat(ValueOutput output, CallbackInfo ci) {
        if (SeatEntity.of((ServerPlayer) (Object) this) != null) {
            ci.cancel();
        }
    }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void worldengine$loadBerth(ValueInput input, CallbackInfo ci) {
        worldengine$berth = input.read(WORLDENGINE$BERTH, HostRiders.Berth.CODEC).orElse(null);
    }
}
