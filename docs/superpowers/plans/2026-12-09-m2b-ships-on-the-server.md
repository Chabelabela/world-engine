# M2b Ships on the Server Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use anthropic-skills:subagent-driven-development (recommended) or anthropic-skills:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** ships exist on the server and obey physics ([M2 overview](2026-11-24-m2-overview.md), ROADMAP §5 M2):
- **A Ship Core block.** Using it with an empty hand turns the structure it is part of into a ship. Everything joined to the core through shared faces goes, except air, fluids and the natural ground it stands on (a datapack tag). The cap is 32,768 blocks.
- **The shipyard.** The ship's blocks move into a plot of their own: 512 × 512 blocks, at x = 20,000,000, in empty space (ADR 0001). There they keep their layout and block entities.
- **Physics.** The ship becomes a rigid body in M2a's physics world, where its blocks were:
  - its mass comes from a datapack table of block densities;
  - it falls, collides with the terrain around it, and comes to rest;
  - its gravity follows the planet below it and its altitude.
- **Ships are saved with the world** and come back on restart, rebuilt from their plots.
- **`/worldengine ship assemble | list | info | velocity | remove`.**

Ships aren't drawn yet: an assembled ship disappears from view until M2c draws it.

**Architecture:**
- **Pure Java (`planet`, `ship`):**
  - `PlanetSpec.surfaceGravity` and `gravityAt(altitude)` give g·(R/(R+h))²;
  - `Shipyard` lays out the plots;
  - `FloodFill` finds a structure's blocks;
  - `BlockDensities` reads the density table.
- **Minecraft (`ship`):**
  - `BlockMasses` loads the table from datapacks (`data/worldengine/ships/block_densities.json`);
  - `BlockShapes` turns collision shapes into M2a's full cubes and boxes;
  - `ShipRecord` and `Ships` are the saved registry;
  - `ShipAssembly` moves a structure into a plot;
  - `ShipHost` runs one level's ships. It owns a `PhysicsThread` and, every server tick, it:
    - takes the ships' motion from the physics snapshot;
    - feeds the terrain sections around each ship, keeping their chunks loaded;
    - resends a section when a block in it changes;
    - sets each ship's gravity;
    - queues the next three steps.
  - The universe level gets a host while the server runs. GameTests make their own, ticked by hand, with physics on the server thread and Earth's gravity everywhere: the GameTest level puts tests far from every planet.
- **Content (`content`):** `ShipCoreBlock` and its item, in the creative Functional Blocks tab, registered by `WorldEngineBlocks`.
- **Wiring:**
  - `WorldEngineMod` registers the blocks, the table and the host;
  - `ServerLevelMixin` tells hosts about block changes;
  - `WorldEngineCommands` gets the `ship` commands.

**Tech Stack:** Java 25 · Minecraft 26.3 + Fabric API 0.166.2 (resource loader v1, creative tab API v1, GameTest API v1) · M2a's physics core through the bridge · JUnit 5

