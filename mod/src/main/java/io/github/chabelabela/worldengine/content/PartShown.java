package io.github.chabelabela.worldengine.content;

import java.util.Locale;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/**
 * Which part of a block with something that turns its model shows. Blocks are always {@link #WHOLE}; a ship is drawn
 * with what is {@link #FIXED}, and what is {@link #MOVING} is drawn as it turns.
 */
public enum PartShown implements StringRepresentable {
    WHOLE, FIXED, MOVING;

    public static final EnumProperty<PartShown> SHOWN = EnumProperty.create("shown", PartShown.class);

    @Override
    public String getSerializedName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
