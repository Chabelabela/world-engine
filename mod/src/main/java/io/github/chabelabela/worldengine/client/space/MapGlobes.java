package io.github.chabelabela.worldengine.client.space;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import net.fabricmc.fabric.api.client.rendering.v1.PictureInPictureRendererRegistry;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;

/** Draws the planets of the map into a picture of their own, which is then shown on the screen (M3d). */
final class MapGlobes extends PictureInPictureRenderer<MapGlobes.Picture> {
    /** Planets to be drawn, the farthest first, on a part of the screen as {@code MapView} has it. */
    record Picture(int x0, int y0, int x1, int y1, List<SpaceView.Globe> globes) implements PictureInPictureRenderState {
        @Override
        public float scale() {
            return 1;
        }

        @Override
        public ScreenRectangle scissorArea() {
            return null;
        }

        @Override
        public ScreenRectangle bounds() {
            return PictureInPictureRenderState.getBounds(x0, y0, x1, y1, null);
        }
    }

    private final Projection projection = new Projection();
    private final ProjectionMatrixBuffer projectionBuffer = new ProjectionMatrixBuffer("World Engine map");
    private GpuTexture picture;
    private GpuTextureView pictureView;
    private GpuTexture depth;
    private GpuTextureView depthView;

    static void register() {
        PictureInPictureRendererRegistry.register(context -> new MapGlobes());
    }

    @Override
    public void prepare(Picture state, GuiRenderState gui, FeatureRenderDispatcher features, int guiScale) {
        int width = (state.x1 - state.x0) * guiScale;
        int height = (state.y1 - state.y0) * guiScale;
        if (width <= 0 || height <= 0) {
            return;
        }
        if (picture == null || picture.getWidth(0) != width || picture.getHeight(0) != height) {
            closePicture();
            var device = RenderSystem.getDevice();
            picture = device.createTexture(() -> "World Engine map", GpuTexture.USAGE_RENDER_ATTACHMENT
                    | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA8_UNORM, width, height,
                    1, 1);
            pictureView = device.createTextureView(picture);
            depth = device.createTexture(() -> "World Engine map depth", GpuTexture.USAGE_RENDER_ATTACHMENT
                    | GpuTexture.USAGE_COPY_DST, GpuFormat.D32_FLOAT, width, height, 1, 1);
            depthView = device.createTextureView(depth);
        }
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.clearColorAndDepthTextures(picture, GuiRenderer.CLEAR_COLOR, depth, 0.0);
        projection.setupPerspective(0.001F, 10_000, (float) MapView.FOV, width, height);
        RenderSystem.setProjectionMatrix(projectionBuffer.getBuffer(projection), ProjectionType.PERSPECTIVE);
        var modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix().identity();
        try (RenderPass pass = encoder.createRenderPass(() -> "World Engine map", pictureView, Optional.empty(),
                depthView, OptionalDouble.empty())) {
            RenderSystem.bindDefaultUniforms(pass);
            GlobeRenderer.draw(pass, state.globes);
        } finally {
            modelView.popMatrix();
        }
        gui.addBlitToCurrentLayer(new BlitRenderState(RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA,
                TextureSetup.singleTexture(pictureView, RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST)),
                state.pose(), state.x0, state.y0, state.x1, state.y1, 0, 1, 1, 0, -1, null, null));
    }

    private void closePicture() {
        if (picture != null) {
            pictureView.close();
            picture.close();
            depthView.close();
            depth.close();
            picture = null;
        }
    }

    @Override
    public void close() {
        super.close();
        closePicture();
        projectionBuffer.close();
    }

    @Override
    public Class<Picture> getRenderStateClass() {
        return Picture.class;
    }

    @Override
    protected void renderToTexture(Picture state, PoseStack poseStack, SubmitNodeCollector collector) {
        throw new UnsupportedOperationException("prepare draws everything itself");
    }

    @Override
    protected String getTextureLabel() {
        return "World Engine map";
    }
}