**What has been checked before execution (2026-12-09):** every file in this plan was built and run from a scratch worktree of `7f8f0b2`.
- ✅ **Pure Java:** the planet and ship JUnit tests pass on JDK 21: 72, among them the new `ShipyardTest`, `FloodFillTest`, `BlockDensitiesTest` and the gravity test in `PlanetsTest`.
- ✅ **In CI** ([mc-api run #24](https://github.com/Chabelabela/world-engine/actions/runs/48347227559); a temporary workflow, removed afterwards):
  - the mod compiled against Minecraft 26.3, and `./gradlew build` passed, with every JUnit test;
  - all 32 GameTests passed, 7 of them new:
    - assembly moves a raft and its core into a plot, with a mass of 6,400 kg centred over the core;
    - it leaves the ground behind;
    - an assembled ship falls onto stone and comes to rest, asleep, within 1 cm;
    - a saved registry survives NBT, and a new host rebuilds the ship from its plot;
    - removing a ship clears its plot;
    - gravity comes from the planet below;
    - masses come from the density table;
  - the client GameTest still passes.
- ✅ **The plan reproduces that code:** replaying this plan's steps onto a clean `7f8f0b2` gives the same files, byte for byte, as the tree CI built and tested.
- ⚠️ **Not checked:** using the Ship Core in a real client, a restart of a real World Engine world, and how the host behaves with many ships. See Task 9's manual checks.

**Environment note:** without JDK 25 (as in Claude cloud sessions), skip the `./gradlew` steps and rely on CI (Task 9). Don't download JDKs. The pure planet and ship tests run on any JDK ≥ 21 with the JUnit console launcher and Gson on the class path.

**Post-execution note (2026-12-09):** executed with Haiku implementers and a Sonnet reviewer and fixer. Every file matched the CI-verified reference byte for byte. The review's follow-ups are in three commits (`714850e`, `899c07a`, `96b109b`), so **the repository, not these code blocks, is authoritative:**
- **The host only commands ships the physics world has.**
  - It keeps the ids it has added.
  - Gravity, velocity and removal go only to those ids.
  - A saved ship whose motion isn't finite, or whose record throws, is forgotten with a log line instead of stopping the physics thread.
  - Starting the host can fail without crashing the server.
  - `close()` keeps the last motion.
- **Assembly rolls back.**
  - The ship goes into the physics world before the originals are removed.
  - If the copy throws, or the plot copy has nothing to collide with, the plot is cleared and the structure stays where it was.
- **Densities lie within 0.001 to 1,000,000 kg/m³,** so a datapack can't give the core a mass it refuses.
- **`minecraft:sandstone` stays behind** (desert planets have a sandstone layer).
- **The chunks a ship needs are kept ticking** as well as loaded, so terrain edits there reach the physics world.
- **`ShipGeometry`:** the box of terrain around a ship moved into this pure class (with `ShipGeometryTest`), and it grows with the ship's spin as well as its speed.
- **The physics backlog is capped:** `PhysicsThread.pendingTicks()`, and a server tick queues no physics while two are pending.
- **`/worldengine ship assemble`** checks that the position is loaded in the universe level, where it assembles.
- **New GameTests:**
  - a chest and its contents travel with the ship, with nothing spilled;
  - a resting ship falls once the ground under it is removed;
  - every test checks that physics is still running.

  The lost-ground test first makes its chunks ticking with a forced ticket, as the seam mirror tests do (`43849b6`). Vanilla reports block changes only in ticking chunks, and a ship's own ticket takes effect a server tick later, after the test.
- **Not changed:** the review read `"condition"` in the Ship Core's loot table as a typo, but 26.3's own block loot tables use that key.

---

## File map

| Path | Change | Responsibility |
|---|---|---|
| `mod/src/main/java/…/planet/PlanetSpec.java` | Modify | `surfaceGravity`, `radius()`, `gravityAt(altitude)` |
| `mod/src/main/java/…/planet/Planets.java` | Modify | 9.81 m/s² at home, 1.62 on the moon |
| `mod/src/test/java/…/planet/PlanetsTest.java`, `LocalTimeTest.java` | Modify | Gravity; the new constructor argument |
| `mod/src/main/java/…/ship/Shipyard.java` | Create | Plots |
| `mod/src/main/java/…/ship/FloodFill.java` | Create | A structure's blocks |
| `mod/src/main/java/…/ship/BlockDensities.java` | Create | The density table |
| `mod/src/main/resources/data/worldengine/ships/block_densities.json` | Create | Its shipped content |
| `mod/src/main/java/…/ship/BlockMasses.java` | Create | Loads it; a block's mass |
| `mod/src/main/java/…/ship/BlockShapes.java` | Create | Collision shapes as the core takes them |
| `mod/src/main/java/…/ship/ShipRecord.java`, `Ships.java` | Create | The saved registry |
| `mod/src/main/java/…/ship/ShipAssembly.java` | Create | Structure → plot → ship |
| `mod/src/main/resources/data/worldengine/tags/block/not_ship.json` | Create | Ground never taken into a ship |
| `mod/src/main/java/…/ship/ShipHost.java` | Create | One level's ships and their physics |
| `mod/src/main/java/…/mixin/ServerLevelMixin.java` | Modify | Tell hosts about block changes |
| `mod/src/main/java/…/content/ShipCoreBlock.java`, `WorldEngineBlocks.java` | Create | The Ship Core |
| `mod/src/main/resources/assets/worldengine/{blockstates,models/block,items}/ship_core.json` | Create | Its looks (the lodestone's textures) |
| `mod/src/main/resources/data/worldengine/loot_table/blocks/ship_core.json` | Create | It drops itself |
| `mod/src/main/resources/assets/worldengine/lang/en_us.json` | Modify | Its name |
| `mod/src/main/java/…/WorldEngineMod.java` | Modify | Registers the blocks, the table and the host |
| `mod/src/main/java/…/WorldEngineCommands.java` | Modify | `/worldengine ship …` |
| `mod/src/test/java/…/ship/{Shipyard,FloodFill,BlockDensities}Test.java` | Create | Unit tests |
| `mod/src/gametest/java/…/gametest/ShipGameTests.java` | Create | Ships in a real server |
| `mod/src/gametest/resources/fabric.mod.json` | Modify | Register them |

(`…` = `io/github/chabelabela/worldengine`.)

---

### Task 1: Each planet's gravity

ROADMAP §4.3: gravity in the surface frame is −Y, scaled by altitude as g·(R/(R+h))². The radius follows from the equal-angle projection, which makes one block one metre along the equator: 4N = 2πR.

**Files:**
- Modify: `mod/src/main/java/…/planet/PlanetSpec.java`, `mod/src/main/java/…/planet/Planets.java`, `mod/src/test/java/…/planet/PlanetsTest.java`, `mod/src/test/java/…/planet/LocalTimeTest.java`

- [ ] **Step 1: The test.** In `PlanetsTest`, add `import static org.junit.jupiter.api.Assertions.assertThrows;` after the `assertSame` import, and before `planetSeedsAreDistinctAndPinned` add:

```java
    @Test
    void gravityFallsOffWithAltitude() {
        assertEquals(10_430.4, Planets.HOME.radius(), 0.1);
        assertEquals(9.81, Planets.HOME.gravityAt(0), 1e-12);
        assertEquals(1.62, Planets.MOON.gravityAt(0), 1e-12);
        // 1.5 km up, at the handoff to the ship frame: (R / (R + h))² of the surface value.
        double f = Planets.HOME.radius() / (Planets.HOME.radius() + 1_500);
        assertEquals(9.81 * f * f, Planets.HOME.gravityAt(1_500), 1e-12);
        assertTrue(Planets.HOME.gravityAt(1_500) < 7.6);
        assertEquals(Planets.HOME.gravityAt(-Planets.HOME.radius() / 2), Planets.HOME.gravityAt(-1e9), 1e-12);
        assertThrows(IllegalArgumentException.class, () -> new PlanetSpec("x", 1L, PlanetKind.BARREN,
                new PlanetLayout(0, 0, 4_096), 1, 0.0));
    }
```

In `LocalTimeTest.aDayMustLastSomeTicks`, the planet gets a gravity: `new PlanetLayout(0, 0, 4_096), 0));` becomes `new PlanetLayout(0, 0, 4_096), 0, 9.81));`.

- [ ] **Step 2: Watch it fail to compile.** Run: `cd mod && ./gradlew test --tests '*PlanetsTest'`. Expected: compilation fails (`gravityAt`, `radius` and the six-argument constructor don't exist).

- [ ] **Step 3: `PlanetSpec`.** Replace the record's Javadoc, header and compact constructor (everything before `/** Blocks per face edge. */`) with:

```java
/**
 * Everything the mod needs to know about one planet: its name (as in {@code we-orbit}), how its terrain seed
 * derives from the world seed, its kind, where its faces sit in the level, how many ticks one of its days lasts, and
 * its surface gravity in m/s².
 */
public record PlanetSpec(String name, long seedSalt, PlanetKind kind, PlanetLayout layout, int dayTicks,
        double surfaceGravity) {
    public PlanetSpec {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(layout, "layout");
        if (dayTicks <= 0) {
            throw new IllegalArgumentException("dayTicks must be positive: " + dayTicks);
        }
        if (!(surfaceGravity > 0 && Double.isFinite(surfaceGravity))) {
            throw new IllegalArgumentException("surfaceGravity must be positive: " + surfaceGravity);
        }
    }
```

and, after the compact constructor, add:

```java
    /**
     * Metres from the planet's centre to its datum (sea level). The equal-angle projection makes one block one metre
     * along the equator, so the four equatorial faces span 2πR.
     */
    public double radius() {
        return 2.0 * cells() / Math.PI;
    }

    /**
     * Gravity in m/s² at {@code altitude} metres above the datum: {@code g·(R/(R+h))²} (ROADMAP §4.3). Depths below
     * half the radius count as half the radius.
     */
    public double gravityAt(double altitude) {
        double r = radius();
        double f = r / (r + Math.max(altitude, -r / 2));
        return surfaceGravity * f * f;
    }
```

- [ ] **Step 4: `Planets`.** Give each planet its gravity, as the last constructor argument, and say so in its Javadoc:

```java
    /**
     * ROADMAP §4.4: 16,384 blocks per face edge, radius 10,430 m, Earth's 9.81 m/s². A day is Minecraft's: 20
     * minutes.
     */
    public static final PlanetSpec HOME = new PlanetSpec("home", 0x9E3779B97F4A7C15L, PlanetKind.TERRESTRIAL,
            new PlanetLayout(-24_576, -8_192, 16_384), LocalTime.MINECRAFT_DAY, 9.81);
    /**
     * 4,096 blocks per face edge, radius 2,608 m, the Moon's 1.62 m/s². It turns once per orbit, as tidally locked
     * moons do; a lunar month is Minecraft's eight days, so a day on the moon lasts 160 minutes.
     */
    public static final PlanetSpec MOON = new PlanetSpec("moon", 0xD1B54A32D192ED03L, PlanetKind.BARREN,
            new PlanetLayout(100_000, -2_048, 4_096), 8 * LocalTime.MINECRAFT_DAY, 1.62);
```

- [ ] **Step 5: Run the tests.** Run: `cd mod && ./gradlew test --tests '*PlanetsTest' --tests '*LocalTimeTest'`. Expected: all pass.

- [ ] **Step 6: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine/planet mod/src/test/java/io/github/chabelabela/worldengine/planet
git commit -m "M2b: each planet's gravity, falling off with altitude"
```

---

### Task 2: Plots and structures

A ship's blocks keep their layout around its anchor: the centre column of its plot, at the height its Ship Core was built at. The flood fill follows shared faces only, so blocks that merely touch at an edge or a corner aren't one structure.

**Files:**
- Create: `mod/src/main/java/…/ship/Shipyard.java`, `mod/src/main/java/…/ship/FloodFill.java`, `mod/src/test/java/…/ship/ShipyardTest.java`, `mod/src/test/java/…/ship/FloodFillTest.java`

- [ ] **Step 1: The tests.** `ShipyardTest.java`:

```java
package io.github.chabelabela.worldengine.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chabelabela.worldengine.planet.Planets;
import org.junit.jupiter.api.Test;

class ShipyardTest {
    @Test
    void plotsAreLaidOutInRows() {
        assertEquals(20_000_256, Shipyard.anchorX(0));
        assertEquals(256, Shipyard.anchorZ(0));
        assertEquals(20_000_768, Shipyard.anchorX(1));
        assertEquals(20_000_256, Shipyard.anchorX(Shipyard.PLOTS_PER_ROW));
        assertEquals(768, Shipyard.anchorZ(Shipyard.PLOTS_PER_ROW));
        assertThrows(IllegalArgumentException.class, () -> Shipyard.anchorX(-1));
        assertThrows(IllegalArgumentException.class, () -> Shipyard.anchorX(Shipyard.MAX_PLOTS));
    }

    @Test
    void everyAnchorIsInItsOwnPlot() {
        for (int plot : new int[] {0, 1, 1_023, 1_024, 5_000_003, Shipyard.MAX_PLOTS - 1}) {
            int x = Shipyard.anchorX(plot);
            int z = Shipyard.anchorZ(plot);
            assertEquals(plot, Shipyard.plotAt(x, z));
            assertEquals(plot, Shipyard.plotAt(x - 256, z + 255));
            assertTrue(Shipyard.fits(-256, 255));
            assertFalse(Shipyard.fits(256, 0));
            assertFalse(Shipyard.fits(0, -257));
        }
        assertEquals(-1, Shipyard.plotAt(0, 0));
        assertEquals(-1, Shipyard.plotAt(Shipyard.ORIGIN_X + 1_024 * 512, 0));
    }

    @Test
    void theShipyardIsFarFromEveryPlanetAndInsideTheWorldBorder() {
        assertNull(Planets.at(Shipyard.anchorX(0), Shipyard.anchorZ(0)));
        int last = Shipyard.MAX_PLOTS - 1;
        assertTrue(Shipyard.anchorX(last) + 256 < 29_999_984);
        assertTrue(Shipyard.anchorZ(last) + 256 < 29_999_984);
    }
}
```

`FloodFillTest.java`:

```java
package io.github.chabelabela.worldengine.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FloodFillTest {
    @Test
    void findsBlocksJoinedByFacesOnly() {
        // A 3x1x3 slab, and a block touching it only at an edge, which is left out.
        Set<FloodFill.Pos> solid = new HashSet<>();
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                solid.add(new FloodFill.Pos(x, 0, z));
            }
        }
        solid.add(new FloodFill.Pos(3, 1, 0));
        FloodFill.Result r = FloodFill.fill(1, 0, 1, (x, y, z) -> solid.contains(new FloodFill.Pos(x, y, z)), 100);
        assertEquals(9, r.blocks().size());
        assertEquals(new FloodFill.Pos(1, 0, 1), r.blocks().get(0));
        assertFalse(r.tooMany());
        assertFalse(r.blocks().contains(new FloodFill.Pos(3, 1, 0)));
    }

    @Test
    void stopsPastTheLimit() {
        FloodFill.Result r = FloodFill.fill(0, 0, 0, (x, y, z) -> y == 0, 50);
        assertTrue(r.tooMany());
        assertEquals(51, r.blocks().size());
    }

    @Test
    void aRejectedStartFindsNothing() {
        FloodFill.Result r = FloodFill.fill(0, 0, 0, (x, y, z) -> false, 50);
        assertTrue(r.blocks().isEmpty());
        assertFalse(r.tooMany());
    }
}
```

- [ ] **Step 2: The shipyard.** `mod/src/main/java/io/github/chabelabela/worldengine/ship/Shipyard.java`:

```java
package io.github.chabelabela.worldengine.ship;

/**
 * Where ships keep their blocks (ADR 0001): one {@link #PLOT_SIZE} by {@link #PLOT_SIZE} plot per ship, in rows of
 * {@link #PLOTS_PER_ROW} plots from ({@link #ORIGIN_X}, {@link #ORIGIN_Z}), far from every planet, where the universe
 * level is empty. A ship's blocks keep their layout around its anchor: the plot's centre column, at the height its
 * Ship Core was built at.
 */
public final class Shipyard {
    /** The west edge of plot 0. */
    public static final int ORIGIN_X = 20_000_000;
    /** The north edge of plot 0. */
    public static final int ORIGIN_Z = 0;
    public static final int PLOT_SIZE = 512;
    public static final int PLOTS_PER_ROW = 1_024;
    /** Rows stop well inside the world border (30 million blocks). */
    public static final int MAX_PLOTS = PLOTS_PER_ROW * 50_000;

    private Shipyard() {
    }

    /** Block x of plot {@code plot}'s anchor column. */
    public static int anchorX(int plot) {
        check(plot);
        return ORIGIN_X + PLOT_SIZE * (plot % PLOTS_PER_ROW) + PLOT_SIZE / 2;
    }

    /** Block z of plot {@code plot}'s anchor column. */
    public static int anchorZ(int plot) {
        check(plot);
        return ORIGIN_Z + PLOT_SIZE * (plot / PLOTS_PER_ROW) + PLOT_SIZE / 2;
    }

    /** True if the column {@code dx}, {@code dz} blocks from a plot's anchor lies inside the plot. */
    public static boolean fits(int dx, int dz) {
        int half = PLOT_SIZE / 2;
        return dx >= -half && dx < half && dz >= -half && dz < half;
    }

    /** The plot holding block column ({@code x}, {@code z}), or -1 outside the shipyard. */
    public static int plotAt(int x, int z) {
        if (x < ORIGIN_X || z < ORIGIN_Z) {
            return -1;
        }
        long column = ((long) x - ORIGIN_X) / PLOT_SIZE;
        long row = ((long) z - ORIGIN_Z) / PLOT_SIZE;
        if (column >= PLOTS_PER_ROW) {
            return -1;
        }
        long plot = row * PLOTS_PER_ROW + column;
        return plot < MAX_PLOTS ? (int) plot : -1;
    }

    private static void check(int plot) {
        if (plot < 0 || plot >= MAX_PLOTS) {
            throw new IllegalArgumentException("No plot " + plot);
        }
    }
}
```

- [ ] **Step 3: The flood fill.** `mod/src/main/java/io/github/chabelabela/worldengine/ship/FloodFill.java`:

```java
package io.github.chabelabela.worldengine.ship;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds the blocks a structure is made of: every block reachable from a start block through shared faces that the
 * filter accepts, nearest first, up to a limit.
 */
public final class FloodFill {
    /** A block position. */
    public record Pos(int x, int y, int z) {
    }

    /** The blocks found, the start first; {@code tooMany} if there were more than the limit (then only some). */
    public record Result(List<Pos> blocks, boolean tooMany) {
    }

    /** Which blocks belong to the structure. */
    @FunctionalInterface
    public interface Filter {
        boolean include(int x, int y, int z);
    }

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private FloodFill() {
    }

    /** The structure around ({@code x}, {@code y}, {@code z}); empty if the filter rejects the start itself. */
    public static Result fill(int x, int y, int z, Filter filter, int limit) {
        List<Pos> found = new ArrayList<>();
        if (!filter.include(x, y, z)) {
            return new Result(found, false);
        }
        Set<Pos> seen = new HashSet<>();
        ArrayDeque<Pos> queue = new ArrayDeque<>();
        Pos start = new Pos(x, y, z);
        seen.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            Pos p = queue.poll();
            found.add(p);
            if (found.size() > limit) {
                return new Result(found, true);
            }
            for (int[] f : FACES) {
                Pos n = new Pos(p.x() + f[0], p.y() + f[1], p.z() + f[2]);
                if (seen.add(n) && filter.include(n.x(), n.y(), n.z())) {
                    queue.add(n);
                }
            }
        }
        return new Result(found, false);
    }
}
```

- [ ] **Step 4: Run the tests.** Run: `cd mod && ./gradlew test --tests '*ShipyardTest' --tests '*FloodFillTest'`. Expected: 6 passed.

- [ ] **Step 5: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine/ship mod/src/test/java/io/github/chabelabela/worldengine/ship
git commit -m "M2b: the shipyard's plots, and the flood fill that finds a structure"
```

---

### Task 3: The block density table

The ROADMAP's block properties table. The shipped table gives metals, glass, wool, ice, wood, snow and leaves their densities. Everything else gets the density of its tool class (`mineable/pickaxe` is rock, `mineable/axe` wood, `mineable/shovel` soil, `mineable/hoe` organic), and the rest 1,000 kg/m³. A datapack replaces the whole file. A block's mass is its density times the volume of its collision boxes, with 0.01 m³ at least, so a torch weighs 10 kg.

**Files:**
- Create: `mod/src/main/java/…/ship/BlockDensities.java`, `mod/src/main/resources/data/worldengine/ships/block_densities.json`, `mod/src/main/java/…/ship/BlockMasses.java`, `mod/src/test/java/…/ship/BlockDensitiesTest.java`
- Modify: `mod/src/main/java/…/WorldEngineMod.java`

- [ ] **Step 1: The test.** `BlockDensitiesTest.java`:

```java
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
```

- [ ] **Step 2: The table.** `BlockDensities.java`:

```java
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
 * <p>A rule's {@code blocks} is a block id or, after {@code #}, a block tag. The first rule that matches a block gives
 * its density; a block that no rule matches gets the default.
 */
public record BlockDensities(double defaultDensity, List<Rule> rules) {
    /** Used until the datapack file is read, and when it can't be. */
    public static final BlockDensities FALLBACK = new BlockDensities(1000, List.of());
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    /** One rule: {@code blocks} is a block id, or a block tag after {@code #}. */
    public record Rule(String blocks, double density) {
        public Rule {
            String name = blocks.startsWith("#") ? blocks.substring(1) : blocks;
            if (!ID.matcher(name).matches()) {
                throw new IllegalArgumentException("Not a block id or #tag: " + blocks);
            }
            requirePositive(density, blocks);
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
        requirePositive(defaultDensity, "default");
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

    private static void requirePositive(double density, String what) {
        if (!(density > 0 && Double.isFinite(density))) {
            throw new IllegalArgumentException("The density of " + what + " must be positive: " + density);
        }
    }
}
```

and its shipped content, `mod/src/main/resources/data/worldengine/ships/block_densities.json`:

```json
{
  "default": 1000,
  "rules": [
    {"blocks": "minecraft:gold_block", "density": 19300},
    {"blocks": "minecraft:raw_gold_block", "density": 9000},
    {"blocks": "minecraft:netherite_block", "density": 12000},
    {"blocks": "minecraft:iron_block", "density": 7870},
    {"blocks": "minecraft:raw_iron_block", "density": 4500},
    {"blocks": "minecraft:copper_block", "density": 8960},
    {"blocks": "minecraft:raw_copper_block", "density": 4500},
    {"blocks": "minecraft:diamond_block", "density": 3500},
    {"blocks": "minecraft:emerald_block", "density": 2750},
    {"blocks": "minecraft:lapis_block", "density": 2800},
    {"blocks": "minecraft:redstone_block", "density": 5200},
    {"blocks": "minecraft:coal_block", "density": 1350},
    {"blocks": "minecraft:obsidian", "density": 2600},
    {"blocks": "minecraft:crying_obsidian", "density": 2600},
    {"blocks": "minecraft:iron_bars", "density": 7870},
    {"blocks": "minecraft:iron_door", "density": 7870},
    {"blocks": "minecraft:iron_trapdoor", "density": 7870},
    {"blocks": "minecraft:hopper", "density": 7870},
    {"blocks": "minecraft:cauldron", "density": 7870},
    {"blocks": "#minecraft:anvil", "density": 7870},
    {"blocks": "#minecraft:rails", "density": 7870},
    {"blocks": "#minecraft:chains", "density": 7870},
    {"blocks": "#minecraft:copper", "density": 8960},
    {"blocks": "#minecraft:impermeable", "density": 2500},
    {"blocks": "#minecraft:ice", "density": 917},
    {"blocks": "minecraft:snow_block", "density": 300},
    {"blocks": "minecraft:snow", "density": 300},
    {"blocks": "#minecraft:wool", "density": 100},
    {"blocks": "#minecraft:leaves", "density": 150},
    {"blocks": "#minecraft:logs", "density": 700},
    {"blocks": "#minecraft:planks", "density": 600},
    {"blocks": "#minecraft:mineable/axe", "density": 600},
    {"blocks": "#minecraft:mineable/hoe", "density": 300},
    {"blocks": "#minecraft:mineable/shovel", "density": 1600},
    {"blocks": "#minecraft:mineable/pickaxe", "density": 2500}
  ]
}
```

- [ ] **Step 3: Run the test.** Run: `cd mod && ./gradlew test --tests '*BlockDensitiesTest'`. Expected: 4 passed.

- [ ] **Step 4: Masses.** `BlockMasses.java` reads the table on every datapack (re)load through Fabric's resource loader. It caches each block's density until the next reload, and resolves tags when a block is first weighed:

```java
package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import java.io.IOException;
import java.io.Reader;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.tags.TagKey;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Blocks' masses for ships: their density from the {@link BlockDensities} table times their volume. */
public final class BlockMasses {
    /** The table's file in datapacks: {@code data/worldengine/ships/block_densities.json}. */
    public static final Identifier FILE = WorldEngineMod.id("ships/block_densities.json");
    /** The volume, in m³, of a block that doesn't collide (a torch, a flower), so that it still weighs something. */
    public static final double MIN_VOLUME = 0.01;

    private static volatile BlockDensities densities = BlockDensities.FALLBACK;
    private static final Map<Block, Double> CACHE = new ConcurrentHashMap<>();

    private BlockMasses() {
    }

    /** Reads the table on every datapack (re)load. Call once, from the mod initializer. */
    public static void register() {
        ResourceLoader.get(PackType.SERVER_DATA).registerReloadListener(WorldEngineMod.id("block_densities"),
                new SimplePreparableReloadListener<BlockDensities>() {
                    @Override
                    protected BlockDensities prepare(ResourceManager manager, ProfilerFiller profiler) {
                        return read(manager);
                    }

                    @Override
                    protected void apply(BlockDensities table, ResourceManager manager, ProfilerFiller profiler) {
                        densities = table;
                        CACHE.clear();
                    }
                });
    }

    static BlockDensities read(ResourceManager manager) {
        Optional<Resource> resource = manager.getResource(FILE);
        if (resource.isEmpty()) {
            WorldEngineMod.LOGGER.error("No {} in the datapacks; every block weighs {} kg/m³", FILE,
                    BlockDensities.FALLBACK.defaultDensity());
            return BlockDensities.FALLBACK;
        }
        try (Reader reader = resource.get().openAsReader()) {
            return BlockDensities.parse(reader);
        } catch (IOException | IllegalArgumentException e) {
            WorldEngineMod.LOGGER.error("Could not read {}; every block weighs {} kg/m³", FILE,
                    BlockDensities.FALLBACK.defaultDensity(), e);
            return BlockDensities.FALLBACK;
        }
    }

    /** The density of {@code state}'s block, in kg/m³. */
    public static double density(BlockState state) {
        return CACHE.computeIfAbsent(state.getBlock(), block -> densities.densityOf(
                BuiltInRegistries.BLOCK.getKey(block).toString(),
                tag -> state.is(TagKey.create(Registries.BLOCK, Identifier.parse(tag)))));
    }

    /** The mass in kilograms of {@code state} filling {@code volume} m³ ({@link #MIN_VOLUME} at least). */
    public static double mass(BlockState state, double volume) {
        return density(state) * Math.max(volume, MIN_VOLUME);
    }
}
```

In `WorldEngineMod`, add `import io.github.chabelabela.worldengine.ship.BlockMasses;` after the `TerrainStamp` import, and register the table right after the biome source:

```java
        Registry.register(BuiltInRegistries.BIOME_SOURCE, id("universe"), UniverseBiomeSource.CODEC);
        BlockMasses.register();
```

- [ ] **Step 5: Compile.** Run: `cd mod && ./gradlew compileJava`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 6: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine mod/src/main/resources/data/worldengine/ships mod/src/test/java/io/github/chabelabela/worldengine/ship
git commit -m "M2b: the block density table, from datapacks"
```

---

### Task 4: Shapes and the saved registry

- **`BlockShapes`** turns a block's collision shape into what M2a's core takes:
  - a full cube;
  - nothing;
  - or its boxes, clamped to −1..2;
  - a shape with more than 16 boxes becomes its bounding box.

  Terrain sections are built the same way.
- **`ShipRecord`:** one ship. Its frame is its plot's: ship block (x, y, z) is plot block `anchor + (x, y, z)`, and its motion places the anchor's corner in the world.
- **`Ships`:** the level's saved registry, with the next free id and plot. GameTests make registries of their own, from far-off plots.

**Files:**
- Create: `mod/src/main/java/…/ship/BlockShapes.java`, `mod/src/main/java/…/ship/ShipRecord.java`, `mod/src/main/java/…/ship/Ships.java`

- [ ] **Step 1: Shapes.** `BlockShapes.java`:

```java
package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.nativebridge.ShipBlocks;
import io.github.chabelabela.worldengine.nativebridge.TerrainSection;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Blocks' collision shapes, as the physics core takes them: a full cube, boxes, or nothing. */
public final class BlockShapes {
    private BlockShapes() {
    }

    /**
     * The boxes of a block that collides but isn't a full cube, in its own frame, clamped to the -1..2 the core
     * accepts; empty if it doesn't collide; null if it is a full cube. Shapes of more boxes than a block may have
     * become their bounding box.
     */
    static List<AABB> boxes(BlockGetter level, BlockPos pos, BlockState state) {
        VoxelShape shape = state.getCollisionShape(level, pos);
        if (shape.isEmpty()) {
            return List.of();
        }
        if (Block.isShapeFullBlock(shape)) {
            return null;
        }
        List<AABB> raw = shape.toAabbs();
        if (raw.size() > ShipBlocks.MAX_BOXES_PER_BLOCK) {
            raw = List.of(shape.bounds());
        }
        List<AABB> boxes = new ArrayList<>(raw.size());
        for (AABB b : raw) {
            AABB c = new AABB(clamp(b.minX), clamp(b.minY), clamp(b.minZ), clamp(b.maxX), clamp(b.maxY), clamp(b.maxZ));
            if (c.minX < c.maxX && c.minY < c.maxY && c.minZ < c.maxZ) {
                boxes.add(c);
            }
        }
        return boxes;
    }

    /** True if {@code state} at {@code pos} has something to collide with. */
    public static boolean collides(BlockGetter level, BlockPos pos, BlockState state) {
        List<AABB> boxes = boxes(level, pos, state);
        return boxes == null || !boxes.isEmpty();
    }

    private static double clamp(double v) {
        return Math.max(-1, Math.min(2, v));
    }

    /**
     * Adds the block {@code state} at {@code pos} to {@code blocks} as ship block ({@code x}, {@code y}, {@code z}),
     * with its mass. Returns true if it collides.
     */
    public static boolean addToShip(ShipBlocks blocks, int x, int y, int z, BlockGetter level, BlockPos pos,
            BlockState state) {
        List<AABB> boxes = boxes(level, pos, state);
        if (boxes == null) {
            blocks.full(x, y, z, BlockMasses.mass(state, 1));
            return true;
        }
        if (boxes.isEmpty()) {
            blocks.empty(x, y, z, BlockMasses.mass(state, 0));
            return false;
        }
        double[] minMax = new double[6 * boxes.size()];
        double volume = 0;
        for (int i = 0; i < boxes.size(); i++) {
            AABB b = boxes.get(i);
            System.arraycopy(new double[] {b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ}, 0, minMax, 6 * i, 6);
            volume += b.getXsize() * b.getYsize() * b.getZsize();
        }
        blocks.boxes(x, y, z, BlockMasses.mass(state, volume), minMax);
        return true;
    }

    /** The terrain section whose blocks are {@code section}'s, the block at its (0, 0, 0) being at {@code origin}. */
    public static TerrainSection section(LevelChunkSection section, BlockGetter level, BlockPos origin) {
        TerrainSection terrain = new TerrainSection();
        if (section.hasOnlyAir()) {
            return terrain;
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    BlockState state = section.getBlockState(x, y, z);
                    if (state.isAir()) {
                        continue;
                    }
                    pos.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z);
                    List<AABB> boxes = boxes(level, pos, state);
                    if (boxes == null) {
                        terrain.full(x, y, z);
                    } else {
                        for (AABB b : boxes) {
                            terrain.box(x + b.minX, y + b.minY, z + b.minZ, x + b.maxX, y + b.maxY, z + b.maxZ);
                        }
                    }
                }
            }
        }
        return terrain;
    }
}
```

- [ ] **Step 2: A ship.** `ShipRecord.java`:

```java
package io.github.chabelabela.worldengine.ship;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.chabelabela.worldengine.nativebridge.ShipMass;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import java.util.List;
import net.minecraft.core.BlockPos;

