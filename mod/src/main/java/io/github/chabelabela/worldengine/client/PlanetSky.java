package io.github.chabelabela.worldengine.client;

import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.SkyRenderState;

/** What Minecraft's sky renderer does more for World Engine. */
public interface PlanetSky {
    /** Draws the planets over what a shaderpack has drawn, if one is in use ({@link OverPack}). */
    void worldengine$overPack(SkyRenderState state, CameraRenderState camera);
}
