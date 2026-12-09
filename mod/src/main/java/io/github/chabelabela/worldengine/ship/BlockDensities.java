package io.github.chabelabela.worldengine.ship;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * How dense blocks are, in kg/m³, for ships' masses: the block properties table (ROADMAP §5 M2). It comes from the
 * datapack file {@code data/worldengine/ships/block_densities.json}, so a datapack or modpack can replace it:
 *
 * <pre>{"default": 1000, "rules": [{"blocks": "minecraft:gold_block", "density": 19300},
 *         {"blocks": "#minecraft:logs", "density": 700}]}</pre>
 *
 * <p>Densities lie within {@link #MIN_DENSITY} to {@link #MAX_DENSITY} kg/m³, so every mass the physics core gets is
 * finite and positive.
 *
 * <p>A rule's {@code blocks} is a block id or, after {@code #}, a block tag. The first rule that matches a block gives
 * its density; a block that no rule matches gets the default.
 */
public record BlockDensities(double defaultDensity, List<Rule> rules) {
    /** Used until the datapack file is read, and when it can't be. */
    public static final BlockDensities FALLBACK = new BlockDensities(1000, List.of());
    /** The least density a table may give, kg/m³. */
    public static final double MIN_DENSITY = 0.001;
    /** The greatest density a table may give, kg/m³. */
    public static final double MAX_DENSITY = 1_000_000;
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    /** One rule: {@code blocks} is a block id, or a block tag after {@code #}. */
    public record Rule(String blocks, double density) {
        public Rule {
            String name = blocks.startsWith("#") ? blocks.substring(1) : blocks;
            if (!ID.matcher(name).matches()) {
                throw new IllegalArgumentException("Not a block id or #tag: " + blocks);
            }
            requireDensity(density, blocks);
        }

        public boolean isTag() {
            return blocks.startsWith("#");
        }

        /** The block id or tag id, without the {@code #}. */
        public String id() {
            return isTag() ? blocks.substring(1) : blocks;
        }
    }

    public BlockDensities {
        requireDensity(defaultDensity, "default");
        rules = List.copyOf(rules);
    }

    /** The density of the block with id {@code blockId}; {@code inTag} says whether it is in a tag (by tag id). */
    public double densityOf(String blockId, Predicate<String> inTag) {
        for (Rule rule : rules) {
            if (rule.isTag() ? inTag.test(rule.id()) : rule.id().equals(blockId)) {
                return rule.density();
            }
        }
        return defaultDensity;
    }

    /** Reads a table; throws {@link IllegalArgumentException} saying what is wrong with it. */
    public static BlockDensities parse(Reader json) {
        try {
            JsonObject root = JsonParser.parseReader(json).getAsJsonObject();
            double fallback = root.has("default") ? root.get("default").getAsDouble() : FALLBACK.defaultDensity();
            List<Rule> rules = new ArrayList<>();
            JsonArray list = root.has("rules") ? root.getAsJsonArray("rules") : new JsonArray();
            for (JsonElement element : list) {
                JsonObject rule = element.getAsJsonObject();
                rules.add(new Rule(rule.get("blocks").getAsString(), rule.get("density").getAsDouble()));
            }
            return new BlockDensities(fallback, rules);
        } catch (JsonParseException | IllegalStateException | UnsupportedOperationException | NullPointerException
                | ClassCastException e) {
            throw new IllegalArgumentException("Malformed block densities: " + e.getMessage(), e);
        }
    }

    private static void requireDensity(double density, String what) {
        if (!(density >= MIN_DENSITY && density <= MAX_DENSITY)) {
            throw new IllegalArgumentException("The density of " + what + " must be within 0.001 to 1,000,000 kg/m³: "
                    + density);
        }
    }
}