/**
 * One ship as the server keeps it: its id, its {@link Shipyard} plot, the box its blocks fill around the plot's
 * anchor, and how it moves.
 *
 * <p>The ship's frame is its plot's: block (x, y, z) of the ship is the plot block {@code anchor + (x, y, z)}, and the
 * motion places the anchor block's corner in the world. The motion is updated by the server thread from the physics
 * thread's snapshots; the mass is set by the physics thread when the ship is added.
 */
public final class ShipRecord {
    public static final Codec<ShipRecord> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("id").forGetter(ShipRecord::id),
            Codec.INT.fieldOf("plot").forGetter(ShipRecord::plot),
            Codec.INT.fieldOf("anchor_y").forGetter(ShipRecord::anchorY),
            Codec.INT.listOf(3, 3).fieldOf("min").forGetter(s -> List.of(s.min[0], s.min[1], s.min[2])),
            Codec.INT.listOf(3, 3).fieldOf("max").forGetter(s -> List.of(s.max[0], s.max[1], s.max[2])),
            Codec.INT.fieldOf("blocks").forGetter(ShipRecord::blockCount),
            Codec.DOUBLE.listOf(13, 13).fieldOf("motion").forGetter(s -> motionList(s.motion)))
            .apply(i, (id, plot, anchorY, min, max, blocks, motion) -> new ShipRecord(id, plot, anchorY,
                    new int[] {min.get(0), min.get(1), min.get(2)}, new int[] {max.get(0), max.get(1), max.get(2)},
                    blocks, motionOf(motion))));

    private final int id;
    private final int plot;
    private final int anchorY;
    private final int[] min;
    private final int[] max;
    private final int blockCount;
    private volatile ShipMotion motion;
    private volatile ShipMass mass;

    ShipRecord(int id, int plot, int anchorY, int[] min, int[] max, int blockCount, ShipMotion motion) {
        this.id = id;
        this.plot = plot;
        this.anchorY = anchorY;
        this.min = min.clone();
        this.max = max.clone();
        this.blockCount = blockCount;
        this.motion = motion;
    }

    public int id() {
        return id;
    }

    public int plot() {
        return plot;
    }

    public int anchorY() {
        return anchorY;
    }

    /** The plot block that is the ship's (0, 0, 0). */
    public BlockPos anchor() {
        return new BlockPos(Shipyard.anchorX(plot), anchorY, Shipyard.anchorZ(plot));
    }

    /** The lowest corner of the ship's blocks' box, in the ship's frame. */
    public int[] min() {
        return min.clone();
    }

    /** The highest corner of the ship's blocks' box, in the ship's frame (inclusive). */
    public int[] max() {
        return max.clone();
    }

    public int blockCount() {
        return blockCount;
    }

    public ShipMotion motion() {
        return motion;
    }

    void setMotion(ShipMotion motion) {
        this.motion = motion;
    }

    /** The ship's mass properties, or null until the physics thread has added it. */
    public ShipMass mass() {
        return mass;
    }

    void setMass(ShipMass mass) {
        this.mass = mass;
    }

    private static List<Double> motionList(ShipMotion m) {
        return List.of(m.x(), m.y(), m.z(), m.qx(), m.qy(), m.qz(), m.qw(), m.vx(), m.vy(), m.vz(), m.wx(), m.wy(),
                m.wz());
    }

    private static ShipMotion motionOf(List<Double> v) {
        return new ShipMotion(v.get(0), v.get(1), v.get(2), v.get(3), v.get(4), v.get(5), v.get(6), v.get(7), v.get(8),
                v.get(9), v.get(10), v.get(11), v.get(12));
    }
}
```

- [ ] **Step 3: The registry.** `Ships.java`:

```java
package io.github.chabelabela.worldengine.ship;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/** Saved with the universe level: its ships, and the next free ship id and plot. */
public final class Ships extends SavedData {
    public static final Codec<Ships> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("next_id").forGetter(s -> s.nextId),
            Codec.INT.fieldOf("next_plot").forGetter(s -> s.nextPlot),
            ShipRecord.CODEC.listOf().fieldOf("ships").forGetter(s -> List.copyOf(s.ships.values())))
            .apply(i, Ships::new));
    public static final SavedDataType<Ships> TYPE = new SavedDataType<>(WorldEngineMod.id("ships"), Ships::new, CODEC,
            null);

    private int nextId;
    private int nextPlot;
    private final Map<Integer, ShipRecord> ships = new TreeMap<>();

    public Ships() {
        this(1, 0, List.of());
    }

    private Ships(int nextId, int nextPlot, List<ShipRecord> ships) {
        this.nextId = nextId;
        this.nextPlot = nextPlot;
        ships.forEach(s -> this.ships.put(s.id(), s));
    }

    /** An empty registry whose plots start at {@code firstPlot}, kept apart from a level's own: for GameTests. */
    public static Ships startingAt(int firstPlot) {
        return new Ships(1, firstPlot, List.of());
    }

    /** Registers a new ship with the next id and plot. */
    ShipRecord create(int anchorY, int[] min, int[] max, int blockCount, ShipMotion motion) {
        ShipRecord ship = new ShipRecord(nextId++, nextPlot++, anchorY, min, max, blockCount, motion);
        ships.put(ship.id(), ship);
        setDirty();
        return ship;
    }

    /** Ship {@code id}, or null. */
    public ShipRecord get(int id) {
        return ships.get(id);
    }

    /** Forgets ship {@code id}; returns it, or null if there was none. */
    ShipRecord remove(int id) {
        ShipRecord removed = ships.remove(id);
        if (removed != null) {
            setDirty();
        }
        return removed;
    }

    /** Every ship, by id. */
    public Collection<ShipRecord> all() {
        return List.copyOf(ships.values());
    }
}
```

- [ ] **Step 4: Compile.** Run: `cd mod && ./gradlew compileJava`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 5: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine/ship
git commit -m "M2b: collision shapes for the core, and the saved ship registry"
```

