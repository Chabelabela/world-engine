package io.github.chabelabela.worldengine.client.far;

import com.mojang.blaze3d.platform.NativeImage;
import io.github.chabelabela.worldengine.far.FarTile.Look;
import io.github.chabelabela.worldengine.mixin.client.SpriteContentsAccessor;
import io.github.chabelabela.worldengine.nativebridge.NativeFar.Surface;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.ARGB;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;

/**
 * What colour the far terrain is (M4): the mean of the textures that blocks have on this client, tinted for their biome,
 * as Minecraft shows them from far away. Render thread only.
 */
final class BlockLooks {
    /**
     * How bright it is in a wood by day, where little light gets through the leaves and corners are dark: on the ground,
     * on trunks and on leaves that others shade. Measured in pictures of the same wood drawn by Minecraft.
     */
    private static final float UNDER_TREES = 0.73F;
    private static final float TRUNKS = 0.6F;
    private static final float AMONG_LEAVES = 0.93F;

    /** How bright the earth is below the top blocks, where a chunk that ends lets one look. */
    private static final float BELOW = 0.35F;

    /**
     * The colours (0xRRGGBB) of a column's top and of its sides, of what is under a tree, and of what is below its top
     * ({@code we_planet::Paint}).
     */
    record Colors(int top, int side, int ground, int groundSide, int below) {
        /**
         * The colour of a side as tiles of {@code level} have it. Theirs stand for slopes of many blocks, on which one
         * sees more of the tops, the farther away they are.
         */
        private static int side(int side, int top, int level) {
            return level == 0 ? side : level == 1 ? ARGB.average(side, top) & 0xFF_FFFF : top;
        }

        /** Paints a column of a tile of {@code level}. It has ground of its own if it is a {@code tree}. */
        void paint(Surface surface, int column, int level, boolean tree) {
            int sides = side(side, top, level);
            surface.paint(column, top, sides, tree ? ground : top, tree ? side(groundSide, ground, level) : sides,
                    below);
        }
    }

    /** A colour in linear light, and how much of it covers what is behind, 0 to 1. */
    private record Mean(float red, float green, float blue, float opacity) {
        static final Mean NOTHING = new Mean(0, 0, 0, 0);

        Mean over(Mean behind) {
            float rest = 1 - opacity;
            return new Mean(red * opacity + behind.red * rest, green * opacity + behind.green * rest,
                    blue * opacity + behind.blue * rest, opacity + behind.opacity * rest);
        }

        /** The same with something clear in front, as a GPU mixes them: as they are stored, not as light. */
        Mean blended(Mean behind) {
            return of(blended(red, behind.red), blended(green, behind.green), blended(blue, behind.blue), 1);
        }

        private int blended(float front, float behind) {
            return Math.round(ARGB.linearToSrgbChannel(front) * opacity
                    + ARGB.linearToSrgbChannel(behind) * (1 - opacity));
        }

        Mean covering(float share) {
            return new Mean(red, green, blue, share);
        }

        /** Colours are multiplied as Minecraft does it: as they are stored, not as light. */
        Mean times(int color) {
            return of(channel(red, ARGB.red(color)), channel(green, ARGB.green(color)), channel(blue,
                    ARGB.blue(color)), opacity);
        }

        Mean times(float light) {
            int gray = Math.round(255 * light);
            return times(ARGB.color(gray, gray, gray));
        }

        static Mean of(int red, int green, int blue, float opacity) {
            return new Mean(ARGB.srgbToLinearChannel(red), ARGB.srgbToLinearChannel(green),
                    ARGB.srgbToLinearChannel(blue), opacity);
        }

        private static int channel(float linear, int by) {
            return ARGB.linearToSrgbChannel(linear) * by / 255;
        }

        int rgb() {
            return ARGB.linearToSrgbChannel(red) << 16 | ARGB.linearToSrgbChannel(green) << 8
                    | ARGB.linearToSrgbChannel(blue);
        }
    }

    private BlockStateModelSet models;
    private final Map<Look, Colors> looks = new HashMap<>();
    private final Map<SpriteContents, Mean> means = new HashMap<>();

    /** Forgets all if the textures aren't what they were. Returns whether they aren't. */
    boolean refresh() {
        BlockStateModelSet now = Minecraft.getInstance().getModelManager().getBlockStateModelSet();
        if (now == models) {
            return false;
        }
        models = now;
        clear();
        return true;
    }

    void clear() {
        looks.clear();
        means.clear();
    }

    Colors of(Look look) {
        return looks.computeIfAbsent(look, this::colors);
    }

