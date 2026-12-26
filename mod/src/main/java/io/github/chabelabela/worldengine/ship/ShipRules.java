package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;

/** What a world's owner can turn off about ships and space. */
public final class ShipRules {
    /** Whether ships break and burn, and those aboard with them. */
    public static final GameRule<Boolean> DAMAGE = GameRuleBuilder.forBoolean(true).category(GameRuleCategory.MISC)
            .buildAndRegister(WorldEngineMod.id("ship_damage"));

    /** Whether those who breathe need air in space and on worlds without it (M5g). */
    public static final GameRule<Boolean> VACUUM = GameRuleBuilder.forBoolean(true).category(GameRuleCategory.PLAYER)
            .buildAndRegister(WorldEngineMod.id("vacuum"));

    private ShipRules() {
    }

    /** Makes the rules known. Call once, from the mod initializer. */
    public static void register() {
    }
}