---

### Task 5: Assembly and the ship host

**Assembly** (`ShipAssembly`):
- **Checks:** the structure must:
  - have no more than 32,768 blocks;
  - lie entirely in loaded chunks;
  - fit a plot;
  - have something to collide with.
- **Moving:** its blocks are copied into a new plot, block entities with their data, with no neighbour or shape updates. Then the originals become air without drops, spilled contents or updates.
- **Adding:** the host adds the ship to the physics world where it stood, unrotated, with the core's corner as its origin.

**The host** (`ShipHost`), every server tick:
1. It takes the ships' motion from the last physics snapshot, and marks the registry dirty if any moved.
2. For each ship, it works out the terrain sections around the ship's box. The box is turned by the ship's rotation and grown by 2 blocks plus two ticks of travel.
   - It feeds new sections from loaded chunks.
   - It keeps a ship ticket on their chunks, so they stay loaded, and loads the ones that aren't.
3. It resends sections where a block changed (the mixin reports changes).
4. It drops sections no ship has needed for 100 ticks.
5. Every 20 ticks, it sets each ship's gravity: the planet's below a face or band, none in empty space.
6. It queues the next physics tick.

The physics thread stops for good on any refused command (M2a). So the host:
- never sends an invalid ship;
- forgets a saved ship whose plot has nothing left to collide with;
- removes a ship only once;
- and logs once, then stops ticking, if physics fails.

**Files:**
- Create: `mod/src/main/java/…/ship/ShipAssembly.java`, `mod/src/main/java/…/ship/ShipHost.java`, `mod/src/main/resources/data/worldengine/tags/block/not_ship.json`
- Modify: `mod/src/main/java/…/mixin/ServerLevelMixin.java`, `mod/src/main/java/…/WorldEngineMod.java`

- [ ] **Step 1: The ground a ship leaves behind.** `mod/src/main/resources/data/worldengine/tags/block/not_ship.json` (barriers and structure voids too: GameTests close each test area in a shell of them):

```json
{
  "values": [
    "#minecraft:base_stone_overworld",
    "#minecraft:dirt",
    "#minecraft:sand",
    "minecraft:grass_block",
    "minecraft:podzol",
    "minecraft:mycelium",
    "minecraft:dirt_path",
    "minecraft:farmland",
    "minecraft:mud",
    "minecraft:clay",
    "minecraft:gravel",
    "minecraft:snow",
    "minecraft:snow_block",
    "minecraft:ice",
    "minecraft:packed_ice",
    "minecraft:blue_ice",
    "minecraft:bedrock",
    "minecraft:barrier",
    "minecraft:structure_void",
    "minecraft:short_grass",
    "minecraft:tall_grass",
    "minecraft:fern",
    "minecraft:large_fern",
    "minecraft:seagrass",
    "minecraft:tall_seagrass",
    "minecraft:kelp",
    "minecraft:kelp_plant"
  ]
}
```

- [ ] **Step 2: Assembly.** `ShipAssembly.java`:

```java
package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.nativebridge.ShipBlocks;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;

/**
 * Turns a structure into a ship: everything joined to a block through shared faces, except air, fluids and the
 * ground it stands on ({@link #NOT_SHIP}), moves into a new {@link Shipyard} plot, and the {@link ShipHost} adds it
 * to the physics world where it stood.
 */
public final class ShipAssembly {
    /** Blocks never taken into a ship: the natural ground a structure is built on. */
    public static final TagKey<Block> NOT_SHIP = TagKey.create(Registries.BLOCK, WorldEngineMod.id("not_ship"));
    /** Copies keep their state as it is: no neighbour or shape updates. */
    static final int PLACE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    /** Originals go without drops, spilled contents or neighbour updates. */
    static final int REMOVE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS
            | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS;

    /** A new ship, or why there is none. */
    public record Result(ShipRecord ship, String error) {
        public boolean ok() {
            return ship != null;
        }
    }

    private ShipAssembly() {
    }

    /** True if {@code state} may be part of a ship. */
    public static boolean isShipBlock(BlockState state) {
        return !state.isAir() && !state.is(NOT_SHIP) && !(state.getBlock() instanceof LiquidBlock);
    }

    /** Assembles the structure that {@code start} is part of; its corner becomes the ship's origin. */
    public static Result assemble(ShipHost host, BlockPos start) {
        ServerLevel level = host.level();
        boolean[] unloaded = {false};
        FloodFill.Result found = FloodFill.fill(start.getX(), start.getY(), start.getZ(), (x, y, z) -> {
            BlockPos pos = new BlockPos(x, y, z);
            if (!level.isLoaded(pos)) {
                unloaded[0] = true;
                return false;
            }
            return Shipyard.plotAt(x, z) < 0 && isShipBlock(level.getBlockState(pos));
        }, ShipBlocks.MAX_BLOCKS);
        if (found.blocks().isEmpty()) {
            return failure("There is nothing to assemble at " + start.toShortString());
        }
        if (found.tooMany()) {
            return failure(String.format(Locale.ROOT, "More than %,d blocks are joined to it: is it touching the "
                    + "ground or a building?", ShipBlocks.MAX_BLOCKS));
        }
        if (unloaded[0]) {
            return failure("The structure reaches into chunks that aren't loaded");
        }
        int[] min = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] max = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        List<BlockPos> sources = new ArrayList<>(found.blocks().size());
        for (FloodFill.Pos p : found.blocks()) {
            int[] d = {p.x() - start.getX(), p.y() - start.getY(), p.z() - start.getZ()};
            for (int i = 0; i < 3; i++) {
                min[i] = Math.min(min[i], d[i]);
                max[i] = Math.max(max[i], d[i]);
            }
            sources.add(new BlockPos(p.x(), p.y(), p.z()));
        }
        if (!Shipyard.fits(min[0], min[2]) || !Shipyard.fits(max[0], max[2])) {
            return failure(String.format(Locale.ROOT, "It is wider than a ship's %d-block plot", Shipyard.PLOT_SIZE));
        }
        if (sources.stream().noneMatch(pos -> BlockShapes.collides(level, pos, level.getBlockState(pos)))) {
            return failure("None of its blocks has anything to collide with");
        }
        ShipRecord ship = host.ships().create(start.getY(), min, max, sources.size(),
                ShipMotion.at(start.getX(), start.getY(), start.getZ()));
        BlockPos anchor = ship.anchor();
        HolderLookup.Provider registries = level.registryAccess();
        for (BlockPos source : sources) {
            BlockState state = level.getBlockState(source);
            BlockEntity entity = level.getBlockEntity(source);
            CompoundTag data = entity == null ? null : entity.saveWithFullMetadata(registries);
            BlockPos target = anchor.offset(source.getX() - start.getX(), source.getY() - start.getY(),
                    source.getZ() - start.getZ());
            level.setBlock(target, state, PLACE_FLAGS);
            BlockEntity copy = data == null ? null : level.getBlockEntity(target);
            if (copy != null) {
                copy.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, data));
                copy.setChanged();
            }
        }
        for (BlockPos source : sources) {
            level.setBlock(source, Blocks.AIR.defaultBlockState(), REMOVE_FLAGS);
        }
        host.add(ship);
        return new Result(ship, null);
    }

    private static Result failure(String why) {
        return new Result(null, why);
    }
}
```

