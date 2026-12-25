package io.github.chabelabela.worldengine.client.air;

/** A client's level, which lightning flashes in for some ticks. */
public interface SkyFlash {
    /** Ticks for which the sky is still lit up, 0 if the player doesn't want to see it. */
    int worldengine$skyFlashTime();
}
