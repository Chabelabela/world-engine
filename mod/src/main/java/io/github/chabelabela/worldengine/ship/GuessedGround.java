package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.nativebridge.TerrainSection;
import io.github.chabelabela.worldengine.planet.ColumnMaterials;
import io.github.chabelabela.worldengine.planet.LevelShape;
import net.minecraft.core.SectionPos;

/**
 * The ground of a chunk that isn't loaded yet, as the generator will make it, for ships that are there first: without
 * trees and whatever else is put on it later, or was built.
 */
final class GuessedGround {
    private GuessedGround() {
    }

    /** Section {@code sy} of {@code terrain}. */
    static TerrainSection section(PlanetTerrain.ChunkTerrain terrain, int sy) {
        TerrainSection section = new TerrainSection();
        int bottom = SectionPos.sectionToBlockCoord(sy);
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int height = terrain.height(x, z);
                int surface = LevelShape.surfaceY(height);
                int top = ColumnMaterials.topY(height, terrain.kind());
                for (int y = bottom; y <= Math.min(top, bottom + 15); y++) {
                    if (y <= surface) {
                        section.full(x, y - bottom, z);
                    } else {
                        section.water(x, y - bottom, z, 8);
                    }
                }
            }
        }
        return section;
    }
}
