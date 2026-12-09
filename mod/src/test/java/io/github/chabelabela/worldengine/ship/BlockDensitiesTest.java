package io.github.chabelabela.worldengine.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BlockDensitiesTest {
    private static BlockDensities parse(String json) {
        return BlockDensities.parse(new StringReader(json));
    }

    @Test
    void theFirstMatchingRuleWins() {
        BlockDensities d = parse("""
                {"default": 900, "rules": [
                  {"blocks": "minecraft:gold_block", "density": 19300},
                  {"blocks": "#minecraft:mineable/pickaxe", "density": 2500},
                  {"blocks": "minecraft:stone", "density": 1}
                ]}""");
        Set<String> stoneTags = Set.of("minecraft:mineable/pickaxe");
        assertEquals(19300, d.densityOf("minecraft:gold_block", stoneTags::contains));
        assertEquals(2500, d.densityOf("minecraft:stone", stoneTags::contains), "the tag comes first");
        assertEquals(900, d.densityOf("minecraft:oak_planks", tag -> false));
    }

    @Test
    void bothPartsAreOptional() {
        assertEquals(1000, parse("{}").densityOf("minecraft:stone", tag -> true));
    }

    @Test
    void badTablesAreRefusedWithAReason() {
        for (String json : new String[] {
            "[]",
            "{'default': -1}",
            "{'rules': [{'blocks': 'Stone', 'density': 1}]}",
            "{'rules': [{'blocks': 'a:b', 'density': 0}]}",
            "{'default': 1e-9}",
            "{'rules': [{'blocks': 'a:b', 'density': 1e7}]}",
            "{'rules': [{'density': 5}]}",
            "{'rules': [",
        }) {
            assertThrows(IllegalArgumentException.class, () -> parse(json.replace('\'', '"')), json);
        }
    }

    @Test
    void theShippedTableParses() throws IOException {
        String file = "/data/worldengine/ships/block_densities.json";
        try (Reader r = new InputStreamReader(Objects.requireNonNull(getClass().getResourceAsStream(file)),
                StandardCharsets.UTF_8)) {
            BlockDensities d = BlockDensities.parse(r);
            assertEquals(19300, d.densityOf("minecraft:gold_block", tag -> false));
            assertEquals(2500, d.densityOf("minecraft:stone", "minecraft:mineable/pickaxe"::equals));
            assertEquals(600, d.densityOf("minecraft:oak_planks", "minecraft:planks"::equals));
        }
    }
}
