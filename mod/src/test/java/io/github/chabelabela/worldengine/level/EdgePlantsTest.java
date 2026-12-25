package io.github.chabelabela.worldengine.level;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.nativebridge.NativeFar.Tree;
import io.github.chabelabela.worldengine.nativebridge.PlanetBiome;
import java.util.List;
import org.junit.jupiter.api.Test;

class EdgePlantsTest {
    private static final List<PlanetBiome> WOODS = List.of(PlanetBiome.FOREST, PlanetBiome.TAIGA, PlanetBiome.JUNGLE,
            PlanetBiome.SAVANNA);

    /** Every leaf hangs on to its trunk through others, and near enough not to wither. */
    @Test
    void leavesHangTogether() {
        for (PlanetBiome biome : WOODS) {
            // As tall as the core makes them (we_planet::tiles).
            int least = biome == PlanetBiome.JUNGLE ? 4 : biome == PlanetBiome.TAIGA ? 7 : 5;
            for (int tall = least; tall <= 12; tall++) {
                Tree tree = new Tree(0, 0, 0, tall, biome);
                int[] steps = steps(tree);
                int leaves = 0;
                for (int up = 1; up <= tall; up++) {
                    for (int z = 0; z < 5; z++) {
                        for (int x = 0; x < 5; x++) {
                            if (leaf(tree, x, z, up)) {
                                leaves++;
                                int far = steps[index(x, z, up)];
                                assertTrue(far >= 1 && far <= 6, biome + " of " + tall + " at " + x + " " + up + " " + z
                                        + ": " + far);
                            }
                        }
                    }
                }
                assertTrue(leaves > 5, biome + " of " + tall);
                assertTrue(leaf(tree, 0, 0, tall), "the top is a leaf");
                assertEquals(leaf(tree, 1, 2, tall - 2), leaf(tree, 2, 1, tall - 2));
            }
        }
    }

    private static boolean leaf(Tree tree, int x, int z, int up) {
        return !(x == 0 && z == 0 && up < tree.tall()) && EdgePlants.leaves(tree, x, z, up);
    }

    private static int index(int x, int z, int up) {
        return (up * 5 + z) * 5 + x;
    }

    /** How many blocks each leaf of a quarter of the tree is from its trunk, going from leaf to leaf. */
    private static int[] steps(Tree tree) {
        int[] steps = new int[25 * (tree.tall() + 2)];
        java.util.Arrays.fill(steps, 99);
        for (int up = 1; up < tree.tall(); up++) {
            steps[index(0, 0, up)] = 0;
        }
        for (int round = 0; round < 10; round++) {
            for (int up = 1; up <= tree.tall(); up++) {
                for (int z = 0; z < 5; z++) {
                    for (int x = 0; x < 5; x++) {
                        if (!leaf(tree, x, z, up)) {
                            continue;
                        }
                        int least = Math.min(steps[index(x, z, up - 1)], steps[index(x, z, up + 1)]);
                        least = x > 0 ? Math.min(least, steps[index(x - 1, z, up)]) : least;
                        least = z > 0 ? Math.min(least, steps[index(x, z - 1, up)]) : least;
                        int at = index(x, z, up);
                        steps[at] = Math.min(steps[at], least + 1);
                    }
                }
            }
        }
        return steps;
    }
}
