package io.github.chabelabela.worldengine.client.space;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.floats.FloatList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;

/** All lines of the map, drawn at once (M3d). {@code ends} has x and y of both ends of each. */
record MapLines(FloatList ends, IntList colours, ScreenRectangle bounds) implements GuiElementRenderState {
    /** How wide lines are, in the screen's pixels. */
    private static final float WIDTH = 1;

    MapLines(int width, int height) {
        this(new FloatArrayList(), new IntArrayList(), new ScreenRectangle(0, 0, width, height));
    }

    /** Adds a line, unless it is out of the screen. */
    void add(double x0, double y0, double x1, double y1, int colour) {
        if (Math.max(x0, x1) < 0 || Math.max(y0, y1) < 0 || Math.min(x0, x1) > bounds.width()
                || Math.min(y0, y1) > bounds.height()) {
            return;
        }
        double length = Math.hypot(x1 - x0, y1 - y0);
        // One that passes who looks at a few metres gets longer than numbers for the graphics card are exact.
        if (length < 1.0e-3 || length > 50.0 * bounds.width()) {
            return;
        }
        ends.add((float) x0);
        ends.add((float) y0);
        ends.add((float) x1);
        ends.add((float) y1);
        colours.add(colour);
    }

    @Override
    public void buildVertices(VertexConsumer vertices) {
        for (int i = 0; i < colours.size(); i++) {
            float x0 = ends.getFloat(4 * i);
            float y0 = ends.getFloat(4 * i + 1);
            float x1 = ends.getFloat(4 * i + 2);
            float y1 = ends.getFloat(4 * i + 3);
            float scale = WIDTH / 2 / (float) Math.hypot(x1 - x0, y1 - y0);
            float alongX = (x1 - x0) * scale;
            float alongY = (y1 - y0) * scale;
            // A quarter of a pixel longer at both ends, or bends would have gaps.
            x0 -= alongX / 2;
            y0 -= alongY / 2;
            x1 += alongX / 2;
            y1 += alongY / 2;
            int colour = colours.getInt(i);
            vertices.addVertex(x0 + alongY, y0 - alongX, 0).setColor(colour);
            vertices.addVertex(x0 - alongY, y0 + alongX, 0).setColor(colour);
            vertices.addVertex(x1 - alongY, y1 + alongX, 0).setColor(colour);
            vertices.addVertex(x1 + alongY, y1 - alongX, 0).setColor(colour);
        }
    }

    @Override
    public RenderPipeline pipeline() {
        return RenderPipelines.GUI;
    }

    @Override
    public TextureSetup textureSetup() {
        return TextureSetup.noTexture();
    }

    @Override
    public ScreenRectangle scissorArea() {
        return null;
    }
}
