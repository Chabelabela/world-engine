package io.github.chabelabela.worldengine.client.ship;

/** A sound that may be a ship's block's (M2d): every sound with a place, by {@code AbstractSoundInstanceMixin}. */
public interface PlotSound {
    /** True if it sounds in a ship's plot, and so is heard wherever that ship is. */
    boolean worldengine$inPlot();
}
