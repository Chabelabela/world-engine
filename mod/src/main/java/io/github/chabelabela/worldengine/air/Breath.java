package io.github.chabelabela.worldengine.air;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.ship.ShipRules;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Breathing where there is nothing to breathe (M5g). As under water, everyone holds out as long as they have air left,
 * and then gets hurt; what doesn't need to breathe doesn't. A whole {@link SpaceSuit} has air of its own, in space and
 * under water. It fills up again wherever one can breathe.
 */
public final class Breath {
    public static final ResourceKey<DamageType> VACUUM =
            ResourceKey.create(Registries.DAMAGE_TYPE, WorldEngineMod.id("vacuum"));
    /** How often a suit's air is counted, in ticks: every change is sent to all who see it. */
    private static final int EVERY = 20;
    /** When who wears it is told how much is left, in ticks of air. */
    private static final int[] TOLD = {0, 1_200, 3_600};

    private Breath() {
    }

    /** What there is for someone to breathe. */
    public enum Lack {
        /** Air, or a suit's. */
        NONE,
        /** They are under water, as vanilla knows it. */
        WATER,
        /** There is nothing round them. */
        VACUUM
    }

    /**
     * What {@code entity} lacks this tick, {@code water} telling whether its eyes are under water ({@code
     * LivingEntityMixin}).
     */
    public static Lack lack(LivingEntity entity, ServerLevel level, boolean water) {
        return lack(entity, level, water, level.getGameTime());
    }

    /** Has {@code entity} breathe as in tick {@code time}. For tests. */
    public static void count(LivingEntity entity, ServerLevel level, long time) {
        lack(entity, level, false, time);
    }

    private static Lack lack(LivingEntity entity, ServerLevel level, boolean water, long time) {
        Lack lack = water ? Lack.WATER : inVacuum(entity, level) ? Lack.VACUUM : Lack.NONE;
        ItemStack tank = SpaceSuit.tank(entity);
        if (tank.isEmpty()) {
            return lack;
        }
        int left = SpaceSuit.air(tank);
        boolean counts = (time + entity.getId()) % EVERY == 0;
        if (lack == Lack.NONE) {
            if (counts && left < SpaceSuit.AIR) {
                SpaceSuit.setAir(tank, Math.min(left + EVERY * SpaceSuit.AIR / SpaceSuit.FILLS_IN, SpaceSuit.AIR));
            }
            return lack;
        }
        if (left <= 0 || !SpaceSuit.whole(entity)) {
            return lack;
        }
        if (counts && !(entity instanceof Player player && player.getAbilities().invulnerable)) {
            int now = Math.max(0, left - EVERY);
            SpaceSuit.setAir(tank, now);
            if (entity instanceof ServerPlayer player) {
                tell(player, left, now);
            }
        }
        return Lack.NONE;
    }

    private static void tell(ServerPlayer player, int before, int now) {
        for (int mark : TOLD) {
            if (before > mark && now <= mark) {
                player.sendOverlayMessage(mark == 0
                        ? Component.translatable("hud.worldengine.suit.empty").withStyle(ChatFormatting.RED)
                        : Component.translatable("hud.worldengine.suit.left", mark / 1_200)
                                .withStyle(ChatFormatting.GOLD));
                return;
            }
        }
    }

    private static boolean inVacuum(LivingEntity entity, ServerLevel level) {
        return UniverseTime.isUniverse(level) && level.getGameRules().get(ShipRules.VACUUM)
                && !Air.at(level, entity.getEyePosition());
    }

    /** What hurts those who have run out of air in space. */
    public static DamageSource vacuum(ServerLevel level) {
        return new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(VACUUM));
    }
}
