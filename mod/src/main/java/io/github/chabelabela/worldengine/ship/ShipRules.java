package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;

/** What a world's owner can turn off about ships. */
public final class ShipRules {
    /** Whether ships break and burn, and those aboard with them. */
    public static final GameRule<Boolean> DAMAGE = GameRuleBuilder.forBoolean(true).category(GameRuleCategory.MISC)
            .buildAndRegister(WorldEngineMod.id("ship_damage"));

    private ShipRules() {
    }

    /** Makes the rules known. Call once, from the mod initializer. */
    public static void register() {
    }
}
