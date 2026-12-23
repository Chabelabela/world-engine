package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chabelabela.worldengine.client.ship.PlotSound;
import io.github.chabelabela.worldengine.ship.Shipyard;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** What sounds in a ship's plot is heard, and shown in the subtitles, from where the ship is (M2d). */
@Mixin(AbstractSoundInstance.class)
abstract class AbstractSoundInstanceMixin implements PlotSound {
    @Shadow
    protected double x;
    @Shadow
    protected double y;
    @Shadow
    protected double z;

    /** Where it was last heard from. */
    @Unique
    private Vec3 worldengine$last;

    @Override
    public boolean worldengine$inPlot() {
        return worldengine$last != null;
    }

    @ModifyReturnValue(method = "getX", at = @At("RETURN"))
    private double worldengine$xAtShip(double original) {
        return original < Shipyard.ORIGIN_X ? original : worldengine$heardAt().x;
    }

    @ModifyReturnValue(method = "getY", at = @At("RETURN"))
    private double worldengine$yAtShip(double original) {
        return x < Shipyard.ORIGIN_X ? original : worldengine$heardAt().y;
    }

    @ModifyReturnValue(method = "getZ", at = @At("RETURN"))
    private double worldengine$zAtShip(double original) {
        return x < Shipyard.ORIGIN_X ? original : worldengine$heardAt().z;
    }

    @Unique
    private Vec3 worldengine$heardAt() {
        Vec3 plot = new Vec3(x, y, z);
        Vec3 at = Plots.toWorld(Minecraft.getInstance().level, plot);
        if (at != plot) {
            worldengine$last = at;
        }
        // The ship may be gone, if this was its last block breaking.
        return worldengine$last == null ? plot : worldengine$last;
    }
}
