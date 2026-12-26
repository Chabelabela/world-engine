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

class BlockTableTest {
    private static BlockTable parse(String json) {
        return BlockTable.parse(new StringReader(json), BlockMatter.DENSITY);
    }

    @Test
    void theFirstMatchingRuleWins() {
        BlockTable d = parse("""
                {"default": 900, "rules": [
                  {"blocks": "minecraft:gold_block", "density": 19300},
                  {"blocks": "#minecraft:mineable/pickaxe", "density": 2500},
                  {"blocks": "minecraft:stone", "density": 1}
                ]}""");
        Set<String> stoneTags = Set.of("minecraft:mineable/pickaxe");
        assertEquals(19300, d.of("minecraft:gold_block", stoneTags::contains));
        assertEquals(2500, d.of("minecraft:stone", stoneTags::contains), "the tag comes first");
        assertEquals(900, d.of("minecraft:oak_planks", tag -> false));
    }

    @Test
    void bothPartsAreOptional() {
        assertEquals(1000, parse("{}").of("minecraft:stone", tag -> true));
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

    private static BlockTable shipped(String file, BlockTable.Kind kind) throws IOException {
        try (Reader r = new InputStreamReader(Objects.requireNonNull(BlockTableTest.class.getResourceAsStream(
                "/data/worldengine/ships/" + file)), StandardCharsets.UTF_8)) {
            return BlockTable.parse(r, kind);
        }
    }

    @Test
    void theShippedTablesParse() throws IOException {
        BlockTable d = shipped("block_densities.json", BlockMatter.DENSITY);
        assertEquals(19300, d.of("minecraft:gold_block", tag -> false));
        assertEquals(2500, d.of("minecraft:stone", "minecraft:mineable/pickaxe"::equals));
        assertEquals(600, d.of("minecraft:oak_planks", "minecraft:planks"::equals));
        BlockTable h = shipped("block_heat.json", BlockMatter.LIMIT);
        assertEquals(3000, h.of("worldengine:heat_shield", tag -> false));
        assertEquals(620, h.of("minecraft:oak_planks", "minecraft:planks"::equals));
        assertEquals(1500, h.of("minecraft:iron_block", "minecraft:mineable/pickaxe"::equals));
        BlockTable s = shipped("block_strength.json", BlockMatter.STRENGTH);
        assertEquals(8, s.of("worldengine:airframe", tag -> false));
        assertEquals(3, s.of("minecraft:oak_planks", "minecraft:planks"::equals));
        assertEquals(40, s.of("minecraft:iron_block", "minecraft:mineable/pickaxe"::equals));
        assertEquals(5, s.of("somewhere:else", tag -> false));
    }
}