- [ ] **Step 3: The host.** `ShipHost.java`:

```java
package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.level.UniverseChunkGenerator;
import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.ShipBlocks;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.ShipState;
import io.github.chabelabela.worldengine.nativebridge.TerrainSection;
import io.github.chabelabela.worldengine.physics.PhysicsThread;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.planet.SeamBand;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Runs the ships of one level. It owns their physics world, on its own {@link PhysicsThread}, and every server tick:
 * <ul>
 *   <li>takes the ships' latest motion from the physics thread into {@link Ships}, which is saved with the level;
 *   <li>gives the physics world the terrain around each ship, 16x16x16 section by section, sends a section again when
 *       a block in it changes, and drops it once no ship has needed it for {@link #FORGET_TICKS} ticks; chunks a
 *       ship needs are kept loaded;
 *   <li>sets each ship's gravity from the planet below it ({@link PlanetSpec#gravityAt}), none in empty space;
 *   <li>and queues the next three physics steps.
 * </ul>
 *
 * <p>The universe level has one host while the server runs (with the native core). GameTests make their own with
 * {@link #forTest}. Server thread only.
 */
public final class ShipHost implements AutoCloseable {
    /** Blocks around a ship's box whose terrain the physics world gets, besides two ticks of its travel. */
    public static final int MARGIN = 2;
    /** Ticks a terrain section stays in the physics world after no ship needs it any more. */
    public static final int FORGET_TICKS = 100;
    /** Gravity is checked this often. */
    public static final int GRAVITY_TICKS = 20;
    /** The chunks a ship needs stay loaded this long after it last needed them. */
    static final long TICKET_TICKS = 40;
    /** GameTest hosts' gravity everywhere: their level puts tests far from every planet. */
    public static final double TEST_GRAVITY = 9.81;

    /** Gravity in m/s² at a point of the level. */
    @FunctionalInterface
    public interface Gravity {
        double at(double x, double y, double z);
    }

    private static TicketType shipTicket;
    private static final List<ShipHost> LIVE = new CopyOnWriteArrayList<>();
    private static ShipHost universe;

    private final ServerLevel level;
    private final PhysicsThread physics;
    private final Ships ships;
    private final Gravity gravity;
    private final Map<Long, Long> fed = new HashMap<>(); // section → tick it was last needed
    private final Set<Long> dirty = new HashSet<>();
    private final Map<Integer, Double> lastGravity = new HashMap<>();
    private long ticks;
    private boolean stopped;

    private ShipHost(ServerLevel level, PhysicsThread physics, Ships ships, Gravity gravity) {
        this.level = level;
        this.physics = physics;
        this.ships = ships;
        this.gravity = gravity;
        LIVE.add(this);
    }

    /** Registers the ticket type and the server hooks. Call once, from the mod initializer, with the loaded core. */
    public static void register(NativeCore core) {
        shipTicket = Registry.register(BuiltInRegistries.TICKET_TYPE, WorldEngineMod.id("ship"),
                new TicketType(TICKET_TICKS, TicketType.FLAG_LOADING));
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ServerLevel overworld = server.overworld();
            if (overworld.getChunkSource().getGenerator() instanceof UniverseChunkGenerator) {
                universe = new ShipHost(overworld, PhysicsThread.start(core),
                        overworld.getDataStorage().computeIfAbsent(Ships.TYPE), ShipHost::gravityAt);
                universe.loadAll();
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (universe != null) {
                universe.tick();
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (universe != null) {
                universe.close();
                universe = null;
            }
        });
    }

    /** The host of {@code level}'s ships, or null where there are none: outside a World Engine universe. */
    public static ShipHost of(ServerLevel level) {
        ShipHost host = universe;
        return host != null && host.level == level ? host : null;
    }

    /**
     * For GameTests: a host for {@code level} with ships of its own, in plots from {@code firstPlot} on, its physics on
     * the calling thread, and {@link #TEST_GRAVITY} everywhere. The test calls {@link #tick()} and {@link #close()}.
     */
    public static ShipHost forTest(ServerLevel level, int firstPlot) {
        return new ShipHost(level, PhysicsThread.inline(WorldEngineMod.core()), Ships.startingAt(firstPlot),
                (x, y, z) -> TEST_GRAVITY);
    }

    /**
     * For GameTests: a host for {@code level} that takes over {@code ships}, as a starting server does with its saved
     * ships, with its physics on the calling thread.
     */
    public static ShipHost reloadForTest(ServerLevel level, Ships ships) {
        ShipHost host = new ShipHost(level, PhysicsThread.inline(WorldEngineMod.core()), ships,
                (x, y, z) -> TEST_GRAVITY);
        host.loadAll();
        return host;
    }

    /** Every block change sent to clients passes through here: sections the physics world has are sent again. */
    public static void onBlockUpdated(ServerLevel level, BlockPos pos) {
        for (ShipHost host : LIVE) {
            if (host.level == level) {
                long key = SectionPos.asLong(pos);
                if (host.fed.containsKey(key)) {
                    host.dirty.add(key);
                }
            }
        }
    }

    public ServerLevel level() {
        return level;
    }

    public Ships ships() {
        return ships;
    }

    /** Ship {@code id}'s state after the last physics tick, or null. */
    public ShipState latest(int id) {
        return physics.latest().ship(id);
    }

    /** What stopped the physics world, or null while it runs. */
    public Throwable failure() {
        return physics.failure();
    }

    /** The number of terrain sections the physics world has. */
    public int sectionCount() {
        return fed.size();
    }

    /** Adds every saved ship to the physics world, from its plot. */
    void loadAll() {
        for (ShipRecord ship : ships.all()) {
            add(ship);
        }
    }

    /** Adds {@code ship}, already in {@link #ships()}, to the physics world, built from its plot's blocks. */
    void add(ShipRecord ship) {
        int id = ship.id();
        ShipBlocks blocks = new ShipBlocks();
        if (!readPlot(ship, blocks)) {
            WorldEngineMod.LOGGER.error("Ship {}'s plot {} has nothing to collide with; forgetting the ship", id,
                    ship.plot());
            ships.remove(id);
            return;
        }
        ShipMotion motion = ship.motion();
        double g = gravity.at(motion.x(), motion.y(), motion.z());
        lastGravity.put(id, g);
        physics.submit(world -> {
            world.addShip(id, motion, blocks);
            world.setShipGravity(id, g);
            ship.setMass(world.shipMass(id));
        });
    }

    /** Adds the blocks of {@code ship}'s plot to {@code blocks}, in the ship's frame; true if any collides. */
    private boolean readPlot(ShipRecord ship, ShipBlocks blocks) {
        BlockPos anchor = ship.anchor();
        int[] min = ship.min();
        int[] max = ship.max();
        boolean collides = false;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int dy = min[1]; dy <= max[1]; dy++) {
            for (int dz = min[2]; dz <= max[2]; dz++) {
                for (int dx = min[0]; dx <= max[0]; dx++) {
                    pos.set(anchor.getX() + dx, anchor.getY() + dy, anchor.getZ() + dz);
                    BlockState state = level.getBlockState(pos);
                    if (!state.isAir()) {
                        collides |= BlockShapes.addToShip(blocks, dx, dy, dz, level, pos, state);
                    }
                }
            }
        }
        return collides;
    }

    /** Removes ship {@code id} and clears its plot; false if there is no such ship. */
    public boolean remove(int id) {
        ShipRecord ship = ships.remove(id);
        if (ship == null) {
            return false;
        }
        BlockPos anchor = ship.anchor();
        int[] min = ship.min();
        int[] max = ship.max();
        for (BlockPos pos : BlockPos.betweenClosed(anchor.offset(min[0], min[1], min[2]),
                anchor.offset(max[0], max[1], max[2]))) {
            if (!level.getBlockState(pos).isAir()) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), ShipAssembly.REMOVE_FLAGS);
            }
        }
        lastGravity.remove(id);
        physics.submit(world -> world.removeShip(id));
        return true;
    }

    /** Gives ship {@code id} this velocity (m/s), where it is; false if there is no such ship. */
    public boolean setVelocity(int id, double vx, double vy, double vz) {
        ShipRecord ship = ships.get(id);
        if (ship == null) {
            return false;
        }
        ShipMotion m = ship.motion();
        ShipMotion moved = new ShipMotion(m.x(), m.y(), m.z(), m.qx(), m.qy(), m.qz(), m.qw(), vx, vy, vz, m.wx(),
                m.wy(), m.wz());
        ship.setMotion(moved);
        physics.submit(world -> world.setShipMotion(id, moved));
        return true;
    }

    /** One server tick; see the class documentation. */
    public void tick() {
        if (stopped) {
            return;
        }
        Throwable failure = physics.failure();
        if (failure != null) {
            stopped = true;
            WorldEngineMod.LOGGER.error("World Engine's physics stopped; ships stay where they are until the server "
                    + "restarts", failure);
            return;
        }
        ticks++;
        boolean moved = false;
        for (ShipState state : physics.latest().ships()) {
            ShipRecord ship = ships.get(state.id());
            if (ship != null && !state.motion().equals(ship.motion())) {
                ship.setMotion(state.motion());
                moved = true;
            }
        }
        if (moved) {
            ships.setDirty();
        }
        Set<Long> chunks = new HashSet<>();
        for (ShipRecord ship : ships.all()) {
            needTerrainAround(ship, chunks);
            if (ticks % GRAVITY_TICKS == 0) {
                updateGravity(ship);
            }
        }
        for (long key : dirty) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(SectionPos.x(key), SectionPos.z(key));
            if (chunk != null && fed.containsKey(key)) {
                feed(key, chunk);
            }
        }
        dirty.clear();
        fed.entrySet().removeIf(entry -> {
            if (ticks - entry.getValue() <= FORGET_TICKS) {
                return false;
            }
            long key = entry.getKey();
            physics.submit(world -> world.clearSection(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key)));
            return true;
        });
        physics.tick();
    }

    /** Marks the sections around {@code ship} needed, feeds the new ones, and keeps their chunks loaded. */
    private void needTerrainAround(ShipRecord ship, Set<Long> chunks) {
        double[] box = worldBox(ship);
        int minSectionY = level.getMinSectionY();
        int maxSectionY = level.getMaxSectionY();
        int sy0 = Math.max(SectionPos.blockToSectionCoord(box[1]), minSectionY);
        int sy1 = Math.min(SectionPos.blockToSectionCoord(box[4]), maxSectionY);
        for (int sx = SectionPos.blockToSectionCoord(box[0]); sx <= SectionPos.blockToSectionCoord(box[3]); sx++) {
            for (int sz = SectionPos.blockToSectionCoord(box[2]); sz <= SectionPos.blockToSectionCoord(box[5]); sz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(sx, sz);
                long chunkKey = ((long) sx << 32) | (sz & 0xFFFFFFFFL);
                if (chunks.add(chunkKey) && (chunk == null || ticks % (TICKET_TICKS / 2) == 0)) {
                    level.getChunkSource().addTicketWithRadius(shipTicket, new ChunkPos(sx, sz), 0);
                }
                if (chunk == null) {
                    continue; // fed once it has loaded
                }
                for (int sy = sy0; sy <= sy1; sy++) {
                    long key = SectionPos.asLong(sx, sy, sz);
                    if (fed.put(key, ticks) == null) {
                        feed(key, chunk);
                    }
                }
            }
        }
    }

    private void feed(long key, LevelChunk chunk) {
        int sx = SectionPos.x(key);
        int sy = SectionPos.y(key);
        int sz = SectionPos.z(key);
        TerrainSection terrain = BlockShapes.section(chunk.getSection(level.getSectionIndexFromSectionY(sy)), level,
                new BlockPos(SectionPos.sectionToBlockCoord(sx), SectionPos.sectionToBlockCoord(sy),
                        SectionPos.sectionToBlockCoord(sz)));
        physics.submit(world -> world.setSection(sx, sy, sz, terrain));
    }

    /**
     * The world box (min x, y, z, max x, y, z) that {@code ship}'s blocks fill, grown by {@link #MARGIN} blocks and
     * two ticks of its travel.
     */
    private static double[] worldBox(ShipRecord ship) {
        ShipMotion m = ship.motion();
        int[] min = ship.min();
        int[] max = ship.max();
        double[] box = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE,
            -Double.MAX_VALUE};
        for (int corner = 0; corner < 8; corner++) {
            double[] local = {(corner & 1) == 0 ? min[0] : max[0] + 1, (corner & 2) == 0 ? min[1] : max[1] + 1,
                (corner & 4) == 0 ? min[2] : max[2] + 1};
            double[] world = rotate(m, local);
            for (int i = 0; i < 3; i++) {
                double v = world[i] + (i == 0 ? m.x() : i == 1 ? m.y() : m.z());
                box[i] = Math.min(box[i], v);
                box[i + 3] = Math.max(box[i + 3], v);
            }
        }
        double grow = MARGIN + 0.1 * Math.sqrt(m.vx() * m.vx() + m.vy() * m.vy() + m.vz() * m.vz());
        for (int i = 0; i < 3; i++) {
            box[i] -= grow;
            box[i + 3] += grow;
        }
        return box;
    }

    /** {@code v} turned by the motion's rotation. */
    static double[] rotate(ShipMotion m, double[] v) {
        double qx = m.qx();
        double qy = m.qy();
        double qz = m.qz();
        double qw = m.qw();
        // t = 2 (q × v); v' = v + w t + q × t
        double tx = 2 * (qy * v[2] - qz * v[1]);
        double ty = 2 * (qz * v[0] - qx * v[2]);
        double tz = 2 * (qx * v[1] - qy * v[0]);
        return new double[] {
            v[0] + qw * tx + (qy * tz - qz * ty),
            v[1] + qw * ty + (qz * tx - qx * tz),
            v[2] + qw * tz + (qx * ty - qy * tx),
        };
    }

    private void updateGravity(ShipRecord ship) {
        ShipMotion m = ship.motion();
        double g = gravity.at(m.x(), m.y(), m.z());
        Double last = lastGravity.get(ship.id());
        if (last == null || Math.abs(last - g) > 1e-6) {
            lastGravity.put(ship.id(), g);
            int id = ship.id();
            physics.submit(world -> world.setShipGravity(id, g));
        }
    }

    /**
     * Gravity in m/s² at (x, y, z) in the universe level: the planet's below a face or an overlap band, nothing in
     * empty space.
     */
    public static double gravityAt(double x, double y, double z) {
        int bx = Mth.floor(x);
        int bz = Mth.floor(z);
        PlanetHit hit = Planets.at(bx, bz);
        PlanetSpec planet = hit != null ? hit.planet() : null;
        if (planet == null) {
            SeamBand band = PlanetTerrain.bands().at(bx, bz);
            planet = band == null ? null : band.planet();
        }
        return planet == null ? 0 : planet.gravityAt(y - LevelShape.SEA_LEVEL);
    }

    /** Stops the physics thread, after the work it has queued. The ships keep their last motion. */
    @Override
    public void close() {
        stopped = true;
        LIVE.remove(this);
        try {
            physics.close();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
```

