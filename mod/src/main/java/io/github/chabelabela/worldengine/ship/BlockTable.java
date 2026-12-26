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
 * A number for each block, such as its density: a part of the block properties table (ROADMAP §5 M2). It comes from a
 * datapack file such as {@code data/worldengine/ships/block_densities.json}, so a datapack or modpack can replace it:
 *
 * <pre>{"default": 1000, "rules": [{"blocks": "minecraft:gold_block", "density": 19300},
 *         {"blocks": "#minecraft:logs", "density": 700}]}</pre>
 *
 * <p>A rule's {@code blocks} is a block id or, after {@code #}, a block tag. The first rule that matches a block gives
 * its number; a block that no rule matches gets the {@code fallback}.
 */
public record BlockTable(double fallback, List<Rule> rules) {
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    /**
     * What a table's numbers are: their {@code name} in the file, and the {@code least} and the {@code most} they may be, so
     * that every number the physics core gets makes sense. {@code usual} is for all blocks without a table.
     */
    public record Kind(String name, double least, double most, double usual) {
        private double require(double value, String what) {
            if (!(value >= least && value <= most)) {
                throw new IllegalArgumentException("The %s of %s must be within %s to %s: %s".formatted(name, what, least,
                        most, value));
            }
            return value;
        }
    }

    /** One rule: {@code blocks} is a block id, or a block tag after {@code #}. */
    public record Rule(String blocks, double value) {
        public Rule {
            String name = blocks.startsWith("#") ? blocks.substring(1) : blocks;
            if (!ID.matcher(name).matches()) {
                throw new IllegalArgumentException("Not a block id or #tag: " + blocks);
            }
        }

        public boolean isTag() {
            return blocks.startsWith("#");
        }

        /** The block id or tag id, without the {@code #}. */
        public String id() {
            return isTag() ? blocks.substring(1) : blocks;
        }
    }

    public BlockTable {
        rules = List.copyOf(rules);
    }

    /** Used until the datapack file is read, and when it can't be. */
    public static BlockTable usual(Kind kind) {
        return new BlockTable(kind.usual(), List.of());
    }

    /** The number of the block with id {@code blockId}; {@code inTag} says whether it is in a tag (by tag id). */
    public double of(String blockId, Predicate<String> inTag) {
        for (Rule rule : rules) {
            if (rule.isTag() ? inTag.test(rule.id()) : rule.id().equals(blockId)) {
                return rule.value();
            }
        }
        return fallback;
    }

    /** Reads a table; throws {@link IllegalArgumentException} saying what is wrong with it. */
    public static BlockTable parse(Reader json, Kind kind) {
        try {
            JsonObject root = JsonParser.parseReader(json).getAsJsonObject();
            double fallback = root.has("default") ? root.get("default").getAsDouble() : kind.usual();
            List<Rule> rules = new ArrayList<>();
            JsonArray list = root.has("rules") ? root.getAsJsonArray("rules") : new JsonArray();
            for (JsonElement element : list) {
                JsonObject rule = element.getAsJsonObject();
                String blocks = rule.get("blocks").getAsString();
                rules.add(new Rule(blocks, kind.require(rule.get(kind.name()).getAsDouble(), blocks)));
            }
            return new BlockTable(kind.require(fallback, "default"), rules);
        } catch (JsonParseException | IllegalStateException | UnsupportedOperationException | NullPointerException
                | ClassCastException e) {
            throw new IllegalArgumentException("Malformed table: " + e.getMessage(), e);
        }
    }
}
