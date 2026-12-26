package io.github.chabelabela.worldengine.client.air;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.air.Air;
import io.github.chabelabela.worldengine.air.SpaceSuit;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/** How much air is left in the player's Space Suit (M5g): shown while they may need it, or it isn't full. */
public final class SuitGauge {
    private static final int BACK = 0xA0101318;
    private static final int LABEL = 0xFF9AA3AD;
    private static final int EMPTY = 0xFF2C2F34;
    private static final int LINE = 10;
    private static final int WIDTH = 84;

    private SuitGauge() {
    }

    /** Call once, from the client initializer. */
    public static void register() {
        HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, WorldEngineMod.id("suit_gauge"),
                SuitGauge::draw);
    }

    private static void draw(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || player.isSpectator()) {
            return;
        }
        ItemStack tank = SpaceSuit.tank(player);
        if (tank.isEmpty() || minecraft.gui.hud.getDebugOverlay().showDebugScreen()) {
            return;
        }
        int air = SpaceSuit.air(tank);
        boolean needed = player.isUnderWater() || !Air.outside(player.level(), player.getEyePosition());
        if (!needed && air >= SpaceSuit.AIR) {
            return;
        }
        Font font = minecraft.font;
        boolean whole = SpaceSuit.whole(player);
        Component label = Component.translatable(whole ? "hud.worldengine.suit" : "hud.worldengine.suit.parts");
        int colour = whole ? SpaceSuit.colour(air) : SpaceSuit.colour(0);
        int x = 4;
        int bottom = graphics.guiHeight() - 4;
        int top = bottom - LINE - 10;
        graphics.fill(x, top, x + WIDTH, bottom, BACK);
        graphics.text(font, label, x + 4, top + 4, whole ? LABEL : colour, false);
        if (whole) {
            String time = SpaceSuit.time(air);
            graphics.text(font, time, x + WIDTH - 4 - font.width(time), top + 4, colour, false);
        }
        int full = WIDTH - 8;
        graphics.fill(x + 4, bottom - 6, x + 4 + full, bottom - 4, EMPTY);
        graphics.fill(x + 4, bottom - 6, x + 4 + Math.round((float) full * air / SpaceSuit.AIR), bottom - 4, colour);
    }
}
