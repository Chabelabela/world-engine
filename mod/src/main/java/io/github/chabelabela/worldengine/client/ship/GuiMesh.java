package io.github.chabelabela.worldengine.client.ship;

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

/** Coloured shapes of four corners each on the screen, drawn at once: {@code ends} has x and y of each corner. */
record GuiMesh(FloatList ends, IntList colours, ScreenRectangle bounds) implements GuiElementRenderState {
    GuiMesh(int x, int y, int width, int height) {
        this(new FloatArrayList(), new IntArrayList(), new ScreenRectangle(x, y, width, height));
    }

    /** The next corner. Those of a shape go from its upper left down, and on around it. */
    void corner(double x, double y, int colour) {
        ends.add((float) x);
        ends.add((float) y);
        colours.add(colour);
    }

    /** A line that is {@code wide}. */
    void line(double x0, double y0, double x1, double y1, double wide, int colour) {
        double length = Math.hypot(x1 - x0, y1 - y0);
        if (length < 1.0e-3) {
            return;
        }
        double alongX = (x1 - x0) / length * wide / 2;
        double alongY = (y1 - y0) / length * wide / 2;
        corner(x0 + alongY, y0 - alongX, colour);
        corner(x0 - alongY, y0 + alongX, colour);
        corner(x1 - alongY, y1 + alongX, colour);
        corner(x1 + alongY, y1 - alongX, colour);
    }

    /** What is between {@code inner} and {@code outer} from (x, y), from the angle {@code from} to {@code to}. */
    void ring(double x, double y, double inner, double outer, double from, double to, int colour) {
        int pieces = Math.max(2, (int) Math.ceil(Math.abs(to - from) / (2 * Math.PI) * 48));
        for (int i = 0; i < pieces; i++) {
            double a = from + (to - from) * i / pieces;
            double b = from + (to - from) * (i + 1) / pieces;
            corner(x + outer * Math.cos(b), y + outer * Math.sin(b), colour);
            corner(x + outer * Math.cos(a), y + outer * Math.sin(a), colour);
            corner(x + inner * Math.cos(a), y + inner * Math.sin(a), colour);
            corner(x + inner * Math.cos(b), y + inner * Math.sin(b), colour);
        }
    }

    @Override
    public void buildVertices(VertexConsumer vertices) {
        for (int i = 0; i < colours.size(); i++) {
            vertices.addVertex(ends.getFloat(2 * i), ends.getFloat(2 * i + 1), 0).setColor(colours.getInt(i));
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
