package io.github.chabelabela.worldengine.client;

import io.github.chabelabela.worldengine.client.air.SuitGauge;
import io.github.chabelabela.worldengine.client.far.FarOption;
import io.github.chabelabela.worldengine.client.far.FarTerrain;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.client.ship.ShipRenderer;
import io.github.chabelabela.worldengine.client.space.GlobeRenderer;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.renderer.entity.NoopRenderer;

/** World Engine on the client: ships the server sends are kept ({@link ClientShips}) and drawn ({@link ShipRenderer}). */
public final class WorldEngineClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientShips.register();
        SuitGauge.register();
        ShipRenderer.register();
        GlobeRenderer.register();
        FarTerrain.register();
        FarOption.registerCommand();
        WorldEngineDebugEntry.register();
        EntityRendererRegistry.register(WorldEngineBlocks.seat(), NoopRenderer::new);
    }
}
