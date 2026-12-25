package io.github.chabelabela.worldengine.level;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.far.FarTile;
import io.github.chabelabela.worldengine.far.TileKey;
import io.github.chabelabela.worldengine.nativebridge.FarColumns;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.Planets;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

/** Lets client tests ask the server about its far terrain (M4e). */
public final class RealGroundCheck {
    private RealGroundCheck() {
    }

    /** Of the columns within {@code reach} blocks of ({@code x}, {@code z}), how many the finest tiles have too high or low. */
    public static int wrong(ServerLevel level, int x, int z, int reach) {
        int wrong = 0;
        for (int blockZ = z - reach; blockZ < z + reach; blockZ++) {
            for (int blockX = x - reach; blockX < x + reach; blockX++) {
                PlanetHit hit = Planets.at(blockX, blockZ);
                int cellX = hit.cell().x();
                int cellZ = hit.cell().z();
                TileKey key = new TileKey(Planets.ALL.indexOf(hit.planet()), hit.cell().face(), 0,
                        cellX / FarColumns.TILE, cellZ / FarColumns.TILE);
                FarTile tile = FarTiles.of(level.getServer()).tile(key).join();
                int height = tile.heights()[FarTile.index(cellX % FarColumns.TILE, cellZ % FarColumns.TILE)];
                int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, blockX, blockZ) - 1;
                if (LevelShape.surfaceY(height) != top) {
                    wrong++;
                    WorldEngineMod.LOGGER.info("Real ground at {}, {}: {} up to {}, but known up to {}", blockX, blockZ,
                            level.getBlockState(new BlockPos(blockX, top, blockZ)), top, LevelShape.surfaceY(height));
                }
            }
        }
        return wrong;
    }
}
