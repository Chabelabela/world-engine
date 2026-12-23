package io.github.chabelabela.worldengine.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ShipLightTest {
    private static final short AIR = ShipLight.cell(0, 0, true);
    private static final short STONE = ShipLight.cell(15, 0, false);
    private static final short LAMP = ShipLight.cell(15, 15, false);

    /** Section (0, 0, 0) filled with air, then a hollow stone cube from 2 to 8, open on top if asked. */
    private static Map<Long, short[]> hollowCube(boolean openTop) {
        short[] cells = new short[ShipCells.SECTION_BLOCKS];
        java.util.Arrays.fill(cells, AIR);
        for (int x = 2; x <= 8; x++) {
            for (int y = 2; y <= 8; y++) {
                for (int z = 2; z <= 8; z++) {
                    boolean shell = x == 2 || x == 8 || y == 2 || y == 8 || z == 2 || z == 8;
                    if (shell && !(openTop && y == 8 && x > 2 && x < 8 && z > 2 && z < 8)) {
                        cells[ShipCells.indexIn(x, y, z)] = STONE;
                    }
                }
            }
        }
        Map<Long, short[]> sections = new HashMap<>();
        sections.put(ShipCells.pack(0, 0, 0), cells);
        return sections;
    }

    @Test
    void outsideAndOpenAirGetTheSky() {
        ShipLight light = ShipLight.compute(hollowCube(false), 15, 0);
        assertEquals(15, light.sky(0, 0, 0));
        assertEquals(15, light.sky(5, 12, 5));
        assertEquals(15, light.sky(100, 100, 100)); // no section: outside
        assertEquals(0, light.block(5, 12, 5));
    }

    @Test
    void aClosedRoomIsDark() {
        ShipLight light = ShipLight.compute(hollowCube(false), 15, 0);
        assertEquals(0, light.sky(5, 5, 5));
        assertEquals(0, light.block(5, 5, 5));
    }

    @Test
    void anOpenTopLetsTheSkyStraightDown() {
        ShipLight light = ShipLight.compute(hollowCube(true), 15, 0);
        assertEquals(15, light.sky(5, 3, 5));
        assertEquals(15, light.sky(3, 3, 3));
        assertEquals(13, light.sky(5, 1, 5)); // under the floor: from outside below, one block in
    }

    @Test
    void lampsLightTheRoomFallingOffByOne() {
        Map<Long, short[]> sections = hollowCube(false);
        sections.get(ShipCells.pack(0, 0, 0))[ShipCells.indexIn(5, 3, 5)] = LAMP;
        ShipLight light = ShipLight.compute(sections, 15, 0);
        assertEquals(15, light.block(5, 3, 5));
        assertEquals(14, light.block(5, 4, 5));
        assertEquals(12, light.block(5, 6, 5));
        assertEquals(0, light.block(5, 12, 5)); // the shell keeps it in
    }

    @Test
    void theWorldsLightComesInFromOutsideAndDims() {
        ShipLight light = ShipLight.compute(hollowCube(true), 7, 9);
        assertEquals(7, light.sky(0, 15, 0));
        assertEquals(9, light.block(100, 0, 0));
        assertEquals(8, light.block(0, 0, 0));
        assertEquals(7, light.sky(5, 3, 5));
    }

    @Test
    void lightCrossesIntoNeighbourSections() {
        Map<Long, short[]> sections = new HashMap<>();
        short[] dark = new short[ShipCells.SECTION_BLOCKS];
        java.util.Arrays.fill(dark, STONE);
        short[] room = new short[ShipCells.SECTION_BLOCKS];
        java.util.Arrays.fill(room, STONE);
        room[ShipCells.indexIn(0, 0, 0)] = LAMP;
        dark[ShipCells.indexIn(-1, 0, 0)] = AIR;
        sections.put(ShipCells.pack(0, 0, 0), room);
        sections.put(ShipCells.pack(-1, 0, 0), dark);
        ShipLight light = ShipLight.compute(sections, 15, 0);
        // The air cell next to the lamp is in the next section west: the lamp's light reaches it.
        assertEquals(14, light.block(-1, 0, 0));
        assertEquals(0, light.block(-2, 0, 0)); // stone
    }

    /** A one-block-thick stone floor, y = -1, x and z from -4 to 3: the sections above it hold no blocks. */
    private static Map<Long, short[]> floorWithLampAt(int lampX, int lampZ) {
        Map<Long, short[]> sections = new HashMap<>();
        for (int x = -4; x <= 3; x++) {
            for (int z = -4; z <= 3; z++) {
                set(sections, x, -1, z, STONE);
            }
        }
        set(sections, lampX, 0, lampZ, LAMP);
        return sections;
    }

    private static void set(Map<Long, short[]> sections, int x, int y, int z, short cell) {
        sections.computeIfAbsent(ShipCells.sectionOf(x, y, z), key -> {
            short[] cells = new short[ShipCells.SECTION_BLOCKS];
            java.util.Arrays.fill(cells, AIR);
            return cells;
        })[ShipCells.indexIn(x, y, z)] = cell;
    }

    @Test
    void lampsLightTheAirInSectionsWithoutBlocks() {
        ShipLight light = ShipLight.compute(floorWithLampAt(0, 0), 15, 0);
        assertEquals(14, light.block(1, 0, 0)); // the lamp's own section
        assertEquals(14, light.block(-1, 0, 0)); // over the floor, in sections that hold no blocks
        assertEquals(13, light.block(-1, 0, -1));
        assertEquals(1, light.block(-14, 0, 0));
        assertEquals(0, light.block(-15, 0, 0));
        assertEquals(15, light.sky(-1, 0, 0));
    }

    @Test
    void lampsDimmerThanTheWorldLeaveOutsideAsItIs() {
        ShipLight light = ShipLight.compute(floorWithLampAt(0, 0), 15, 13);
        assertEquals(14, light.block(-1, 0, 0));
        assertEquals(13, light.block(-2, 0, 0));
        assertEquals(13, light.block(-9, 0, 0));
    }

    @Test
    void aMovedLampChangesTheLightOfSectionsWithoutBlocks() {
        long empty = ShipCells.pack(-1, 0, -1);
        ShipLight near = ShipLight.compute(floorWithLampAt(0, 0), 15, 0);
        ShipLight far = ShipLight.compute(floorWithLampAt(3, 3), 15, 0);
        ShipLight same = ShipLight.compute(floorWithLampAt(0, 0), 15, 0);
        assertTrue(near.sections().contains(empty));
        assertFalse(near.sameIn(far, empty));
        assertTrue(near.sameIn(same, empty));
    }
}
