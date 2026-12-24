package io.github.chabelabela.worldengine.level;

import io.github.chabelabela.worldengine.nativebridge.PlanetBiome;
import io.github.chabelabela.worldengine.nativebridge.TerrainColumns;
import io.github.chabelabela.worldengine.planet.ColumnMaterials;
import io.github.chabelabela.worldengine.planet.FaceCell;
import io.github.chabelabela.worldengine.planet.Ground;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import net.minecraft.world.level.material.MapColor;

/**
 * What a planet looks like from far away (M3c), until M4 draws its real terrain: {@code across} by {@code across} cells
 * on each face, each with the colour a map has for the ground there. The server makes it, as clients aren't told the
 * world's seed.
 *
 * <p>{@code colors} are {@link MapColor#getPackedId}'s bytes, face by face in the order of their ids, each row by row
 * from its north-west corner.
 */
public record Globe(int across, byte[] colors) {
    /** The most cells across a face, and the fewest blocks a cell is wide. */
    public static final int MOST_ACROSS = 256;
    private static final int LEAST_WIDE = 32;
    /** The slope that makes a cell look lit from the north or in shade, as on maps. */
    private static final double STEEP = 0.12;
    /** Metres of water from which on the sea is darker, and darker still. */
    private static final int DEEP = 60;
    private static final int DEEPEST = 180;

    public Globe {
        if (across < 1 || across > MOST_ACROSS || colors.length != 6 * across * across) {
            throw new IllegalArgumentException(colors.length + " colours can't be a globe of " + across + " across");
        }
    }

    /** The index of a cell. */
    public int index(int face, int x, int z) {
        return (face * across + z) * across + x;
    }

    /** What {@code planet} looks like in the world with {@code worldSeed}. It takes a while; any thread will do. */
    public static Globe of(PlanetSpec planet, long worldSeed) {
        int across = Math.min(MOST_ACROSS, planet.cells() / LEAST_WIDE);
        int step = planet.cells() / across;
        Globe globe = new Globe(across, new byte[6 * across * across]);
        for (PlanetFace face : PlanetFace.values()) {
            for (int x = 0; x < across; x++) {
                int north = 0;
                for (int z = 0; z < across; z++) {
                    TerrainColumns column = PlanetTerrain.column(new PlanetHit(planet,
                            new FaceCell(face, x * step + step / 2, z * step + step / 2)), worldSeed);
                    int height = column.height(0, 0);
                    globe.colors[globe.index(face.id(), x, z)] = color(planet, height, column.biome(0, 0),
                            z == 0 ? 0 : (double) (height - north) / step);
                    north = height;
                }
            }
        }
        return globe;
    }

    private static byte color(PlanetSpec planet, int height, PlanetBiome biome, double slope) {
        int top = ColumnMaterials.topY(height, planet.kind());
        Ground ground = ColumnMaterials.at(top, height, biome, planet.kind());
        if (ground == Ground.WATER) {
            return MapColor.WATER.getPackedId(height > -DEEP ? MapColor.Brightness.HIGH
                    : height > -DEEPEST ? MapColor.Brightness.NORMAL : MapColor.Brightness.LOW);
        }
        MapColor color = switch (biome) {
            case FOREST -> MapColor.PLANT;
            case JUNGLE -> MapColor.COLOR_GREEN;
            case TAIGA -> MapColor.TERRACOTTA_CYAN;
            case TUNDRA -> MapColor.CLAY;
            case SAVANNA -> MapColor.TERRACOTTA_YELLOW;
            case BARREN -> height < 0 ? MapColor.STONE : MapColor.COLOR_LIGHT_GRAY;
            default -> GroundStates.of(ground).getBlock().defaultMapColor();
        };
        return color.getPackedId(slope > STEEP ? MapColor.Brightness.HIGH
                : slope < -STEEP ? MapColor.Brightness.LOW : MapColor.Brightness.NORMAL);
    }
}
