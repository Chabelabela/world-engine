package io.github.chabelabela.worldengine.content;

import io.github.chabelabela.worldengine.ship.ShipAssembly;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.ride.Plots;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/** Using a Ship Core with an empty hand turns the structure it is part of into a ship ({@link ShipAssembly}). */
public final class ShipCoreBlock extends Block {
    public ShipCoreBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
            BlockHitResult hit) {
        if (!(level instanceof ServerLevel server)) {
            return InteractionResult.SUCCESS;
        }
        ShipHost host = ShipHost.of(server);
        if (host == null) {
            tell(player, "Ships need a World Engine world, with its native core loaded");
            return InteractionResult.FAIL;
        }
        if (Plots.at(level, pos) instanceof ShipRecord ship) {
            tell(player, String.format(Locale.ROOT, "Ship %d: %,d blocks", ship.id(), ship.blockCount()));
            return InteractionResult.SUCCESS_SERVER;
        }
        ShipAssembly.Result result = ShipAssembly.assemble(host, pos);
        tell(player, result.ok()
                ? String.format(Locale.ROOT, "Ship %d assembled: %,d blocks", result.ship().id(),
                        result.ship().blockCount())
                : result.error());
        return result.ok() ? InteractionResult.SUCCESS_SERVER : InteractionResult.FAIL;
    }

    private static void tell(Player player, String text) {
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.sendSystemMessage(Component.literal(text));
        }
    }
}