- [ ] **Step 4: Block changes reach the hosts.** In `ServerLevelMixin.java`:
  - add `import io.github.chabelabela.worldengine.ship.ShipHost;` after the `SeamMirror` import;
  - in the class Javadoc, change "are mirrored to the other side from here (M1e-2). The M1b spike used the same hook for ship edits." to "are mirrored to the other side from here (M1e-2), and ship hosts hear which terrain changed (M2b). The M1b spike used the same hook for ship edits." Rewrap the lines as they come.

  The Javadoc and the method then read:

```java
/**
 * Every block change vanilla sends to clients passes through {@code ServerLevel.sendBlockUpdated}; edits in an
 * overlap band or the face strip it copies are mirrored to the other side from here (M1e-2), and ship hosts hear which
 * terrain changed (M2b). The M1b spike used the same hook for ship edits.
 */
@Mixin(ServerLevel.class)
abstract class ServerLevelMixin {
    @Inject(method = "sendBlockUpdated", at = @At("HEAD"))
    private void worldengine$mirrorSeamEdits(BlockPos pos, BlockState old, BlockState current, int flags,
            CallbackInfo ci) {
        SeamMirror.onBlockUpdated((ServerLevel) (Object) this, pos, current);
        ShipHost.onBlockUpdated((ServerLevel) (Object) this, pos);
    }
}
```

- [ ] **Step 5: Start the host.** In `WorldEngineMod`:
  - add `import io.github.chabelabela.worldengine.ship.ShipHost;` after the `BlockMasses` import;
  - add `ShipHost.register(loaded);` right after `SeamCrossingHandler.register();`.

- [ ] **Step 6: Compile.** Run: `cd mod && ./gradlew compileJava`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 7: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine mod/src/main/resources/data/worldengine/tags
git commit -m "M2b: assembly into the shipyard, and the host that runs ships"
```

---

### Task 6: The Ship Core

It looks like a lodestone (its textures; no new art). The block and its item are registered even without the native core, so a world with Ship Cores still loads. Using one there says why nothing happens.

**Files:**
- Create: `mod/src/main/java/…/content/ShipCoreBlock.java`, `mod/src/main/java/…/content/WorldEngineBlocks.java`, `mod/src/main/resources/assets/worldengine/blockstates/ship_core.json`, `mod/src/main/resources/assets/worldengine/models/block/ship_core.json`, `mod/src/main/resources/assets/worldengine/items/ship_core.json`, `mod/src/main/resources/data/worldengine/loot_table/blocks/ship_core.json`
- Modify: `mod/src/main/resources/assets/worldengine/lang/en_us.json`, `mod/src/main/java/…/WorldEngineMod.java`

- [ ] **Step 1: The block.** `mod/src/main/java/io/github/chabelabela/worldengine/content/ShipCoreBlock.java`:

```java
package io.github.chabelabela.worldengine.content;

import io.github.chabelabela.worldengine.ship.ShipAssembly;
import io.github.chabelabela.worldengine.ship.ShipHost;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/** Using a Ship Core with an empty hand turns the structure it is part of into a ship ({@link ShipAssembly}). */
public final class ShipCoreBlock extends Block {
    public ShipCoreBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
            BlockHitResult hit) {
        if (!(level instanceof ServerLevel server)) {
            return InteractionResult.SUCCESS;
        }
        ShipHost host = ShipHost.of(server);
        if (host == null) {
            tell(player, "Ships need a World Engine world, with its native core loaded");
            return InteractionResult.FAIL;
        }
        ShipAssembly.Result result = ShipAssembly.assemble(host, pos);
        tell(player, result.ok()
                ? String.format(Locale.ROOT, "Ship %d assembled: %,d blocks", result.ship().id(),
                        result.ship().blockCount())
                : result.error());
        return result.ok() ? InteractionResult.SUCCESS_SERVER : InteractionResult.FAIL;
    }

    private static void tell(Player player, String text) {
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.sendSystemMessage(Component.literal(text));
        }
    }
}
```

- [ ] **Step 2: Registration.** `WorldEngineBlocks.java`:

```java
package io.github.chabelabela.worldengine.content;

import io.github.chabelabela.worldengine.WorldEngineMod;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/** World Engine's blocks and their items. */
public final class WorldEngineBlocks {
    public static final ResourceKey<Block> SHIP_CORE_KEY = ResourceKey.create(Registries.BLOCK,
            WorldEngineMod.id("ship_core"));
    private static Block shipCore;

    private WorldEngineBlocks() {
    }

    /** The Ship Core block; null before {@link #register()}. */
    public static Block shipCore() {
        return shipCore;
    }

    /**
     * Registers the blocks and their items, and puts the items in the creative Functional Blocks tab. Call once, from
     * the mod initializer.
     */
    public static void register() {
        shipCore = Registry.register(BuiltInRegistries.BLOCK, SHIP_CORE_KEY, new ShipCoreBlock(
                BlockBehaviour.Properties.of().setId(SHIP_CORE_KEY).mapColor(MapColor.METAL).strength(3.5F, 6.0F)
                        .sound(SoundType.LODESTONE)));
        ResourceKey<Item> item = ResourceKey.create(Registries.ITEM, WorldEngineMod.id("ship_core"));
        Registry.register(BuiltInRegistries.ITEM, item, new BlockItem(shipCore,
                new Item.Properties().setId(item).useBlockDescriptionPrefix()));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS)
                .register(output -> output.accept(shipCore));
    }
}
```

- [ ] **Step 3: Resources.** `assets/worldengine/blockstates/ship_core.json`:

```json
{
  "variants": {
    "": {
      "model": "worldengine:block/ship_core"
    }
  }
}
```

`assets/worldengine/models/block/ship_core.json`:

```json
{
  "parent": "minecraft:block/cube_column",
  "textures": {
    "end": "minecraft:block/lodestone_top",
    "side": "minecraft:block/lodestone_side"
  }
}
```

`assets/worldengine/items/ship_core.json`:

```json
{
  "model": {
    "type": "minecraft:model",
    "model": "worldengine:block/ship_core"
  }
}
```

`data/worldengine/loot_table/blocks/ship_core.json`:

```json
{
  "type": "minecraft:block",
  "pools": [
    {
      "condition": {
        "type": "minecraft:survives_explosion"
      },
      "entries": [
        {
          "type": "minecraft:item",
          "name": "worldengine:ship_core"
        }
      ],
      "rolls": 1
    }
  ],
  "random_sequence": "worldengine:blocks/ship_core"
}
```

and in `assets/worldengine/lang/en_us.json`, after the `"biome.worldengine.void"` line (which gets a comma), add `"block.worldengine.ship_core": "Ship Core"`.

- [ ] **Step 4: Register them.** In `WorldEngineMod`, add `import io.github.chabelabela.worldengine.content.WorldEngineBlocks;` before the `SeamCrossingHandler` import, and register the blocks before the table:

```java
        Registry.register(BuiltInRegistries.BIOME_SOURCE, id("universe"), UniverseBiomeSource.CODEC);
        // Blocks too, so a world with Ship Cores loads even without the core.
        WorldEngineBlocks.register();
        BlockMasses.register();
