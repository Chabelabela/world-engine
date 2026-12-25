package io.github.chabelabela.worldengine.level;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.nativebridge.FarColumns;
import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.NativeFar;
import io.github.chabelabela.worldengine.nativebridge.PlanetBiome;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.Planets;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class FarTileMakerTest {
    /** From far away woods are as dense as they are from close by. */
    @Test
    void woodsAreAsDenseAsTheirTrees() {
        NativeFar far = NativeCore.load(Path.of(System.getProperty("worldengine.native.path"))).far();
        long[] columns = new long[32];
        long[] leaves = new long[32];
        for (int i = 0; i < 600; i++) {
            FarColumns tile = far.tile(1, Planets.HOME.cells(), Planets.HOME.kind(), i % PlanetFace.values().length, 0,
                    3 + i * 37 % 250, 3 + i * 101 % 250);
            for (byte cover : tile.cover()) {
                columns[cover & 31]++;
                leaves[cover & 31] += (cover & FarColumns.LEAVES) / FarColumns.LEAVES;
            }
        }
        int found = 0;
        for (PlanetBiome biome : PlanetBiome.values()) {
            int i = biome.id();
            if (columns[i] > 20_000) {
                assertEquals(FarTileMaker.woods(biome), 100.0 * leaves[i] / columns[i], 5, biome + " of "
                        + Arrays.toString(columns));
                found += leaves[i] > 0 ? 1 : 0;
            }
        }
        assertTrue(found >= 3, "kinds of woods: " + found);
    }
}