    private Colors colors(Look look) {
        Mean top = face(look.top(), look.biome(), Direction.UP);
        Mean side = face(look.top(), look.biome(), Direction.NORTH);
        if (look.depth() == 0) {
            return new Colors(top.rgb(), side.rgb(), top.rgb(), side.rgb(), side.times(BELOW).rgb());
        }
        Mean ground = face(look.bed(), look.biome(), Direction.UP);
        if (look.top().getBlock() instanceof LiquidBlock) {
            // As far down there is less light: a level for each block of water.
            ground = ground.times(brightness(15 - look.depth()));
            top = top.blended(ground);
            // Minecraft's water is clear. Where its last chunk ends one looks through it, and sees no edge if there is
            // more of the bed.
            return new Colors(top.rgb(), top.rgb(), top.rgb(), top.rgb(), ground.rgb() | Surface.CLEAR);
        }
        ground = ground.times(UNDER_TREES);
        float light = look.top().is(BlockTags.LEAVES) ? AMONG_LEAVES : 1;
        top = top.times(light).covering(look.depth() / 100F).over(ground);
        side = side.times(light).covering(look.depth() / 100F).over(ground);
        Mean trunk = face(look.bed(), look.biome(), Direction.NORTH).times(TRUNKS);
        return new Colors(top.rgb(), side.rgb(), ground.rgb(), trunk.rgb(), trunk.times(BELOW).rgb());
    }

    /** How bright Minecraft shows blocks with so much light of the sky by day, with its own setting for that. */
    private static float brightness(int level) {
        float light = Math.max(0, level) / 15F;
        light /= 4 - 3 * light;
        float dark = 1 - light;
        return (light + 1 - dark * dark * dark * dark) / 2;
    }

    private Mean face(BlockState state, Holder<Biome> biome, Direction direction) {
        Minecraft minecraft = Minecraft.getInstance();
        if (state.getBlock() instanceof LiquidBlock) {
            FluidModel fluid = minecraft.getModelManager().getFluidStateModelSet().get(state.getFluidState());
            Mean mean = mean(fluid.stillMaterial().sprite(), false);
            return fluid.tintSource() == null ? mean : mean.times(tint(fluid.tintSource(), state, biome));
        }
        List<BlockStateModelPart> parts = new ArrayList<>();
        models.get(state).collectParts(RandomSource.create(0), parts);
        boolean leaves = state.is(BlockTags.LEAVES);
        Mean seen = Mean.NOTHING;
        for (BlockStateModelPart part : parts) {
            List<BakedQuad> quads = new ArrayList<>(part.getQuads(direction));
            for (BakedQuad quad : part.getQuads(null)) {
                if (quad.direction() == direction) {
                    quads.add(quad);
                }
            }
            for (BakedQuad quad : quads) {
                Mean mean = mean(quad.materialInfo().sprite(), leaves);
                BlockTintSource tint = quad.materialInfo().tintIndex() < 0 ? null
                        : minecraft.getBlockColors().getTintSource(state, quad.materialInfo().tintIndex());
                seen = (tint == null ? mean : mean.times(tint(tint, state, biome))).over(seen);
            }
        }
        if (seen.opacity == 0) {
            seen = mean(models.getParticleMaterial(state).sprite(), leaves);
        }
        // What is seen through holes is about the same again.
        return new Mean(seen.red / seen.opacity, seen.green / seen.opacity, seen.blue / seen.opacity, 1);
    }

    private static int tint(BlockTintSource source, BlockState state, Holder<Biome> biome) {
        return source.colorInWorld(state, new InBiome(state, biome.value()), BlockPos.ZERO);
    }

    /** The mean of a texture. {@code dark}: it is dark behind its holes, as between leaves. */
    private Mean mean(TextureAtlasSprite sprite, boolean dark) {
        return means.computeIfAbsent(sprite.contents(), contents -> {
            NativeImage pixels = ((SpriteContentsAccessor) contents).worldengine$pixels();
            float red = 0;
            float green = 0;
            float blue = 0;
            float opaque = 0;
            for (int y = 0; y < contents.height(); y++) {
                for (int x = 0; x < contents.width(); x++) {
                    int pixel = pixels.getPixel(x, y);
                    float opacity = ARGB.alpha(pixel) / 255F;
                    red += opacity * ARGB.srgbToLinearChannel(ARGB.red(pixel));
                    green += opacity * ARGB.srgbToLinearChannel(ARGB.green(pixel));
                    blue += opacity * ARGB.srgbToLinearChannel(ARGB.blue(pixel));
                    opaque += opacity;
                }
            }
            int all = contents.width() * contents.height();
            if (opaque == 0) {
                return Mean.NOTHING;
            }
            float by = dark ? all : opaque;
            return new Mean(red / by, green / by, blue / by, dark ? 1 : opaque / all);
        });
    }

    /** A place of which only the block and the biome matter. */
    private record InBiome(BlockState state, Biome biome) implements BlockAndTintGetter {
        @Override
        public CardinalLighting cardinalLighting() {
            return CardinalLighting.DEFAULT;
        }

        @Override
        public LevelLightEngine getLightEngine() {
            return LevelLightEngine.EMPTY;
        }

        @Override
        public int getBlockTint(BlockPos pos, ColorResolver resolver) {
            return resolver.getColor(biome, pos.getX(), pos.getZ());
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return state;
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return state.getFluidState();
        }

        @Override
        public int getHeight() {
            return 1;
        }

        @Override
        public int getMinY() {
            return 0;
        }
    }
}
