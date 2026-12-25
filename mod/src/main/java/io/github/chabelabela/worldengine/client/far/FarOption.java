package io.github.chabelabela.worldengine.client.far;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.serialization.Codec;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

/**
 * How a player sets {@link FarSettings}: with a button among Minecraft's video settings, or with {@code /farterrain},
 * as other mods have screens of their own in place of Minecraft's.
 */
public final class FarOption {
    private static final String NAME = "options.worldengine.farTerrain";
    private static final List<FarSettings> VALUES = Arrays.asList(FarSettings.values());

    private FarOption() {
    }

    /** The button, as it is now. */
    public static OptionInstance<FarSettings> button() {
        return new OptionInstance<>(NAME, value -> Tooltip.create(Component.translatable(NAME + ".tooltip")),
                (caption, value) -> named(value),
                new OptionInstance.Enum<>(VALUES, Codec.STRING.xmap(FarSettings::named, FarOption::word)),
                FarSettings.get(), FarSettings::set);
    }

    public static void registerCommand() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> dispatcher.register(
                ClientCommands.literal("farterrain")
                        .executes(command -> tell(command.getSource()))
                        .then(ClientCommands.argument("how", StringArgumentType.word())
                                .suggests((command, builder) -> SharedSuggestionProvider.suggest(
                                        VALUES.stream().map(FarOption::word), builder))
                                .executes(command -> set(command.getSource(),
                                        StringArgumentType.getString(command, "how"))))));
    }

    private static int set(FabricClientCommandSource source, String word) {
        FarSettings to = VALUES.stream().filter(value -> word(value).equalsIgnoreCase(word)).findFirst().orElse(null);
        if (to == null) {
            source.sendError(Component.translatable(NAME + ".unknown", word));
            return 0;
        }
        FarSettings.set(to);
        return tell(source);
    }

    private static int tell(FabricClientCommandSource source) {
        source.sendFeedback(Component.translatable(NAME).append(": ").append(named(FarSettings.get())));
        return 1;
    }

    private static String word(FarSettings value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static Component named(FarSettings value) {
        return Component.translatable(NAME + "." + word(value));
    }
}