```

- [ ] **Step 5: Compile.** Run: `cd mod && ./gradlew compileJava`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 6: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine mod/src/main/resources
git commit -m "M2b: the Ship Core block, which assembles a ship"
```

---

### Task 7: `/worldengine ship`

All on the universe level's host, game masters only like the other `/worldengine` commands:
- `assemble <pos>` does what using a Ship Core there would;
- `list` shows every ship with its speed, and whether it is at rest;
- `info <id>` shows the mass, centre of mass, motion and gravity;
- `velocity <id> <vx> <vy> <vz>` (up to 150 m/s on each axis) launches a ship from where it is;
- `remove <id>` deletes a ship and its plot.

**Files:**
- Modify: `mod/src/main/java/…/WorldEngineCommands.java`

- [ ] **Step 1: Imports.** Add:
  - `import com.mojang.brigadier.arguments.DoubleArgumentType;` before the `IntegerArgumentType` import;
  - `import io.github.chabelabela.worldengine.nativebridge.ShipMass;`, `…ShipMotion;` and `…ShipState;` after the `NativeCore` import;
  - `import io.github.chabelabela.worldengine.ship.ShipAssembly;`, `…ShipHost;` and `…ShipRecord;` after the `SeamBand` import;
  - `import net.minecraft.commands.arguments.coordinates.BlockPosArgument;` and `import net.minecraft.core.BlockPos;` after the `SharedSuggestionProvider` import.

- [ ] **Step 2: The command tree.** In `register`, the `terrain` branch now ends with one fewer closing parenthesis, and the `ship` branch follows it:

```java
                                                        IntegerArgumentType.getInteger(context, "z")))))))
                .then(Commands.literal("ship")
                        .then(Commands.literal("assemble")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(context -> shipAssemble(context.getSource(),
                                                BlockPosArgument.getLoadedBlockPos(context, "pos")))))
                        .then(Commands.literal("list").executes(context -> shipList(context.getSource())))
                        .then(Commands.literal("info")
                                .then(Commands.argument("id", IntegerArgumentType.integer(1))
                                        .executes(context -> shipInfo(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "id")))))
                        .then(Commands.literal("velocity")
                                .then(Commands.argument("id", IntegerArgumentType.integer(1))
                                        .then(Commands.argument("vx", DoubleArgumentType.doubleArg(-150, 150))
                                                .then(Commands.argument("vy", DoubleArgumentType.doubleArg(-150, 150))
                                                        .then(Commands.argument("vz",
                                                                DoubleArgumentType.doubleArg(-150, 150))
                                                                .executes(context -> shipVelocity(context.getSource(),
                                                                        IntegerArgumentType.getInteger(context, "id"),
                                                                        DoubleArgumentType.getDouble(context, "vx"),
                                                                        DoubleArgumentType.getDouble(context, "vy"),
                                                                        DoubleArgumentType.getDouble(context,
                                                                                "vz"))))))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("id", IntegerArgumentType.integer(1))
                                        .executes(context -> shipRemove(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "id")))))));
```

- [ ] **Step 3: The commands.** After `register`, add:

```java
    /** The universe level's ship host, or null after telling the source why there is none. */
    private static ShipHost shipHost(CommandSourceStack source) {
        ShipHost host = ShipHost.of(source.getServer().overworld());
        if (host == null) {
            source.sendFailure(Component.literal("Ships need a World Engine world, with its native core loaded"));
        }
        return host;
    }

    /** Assembles the structure at {@code pos} into a ship, as using a Ship Core there would. */
    private static int shipAssemble(CommandSourceStack source, BlockPos pos) {
        ShipHost host = shipHost(source);
        if (host == null) {
            return 0;
        }
        ShipAssembly.Result result = ShipAssembly.assemble(host, pos);
        if (!result.ok()) {
            source.sendFailure(Component.literal(result.error()));
            return 0;
        }
        reply(source, String.format(Locale.ROOT, "Ship %d assembled: %,d blocks", result.ship().id(),
                result.ship().blockCount()));
        return result.ship().id();
    }

    /** One line per ship: where it is, and how fast it goes. */
    private static int shipList(CommandSourceStack source) {
        ShipHost host = shipHost(source);
        if (host == null) {
            return 0;
        }
        if (host.ships().all().isEmpty()) {
            reply(source, "No ships");
        }
        for (ShipRecord ship : host.ships().all()) {
            ShipMotion m = ship.motion();
            ShipState state = host.latest(ship.id());
            reply(source, String.format(Locale.ROOT, "Ship %d: %,d blocks at (%.1f, %.1f, %.1f), %.1f m/s%s",
                    ship.id(), ship.blockCount(), m.x(), m.y(), m.z(), Math.sqrt(m.vx() * m.vx() + m.vy() * m.vy()
                            + m.vz() * m.vz()), state != null && state.sleeping() ? ", at rest" : ""));
        }
        return host.ships().all().size();
    }

    /** Ship {@code id}'s mass, centre of mass, motion and plot. */
    private static int shipInfo(CommandSourceStack source, int id) {
        ShipHost host = shipHost(source);
        if (host == null) {
            return 0;
        }
        ShipRecord ship = host.ships().get(id);
        if (ship == null) {
            source.sendFailure(Component.literal("No ship " + id));
            return 0;
        }
        ShipMotion m = ship.motion();
        ShipMass mass = ship.mass();
        double angle = Math.toDegrees(2 * Math.acos(Math.min(1, Math.abs(m.qw()))));
        reply(source, String.format(Locale.ROOT, "Ship %d: %,d blocks in plot %d; %s", id, ship.blockCount(),
                ship.plot(), mass == null ? "mass not known yet"
                        : String.format(Locale.ROOT, "%,.0f kg, centre of mass (%.2f, %.2f, %.2f) in its frame",
                                mass.mass(), mass.cx(), mass.cy(), mass.cz())));
        double spin = Math.sqrt(m.wx() * m.wx() + m.wy() * m.wy() + m.wz() * m.wz());
        reply(source, String.format(Locale.ROOT, "At (%.2f, %.2f, %.2f), turned %.1f°, moving (%.2f, %.2f, %.2f) m/s, "
                + "spinning %.3f rad/s; gravity %.2f m/s²", m.x(), m.y(), m.z(), angle, m.vx(), m.vy(), m.vz(), spin,
                ShipHost.gravityAt(m.x(), m.y(), m.z())));
        return id;
    }

    /** Gives ship {@code id} a velocity, where it is. */
    private static int shipVelocity(CommandSourceStack source, int id, double vx, double vy, double vz) {
        ShipHost host = shipHost(source);
        if (host == null) {
            return 0;
        }
        if (!host.setVelocity(id, vx, vy, vz)) {
            source.sendFailure(Component.literal("No ship " + id));
            return 0;
        }
        reply(source, String.format(Locale.ROOT, "Ship %d now moves at (%.1f, %.1f, %.1f) m/s", id, vx, vy, vz));
        return id;
    }

    /** Removes ship {@code id}: its blocks are gone. */
    private static int shipRemove(CommandSourceStack source, int id) {
        ShipHost host = shipHost(source);
        if (host == null) {
            return 0;
        }
        if (!host.remove(id)) {
            source.sendFailure(Component.literal("No ship " + id));
            return 0;
        }
        reply(source, "Ship " + id + " removed");
        return id;
    }
```

- [ ] **Step 4: Compile.** Run: `cd mod && ./gradlew compileJava`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 5: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine/WorldEngineCommands.java
git commit -m "M2b: /worldengine ship assemble, list, info, velocity and remove"
```

---

### Task 8: GameTests

Each test makes its own host with `ShipHost.forTest` and ticks it by hand. While a test runs, the GameTest framework closes its 8 × 8 × 8 area in a shell of blocks one block outside it. So everything a test builds stays a block clear of the edges.

**Files:**
- Create: `mod/src/gametest/java/…/gametest/ShipGameTests.java`
- Modify: `mod/src/gametest/resources/fabric.mod.json`

- [ ] **Step 1: The tests.** `ShipGameTests.java`:

```java
package io.github.chabelabela.worldengine.gametest;

import com.mojang.serialization.DynamicOps;
import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.nativebridge.ShipMass;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.ShipState;
import io.github.chabelabela.worldengine.planet.LevelShape;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.ship.BlockMasses;
import io.github.chabelabela.worldengine.ship.ShipAssembly;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.Ships;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Ships in a real server (M2b). Each test makes its own {@link ShipHost} for the flat GameTest level, with its own
 * plots and physics on the server thread, and ticks it itself.
 *
 * <p>While a test runs, its 8x8x8 area is closed in by a shell of blocks one block outside it, so what a test builds
 * to be assembled stays a block clear of the area's edges: x and z 1 to 6, y 0 to 6.
 */
public class ShipGameTests {
    /** Each test's plots, apart from every other test's. */
    private static final AtomicInteger PLOTS = new AtomicInteger(100_000);

