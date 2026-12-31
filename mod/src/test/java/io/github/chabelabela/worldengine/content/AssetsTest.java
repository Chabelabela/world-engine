package io.github.chabelabela.worldengine.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** The game only warns about a model or a picture that isn't there, and shows black and pink: so this looks. */
class AssetsTest {
    private static final Path ASSETS = Path.of("src/main/resources/assets/worldengine");
    private static final String OURS = "worldengine:";

    @Test
    void whatIsShownIsThereAndAllThereIsIsShown() throws IOException {
        Set<String> models = new TreeSet<>();
        for (Path file : files("blockstates", ".json")) {
            named(json(file), models);
        }
        for (Path file : files("items", ".json")) {
            named(json(file), models);
        }
        Set<String> pictures = new TreeSet<>();
        Set<String> read = new TreeSet<>();
        while (read.size() < models.size()) {
            for (String name : List.copyOf(models)) {
                if (read.add(name)) {
                    Path file = ASSETS.resolve("models/" + name + ".json");
                    assertTrue(Files.exists(file), "there is a model " + name);
                    var model = json(file).getAsJsonObject();
                    if (model.has("parent")) {
                        named(model.get("parent"), models);
                    }
                    if (model.has("textures")) {
                        named(model.get("textures"), pictures);
                    }
                }
            }
        }
        assertEquals(names("models", ".json"), models, "models");
        Set<String> drawn = names("textures", ".png");
        drawn.removeIf(name -> !name.startsWith("block/") && !name.startsWith("item/"));
        assertEquals(drawn, pictures, "pictures");
    }

    @Test
    void picturesHaveTheSizeTheGameExpects() throws IOException {
        for (Path file : files("textures", ".png")) {
            String name = ASSETS.resolve("textures").relativize(file).toString().replace('\\', '/');
            BufferedImage image = ImageIO.read(file.toFile());
            boolean moves = Files.exists(Path.of(file + ".mcmeta"));
            if (name.startsWith("block/") || name.startsWith("item/")) {
                assertEquals(16, image.getWidth(), name);
                assertEquals(0, image.getHeight() % 16, name);
                assertEquals(moves, image.getHeight() > 16, name);
            } else if (name.startsWith("entity/equipment/")) {
                assertEquals(64, image.getWidth(), name);
                assertEquals(32, image.getHeight(), name);
            }
        }
        for (Path file : files("textures", ".mcmeta")) {
            assertTrue(Files.exists(Path.of(file.toString().replace(".mcmeta", ""))), file + " belongs to a picture");
        }
    }

    /** Adds all the names of ours in {@code from}, without the {@code worldengine:}. */
    private static void named(JsonElement from, Set<String> names) {
        if (from.isJsonObject()) {
            from.getAsJsonObject().asMap().values().forEach(value -> named(value, names));
        } else if (from.isJsonArray()) {
            from.getAsJsonArray().forEach(value -> named(value, names));
        } else if (from.getAsJsonPrimitive().isString() && from.getAsString().startsWith(OURS)) {
            names.add(from.getAsString().substring(OURS.length()));
        }
    }

    private static JsonElement json(Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file));
    }

    private static Set<String> names(String folder, String ending) throws IOException {
        Set<String> names = new TreeSet<>();
        for (Path file : files(folder, ending)) {
            String name = ASSETS.resolve(folder).relativize(file).toString().replace('\\', '/');
            names.add(name.substring(0, name.length() - ending.length()));
        }
        return names;
    }

    private static List<Path> files(String folder, String ending) throws IOException {
        try (Stream<Path> all = Files.walk(ASSETS.resolve(folder))) {
            return all.filter(file -> file.toString().endsWith(ending)).sorted().toList();
        }
    }
}
