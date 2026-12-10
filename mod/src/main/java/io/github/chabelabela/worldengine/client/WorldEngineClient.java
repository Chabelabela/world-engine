package io.github.chabelabela.worldengine.client;

import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.client.ship.ShipRenderer;
import net.fabricmc.api.ClientModInitializer;

/** World Engine on the client: ships the server sends are kept ({@link ClientShips}) and drawn ({@link ShipRenderer}). */
public final class WorldEngineClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientShips.register();
        ShipRenderer.register();
    }
}