    private static ShipHost host(GameTestHelper helper) {
        return ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16));
    }

    private static void set(GameTestHelper helper, int x, int y, int z, BlockState state) {
        helper.getLevel().setBlock(helper.absolutePos(new BlockPos(x, y, z)), state, Block.UPDATE_ALL);
    }

    /** A 3x3 floor of planks at relative height {@code y}, with a Ship Core on its middle. Returns the core. */
    private static BlockPos raft(GameTestHelper helper, int y) {
        for (int x = 1; x <= 3; x++) {
            for (int z = 1; z <= 3; z++) {
                set(helper, x, y, z, Blocks.OAK_PLANKS.defaultBlockState());
            }
        }
        set(helper, 2, y + 1, 2, WorldEngineBlocks.shipCore().defaultBlockState());
        return helper.absolutePos(new BlockPos(2, y + 1, 2));
    }

    @GameTest
    public void assemblyMovesTheStructureIntoItsPlot(GameTestHelper helper) {
        try (ShipHost host = host(helper)) {
            BlockPos core = raft(helper, 4);
            ShipAssembly.Result result = ShipAssembly.assemble(host, core);
            helper.assertTrue(result.ok(), "assembled: " + result.error());
            ShipRecord ship = result.ship();
            helper.assertTrue(ship.blockCount() == 10, "10 blocks, got " + ship.blockCount());
            ServerLevel level = helper.getLevel();
            helper.assertTrue(level.getBlockState(core).isAir(), "the core left its place");
            helper.assertTrue(level.getBlockState(core.below()).isAir(), "the raft left its place");
            BlockPos anchor = ship.anchor();
            helper.assertTrue(level.getBlockState(anchor).is(WorldEngineBlocks.shipCore()), "the core is in the plot");
            helper.assertTrue(level.getBlockState(anchor.offset(-1, -1, -1)).is(Blocks.OAK_PLANKS),
                    "the raft is in the plot");
            ShipMotion m = ship.motion();
            helper.assertTrue(m.x() == core.getX() && m.y() == core.getY() && m.z() == core.getZ(),
                    "the ship's origin is where the core was: " + m);
            host.tick();
            ShipMass mass = ship.mass();
            // Nine planks (600 kg/m³) and the core (no rule: 1,000 kg/m³).
            helper.assertTrue(mass != null && Math.abs(mass.mass() - 6_400) < 1e-6, "6,400 kg, got " + mass);
            helper.assertTrue(Math.abs(mass.cx() - 0.5) < 1e-9 && Math.abs(mass.cz() - 0.5) < 1e-9,
                    "centred over the core, got " + mass);
            helper.assertTrue(host.failure() == null, "physics runs: " + host.failure());
        }
        helper.succeed();
    }

    @GameTest
    public void assemblyLeavesTheGroundBehind(GameTestHelper helper) {
        try (ShipHost host = host(helper)) {
            for (int x = 0; x <= 4; x++) {
                for (int z = 0; z <= 4; z++) {
                    set(helper, x, 3, z, Blocks.DIRT.defaultBlockState());
                }
            }
            BlockPos core = raft(helper, 4);
            ShipAssembly.Result result = ShipAssembly.assemble(host, core);
            helper.assertTrue(result.ok() && result.ship().blockCount() == 10,
                    "the raft and core, not the dirt: " + (result.ok() ? result.ship().blockCount() : result.error()));
            BlockPos dirt = helper.absolutePos(new BlockPos(2, 3, 2));
            helper.assertTrue(helper.getLevel().getBlockState(dirt).is(Blocks.DIRT), "the dirt stays");
        }
        helper.succeed();
    }

    @GameTest
    public void aShipFallsOntoTheGroundAndComesToRest(GameTestHelper helper) {
        try (ShipHost host = host(helper)) {
            for (int x = 0; x <= 4; x++) {
                for (int z = 0; z <= 4; z++) {
                    set(helper, x, 0, z, Blocks.STONE.defaultBlockState());
                }
            }
            BlockPos core = raft(helper, 5);
            ShipAssembly.Result result = ShipAssembly.assemble(host, core);
            helper.assertTrue(result.ok(), "assembled: " + result.error());
            int id = result.ship().id();
            for (int t = 0; t < 200; t++) {
                host.tick();
            }
            ShipState state = host.latest(id);
            // The raft lands on the stone (its top at y = 1), so the core sits at y = 2.
            double expected = helper.absolutePos(new BlockPos(0, 2, 0)).getY();
            helper.assertTrue(state != null && Math.abs(state.motion().y() - expected) < 0.01,
                    "rests at y = " + expected + ", got " + state);
            helper.assertTrue(state.sleeping(), "asleep: " + state);
            helper.assertTrue(Math.abs(result.ship().motion().y() - expected) < 0.01, "the record follows");
            helper.assertTrue(host.sectionCount() > 0, "terrain was fed");
            helper.assertTrue(host.failure() == null, "physics runs: " + host.failure());
        }
        helper.succeed();
    }

    @GameTest
    public void savedShipsComeBack(GameTestHelper helper) {
        BlockPos core;
        Ships saved;
        ShipRecord ship;
        try (ShipHost host = host(helper)) {
            core = raft(helper, 4);
            ShipAssembly.Result result = ShipAssembly.assemble(host, core);
            helper.assertTrue(result.ok(), "assembled: " + result.error());
            ship = result.ship();
            host.tick();
            saved = host.ships();
        }
        // The registry survives a save: through NBT and back.
        DynamicOps<Tag> ops = NbtOps.INSTANCE;
        Tag tag = Ships.CODEC.encodeStart(ops, saved).getOrThrow();
        Ships loaded = Ships.CODEC.parse(ops, tag).getOrThrow();
        ShipRecord back = loaded.get(ship.id());
        helper.assertTrue(back != null && back.plot() == ship.plot() && back.blockCount() == 10
                && back.motion().equals(ship.motion()), "the ship is saved: " + tag);
        // A new host, as after a restart, rebuilds it from its plot.
        try (ShipHost restarted = ShipHost.reloadForTest(helper.getLevel(), loaded)) {
            restarted.tick();
            restarted.tick();
            ShipState state = restarted.latest(ship.id());
            helper.assertTrue(state != null, "the ship is back in the physics world");
            helper.assertTrue(back.mass() != null && Math.abs(back.mass().mass() - 6_400) < 1e-6,
                    "built from its plot: " + back.mass());
        }
        helper.succeed();
    }

    @GameTest
    public void removingAShipClearsItsPlot(GameTestHelper helper) {
        try (ShipHost host = host(helper)) {
            ShipAssembly.Result result = ShipAssembly.assemble(host, raft(helper, 4));
            helper.assertTrue(result.ok(), "assembled: " + result.error());
            ShipRecord ship = result.ship();
            host.tick();
            helper.assertTrue(host.remove(ship.id()), "removed");
            helper.assertTrue(!host.remove(ship.id()), "only once");
            helper.assertTrue(helper.getLevel().getBlockState(ship.anchor()).isAir(), "the plot is clear");
            host.tick();
            host.tick();
            helper.assertTrue(host.latest(ship.id()) == null, "gone from the physics world");
            helper.assertTrue(host.failure() == null, "physics runs: " + host.failure());
        }
        helper.succeed();
    }

    @GameTest
    public void gravityComesFromThePlanetBelow(GameTestHelper helper) {
        double sea = LevelShape.SEA_LEVEL;
        int n = Planets.HOME.cells();
        helper.assertTrue(Math.abs(ShipHost.gravityAt(0.5, sea, 0.5) - 9.81) < 1e-9, "home, at sea level");
        helper.assertTrue(ShipHost.gravityAt(0.5, sea + 1_500, 0.5) < 7.6, "less, high up");
        double moonX = Planets.MOON.centreX() + 0.5;
        double moonZ = Planets.MOON.centreZ() + 0.5;
        helper.assertTrue(Math.abs(ShipHost.gravityAt(moonX, sea, moonZ) - 1.62) < 1e-9, "the moon");
        // E3's east band copies E0: still the home planet.
        double band = Planets.HOME.layout().faceOriginX(PlanetFace.E3) + n + 10.5;
        helper.assertTrue(Math.abs(ShipHost.gravityAt(band, sea, 300.5) - 9.81) < 1e-9, "a seam band");
        helper.assertTrue(ShipHost.gravityAt(70_000.5, sea, 0.5) == 0, "empty space");
        helper.succeed();
    }

    @GameTest
    public void massesComeFromTheDensityTable(GameTestHelper helper) {
        helper.assertTrue(BlockMasses.mass(Blocks.STONE.defaultBlockState(), 1) == 2_500, "stone is rock");
        helper.assertTrue(BlockMasses.mass(Blocks.OAK_PLANKS.defaultBlockState(), 1) == 600, "planks are wood");
        helper.assertTrue(BlockMasses.mass(Blocks.GOLD_BLOCK.defaultBlockState(), 1) == 19_300, "gold is gold");
        helper.assertTrue(BlockMasses.mass(Blocks.OAK_SLAB.defaultBlockState(), 0.5) == 300, "a slab weighs half");
        helper.assertTrue(BlockMasses.mass(Blocks.TORCH.defaultBlockState(), 0) == 10, "a torch weighs a little");
        helper.assertTrue(ShipAssembly.isShipBlock(Blocks.OAK_PLANKS.defaultBlockState()), "planks go in ships");
        helper.assertTrue(!ShipAssembly.isShipBlock(Blocks.GRASS_BLOCK.defaultBlockState()), "grass stays put");
        helper.assertTrue(!ShipAssembly.isShipBlock(Blocks.WATER.defaultBlockState()), "water stays put");
        helper.succeed();
    }
}
```

- [ ] **Step 2: Register them.** In `mod/src/gametest/resources/fabric.mod.json`, after `"io.github.chabelabela.worldengine.gametest.TimeGameTests"` (which gets a comma), add `"io.github.chabelabela.worldengine.gametest.ShipGameTests"`.

- [ ] **Step 3: Run them.** Run: `cd mod && ./gradlew runGameTest`. Expected: all 32 GameTests pass.

- [ ] **Step 4: Commit.**

```bash
git add mod/src/gametest
git commit -m "M2b: GameTests for assembly, falling, saving, removing, gravity and masses"
```

---

### Task 9: Push, CI, docs

- [ ] **Step 1: Push and watch CI.** Every job must pass. The `mod` job runs the 32 GameTests and the client GameTest.

- [ ] **Step 2: Docs.**
  - **`docs/ROADMAP.md` §5 M2:**
    - in the "Plans" list, mark this plan done;
    - in the ship assembly bullet, add "**Done in M2b** ([plan](superpowers/plans/2026-12-09-m2b-ships-on-the-server.md)): the Ship Core, the shipyard, the density table, and ships that fall, rest and are saved. They are drawn from M2c.";
    - in "Next steps", record M2b as done and M2c as next.
  - **`docs/superpowers/plans/2026-11-24-m2-overview.md`:** mark M2b done.
  - **`README.md`:** the status line (M2b done, M2c next), and in the table, add ", done" to this plan's line.

- [ ] **Step 3: Commit and push.**

```bash
git add README.md docs
git commit -m "M2b: docs"
git push
```

- [ ] **Step 4: Manual checks** (owner, in a new World Engine world, in creative). Ships aren't drawn until M2c, so they are followed with the commands:
  1. **A Ship Core** is in the creative Functional Blocks tab, and looks like a lodestone.
  2. **Assemble:** build a small raft of planks in the air (not touching the ground), put a Ship Core on it, and use the core with an empty hand. The chat says "Ship 1 assembled: … blocks", and the raft disappears.
  3. **It falls:** `/worldengine ship list` shows it falling, then "at rest" on whatever was below. `/worldengine ship info 1` shows its mass, and gravity of about 9.8 m/s².
  4. **The ground stays:** build a raft standing on grass or stone and assemble it. Only the raft goes.
  5. **Launch:** `/worldengine ship velocity 1 0 20 0`. The list shows it rising, then falling back and coming to rest.
  6. **Saved:** save and quit, reopen the world. `/worldengine ship list` shows the ship where it was.
  7. **The moon:** `/worldengine goto moon`, assemble a ship there. `info` shows about 1.6 m/s², and it falls slower.
  8. **Remove:** `/worldengine ship remove 1`. The list no longer shows it.

---

## Known limits (by design, for later)

- **Ships are invisible until M2c**, and players walk through them until M2d.
- **What stands on a structure stays behind.** Entities (players, mobs, item frames, armour stands) aren't part of a ship.
- **A ship's blocks don't work yet.** Its plot's chunks unload once nobody is near them, so redstone, furnaces and the like aren't ticked. Building on a ship comes in M2d.
- **Ships don't cross seams** (M2e). A ship flying past a band's middle carries on into the band's far half and the void beyond.
- **Every ship keeps the chunks around it loaded**, which costs memory and ticking with many ships spread out.
- **Rebuilding a ship scans its plot's whole box,** so a large, sparse ship is slow to load at startup.
- **Plots aren't reused** after a ship is removed (there are 51 million).
- **Natural ground stays behind,** by the `worldengine:not_ship` tag. So a ship built of plain stone, dirt or sand loses those blocks: build ships from crafted blocks.
- **Mass ignores what's inside containers.**
- **Commands that launch a ship** start it from its last reported pose, up to a tick old.

## Self-review against the M2 overview and ROADMAP

| Requirement | Where |
|---|---|
| Ship assembly: a Ship Core flood-fills the connected structure, which moves into a shipyard plot (ROADMAP §5 M2) | `ShipAssembly`, `FloodFill`, `Shipyard` (Tasks 2 and 5), `ShipCoreBlock` (Task 6) |
| Capped at 32,768 blocks (overview) | `FloodFill` limit `ShipBlocks.MAX_BLOCKS` (Task 5) |
| Block properties table: datapack JSON with defaults per material (ROADMAP) | `BlockDensities`, `BlockMasses`, `block_densities.json` (Task 3) |
| Terrain near each ship fed to the core on demand (overview) | `ShipHost.needTerrainAround`, `BlockShapes.section` (Tasks 4–5) |
| Gravity by planet and altitude, g·(R/(R+h))² (ROADMAP §4.3) | `PlanetSpec.gravityAt` (Task 1), `ShipHost.gravityAt` (Task 5) |
| Ships saved with the world (overview) | `Ships` saved data (Task 4), rebuilt from plots (Task 5) |
| `/worldengine ship …` commands (overview) | Task 7 |
| Ships collide with terrain (ROADMAP, ADR 0001) | The fall test (Task 8) |
| The physics host never sends a refused command (M2a's note) | `ShipHost` checks before submitting (Task 5) |
