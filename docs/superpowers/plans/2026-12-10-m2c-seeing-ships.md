# M2c Seeing Ships Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use anthropic-skills:subagent-driven-development (recommended) or anthropic-skills:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** players see ships ([M2 overview](2026-11-24-m2-overview.md), ROADMAP §5 M2, ADR 0001's ship sync and E3 renderer):
- **Ship sync.** The server sends each player the ships within their view distance:
  - a snapshot on first sight, split into parts;
  - then the blocks and block entities that change;
  - and poses at up to 20 a second, in a cheap payload (numeric ids, rotations packed into one long).

  A hash that both sides keep up to date, block by block, lets a client notice that its copy has drifted and ask for the ship again.
- **The client's ships.** The client keeps a copy of each ship it is sent and draws it where the server says it is, interpolated between poses:
  - per-section meshes built off the render thread;
  - vanilla's moving-block pipelines;
  - frustum culling;
  - sorted translucency, or order-independent transparency with Improved Transparency on;
  - block entities;
  - the world's light where the ship is.
- **Plots aren't terrain.** The shipyard is drawn as air by vanilla's chunk mesher and by Sodium's.
- **The first visible demo:** assemble a structure and watch it fall and tumble onto the terrain.

**Architecture:**
- **Pure Java, shared (`ship/sync`):**
  - `ShipCells` packs ship-frame block and section positions;
  - `ShipHash` is the incremental hash;
  - `PoseCodec` packs a rotation into a long ("smallest three").
- **Pure Java, client (`client/ship`):**
  - `PoseTrack` queues poses and interpolates between them;
  - `ShipLight` lights a ship in its own frame.
- **Shared (`ship/sync`):**
  - `ShipCopy` is a ship's blocks in sections, with its hash and block-entity tags, readable from another thread;
  - `ShipPayloads` holds the six payloads (Start, Sections, Edits, Poses, Forget and Resync), registered by `WorldEngineMod` whether or not the core loads.
- **Server (`ship/sync/ShipSync`, run by `ShipHost`).** Every tick it:
  - tracks which players see which ships;
  - sends snapshots, edits (checked against its own copy of each watched ship) and poses;
  - keeps watched plots loaded and ticking;
  - answers a client's Resync.
- **Client (`client/ship`):**
  - `ClientShips` takes the payloads and ticks each `ClientShip`;
  - `ClientShip` keeps the copy, the pose track, the meshes and the block entities;
  - `ShipMesher`, with `ShipBlockGetter`, builds meshes on a background thread;
  - `ShipSectionMesh` holds one section's GPU buffers;
  - `ShipRenderer` is a Fabric feature renderer that draws every ship into vanilla's solid and translucent phases;
  - `WorldEngineClient` is the client entrypoint.
- **Mixins:** `RenderSectionRegionMixin` (vanilla) and `SodiumLevelSliceMixin` (Sodium, optional) hide the shipyard.

**Tech Stack:** Java 25 · Minecraft 26.3 + Fabric API 0.166.2 (networking v1, rendering v1 feature renderers and level render events, client GameTest API v1) · Mixin Extras · JUnit 5

**What has been checked before execution (2026-12-10):** every file in this plan was built and run from a scratch worktree of `6b749a8`, locally on Linux with JDK 25, under a virtual display with Mesa's software renderer (as CI runs it).
- ✅ **Build:** `./gradlew build` passed, with every JUnit test. 17 of them are new: `ShipSyncMathTest`, `PoseTrackTest` and `ShipLightTest`.
- ✅ **GameTests:** all 37 passed, 4 of them new:
  - a player near a ship is sent its blocks and pose;
  - block and block-entity changes reach the players who see the ship;
  - a player who leaves, or a ship that goes, is forgotten;
  - a client that asks gets the ship again.

  Each payload goes through its codec in these tests. M2b's lost-ground test now relies on the ship's own ticket, which checks the M2b fix in Task 4.
- ✅ **Client GameTests:** both passed, the new one in a real client. It:
  - assembles a gold structure on a stone platform;
  - waits until the client draws a copy whose hash matches the server's;
  - checks that the ship is drawn where the structure was (counting gold pixels);
  - edits the ship;
  - drops a second ship beside the first, which lands and tips over onto it;
  - checks that the plot isn't drawn as terrain;
  - and checks that the ship comes back to a player who returns.

  Its screenshots were looked at: the assembled ship looks like the structure did, block entities and light included. Looking at them found two bugs, both fixed here: a ship seen again right after a teleport was meshed in the dark, before the client had the world's light there; and the test's first drop fell out of view.
- ✅ **With Sodium 0.9.4 for 26.3** (added to the client GameTest run by hand): both client GameTests pass. Sodium meshes the terrain, so the plot check shows that its mixin works. The screenshots match vanilla's.
- ✅ **The plan reproduces that code:** replaying this plan's steps onto a clean `6b749a8` gives the same files, byte for byte, as the tree that was built and tested.
- ⚠️ **Not checked:** see Task 10's manual checks.
  - real GPUs;
  - two players at once;
  - Improved Transparency;
  - many or large ships.

**Environment note:** without JDK 25, skip the `./gradlew` steps and rely on CI (Task 10). Don't download JDKs. The pure tests run on any JDK ≥ 21 with the JUnit console launcher and fastutil on the class path. The client GameTest needs a display; on Linux without one, use `xvfb-run -a -s "-screen 0 1280x720x24"`.

---

## File map

| Path | Change | Responsibility |
|---|---|---|
| `mod/src/main/java/…/ship/sync/ShipCells.java` | Create | Ship-frame block and section keys |
| `mod/src/main/java/…/ship/sync/ShipHash.java` | Create | The incremental hash |
| `mod/src/main/java/…/ship/sync/PoseCodec.java` | Create | A rotation in a long |
| `mod/src/test/java/…/ship/sync/ShipSyncMathTest.java` | Create | Their unit tests |
| `mod/src/main/java/…/client/ship/PoseTrack.java` | Create | Poses queued and interpolated |
| `mod/src/main/java/…/client/ship/ShipLight.java` | Create | A ship's light in its frame |
| `mod/src/test/java/…/client/ship/{PoseTrack,ShipLight}Test.java` | Create | Their unit tests |
| `mod/src/main/java/…/ship/sync/ShipCopy.java` | Create | A ship's blocks, both sides |
| `mod/src/main/java/…/ship/sync/ShipPayloads.java` | Create | What server and client say |
| `mod/src/main/java/…/WorldEngineMod.java` | Modify | Registers the payloads |
| `mod/src/main/java/…/ship/sync/ShipSync.java` | Create | Sends ships to players |
| `mod/src/main/java/…/ship/ShipHost.java` | Modify | Runs the sync; answers Resync; the terrain around ships ticks (an M2b fix) |
| `mod/src/gametest/java/…/gametest/ShipSyncGameTests.java` | Create | Sync in a real server |
| `mod/src/gametest/java/…/gametest/ShipGameTests.java` | Modify | The lost-ground test relies on the ship's own ticket |
| `mod/src/main/java/…/client/ship/ShipBlockGetter.java` | Create | What the mesher reads |
| `mod/src/main/java/…/client/ship/ShipMesher.java` | Create | Meshes off the render thread |
| `mod/src/main/java/…/client/ship/ShipSectionMesh.java` | Create | One section on the GPU |
| `mod/src/main/java/…/client/ship/ClientShip.java` | Create | One ship on the client |
| `mod/src/main/java/…/client/ship/ClientShips.java` | Create | All of them; the payload receivers |
| `mod/src/main/java/…/client/ship/ShipRenderer.java` | Create | Draws them |
| `mod/src/main/java/…/client/WorldEngineClient.java` | Create | The client entrypoint |
| `mod/src/main/resources/fabric.mod.json` | Modify | Declares it |
| `mod/src/main/java/…/mixin/client/{RenderSectionRegion,SodiumLevelSlice}Mixin.java` | Create | The shipyard is air to chunk meshers |
| `mod/src/main/resources/worldengine.mixins.json` | Modify | Lists them |
| `mod/src/gametest/java/…/gametest/client/ShipClientGameTest.java` | Create | Ships in a real client |
| `mod/src/gametest/resources/fabric.mod.json` | Modify | Registers both new tests |

(`…` = `io/github/chabelabela/worldengine`.)

---

### Task 1: Cells, the hash and the pose codec

Ships keep their blocks in their own frame, by `ShipCells` keys: the block's offset from the ship's anchor, packed as `BlockPos.asLong` packs a position. The hash is a sum of one mixed term per non-air block, so the server and each client can keep it up to date block by block, in any order. Rotations travel as three 20-bit components and the index of the left-out fourth.

**Files:**
- Create: `mod/src/main/java/…/ship/sync/ShipCells.java`, `ShipHash.java`, `PoseCodec.java`, `mod/src/test/java/…/ship/sync/ShipSyncMathTest.java`

- [ ] **Step 1: The test.** `ShipSyncMathTest.java`:

```java
package io.github.chabelabela.worldengine.ship.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class ShipSyncMathTest {
    @Test
    void cellsRoundTripNegativeAndPositive() {
        int[][] cases = {{0, 0, 0}, {-1, -1, -1}, {255, 2047, -256}, {-256, -2048, 255}, {33_000_000, 5, -33_000_000}};
        for (int[] c : cases) {
            long packed = ShipCells.pack(c[0], c[1], c[2]);
            assertEquals(c[0], ShipCells.x(packed));
            assertEquals(c[1], ShipCells.y(packed));
            assertEquals(c[2], ShipCells.z(packed));
        }
    }

    @Test
    void sectionsAndIndicesFloorNegativeBlocks() {
        assertEquals(ShipCells.pack(-1, -1, -1), ShipCells.sectionOf(-1, -16, -16));
        assertEquals(ShipCells.pack(0, 0, 0), ShipCells.sectionOf(15, 15, 15));
        assertEquals(15 << 8 | 15 << 4 | 15, ShipCells.indexIn(-1, -1, -1));
        assertEquals(1 << 8 | 2 << 4 | 3, ShipCells.indexIn(19, 17, 18));
    }

    @Test
    void hashFollowsEditsInAnyOrder() {
        ShipHash a = new ShipHash();
        a.change(0, 0, 0, 0, 5);
        a.change(1, 0, 0, 0, 7);
        a.change(0, 0, 0, 5, 9);
        ShipHash b = new ShipHash();
        b.change(1, 0, 0, 0, 7);
        b.change(0, 0, 0, 0, 9);
        assertEquals(a.value(), b.value());
        b.change(1, 0, 0, 7, 0);
        assertNotEquals(a.value(), b.value());
        b.change(1, 0, 0, 0, 7);
        assertEquals(a.value(), b.value());
    }

    @Test
    void hashTellsSwappedBlocksApart() {
        ShipHash a = new ShipHash();
        a.change(0, 0, 0, 0, 5);
        a.change(1, 0, 0, 0, 7);
        ShipHash b = new ShipHash();
        b.change(0, 0, 0, 0, 7);
        b.change(1, 0, 0, 0, 5);
        assertNotEquals(a.value(), b.value());
        assertEquals(0, ShipHash.term(3, 4, 5, 0));
    }

    @Test
    void rotationsComeBackWithinFourMicroradians() {
        Random random = new Random(42);
        for (int i = 0; i < 10_000; i++) {
            double[] q = {random.nextGaussian(), random.nextGaussian(), random.nextGaussian(), random.nextGaussian()};
            double n = Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
            for (int k = 0; k < 4; k++) {
                q[k] /= n;
            }
            double[] back = PoseCodec.unpack(PoseCodec.pack(q[0], q[1], q[2], q[3]));
            double dot = Math.abs(q[0] * back[0] + q[1] * back[1] + q[2] * back[2] + q[3] * back[3]);
            double angle = 2 * Math.acos(Math.min(1, dot));
            assertTrue(angle < 4e-6, "angle " + angle + " for case " + i);
        }
    }

    @Test
    void identityAndAxisRotationsSurvive() {
        double[] identity = PoseCodec.unpack(PoseCodec.pack(0, 0, 0, 1));
        assertEquals(1, identity[3], 1e-9);
        double s = Math.sqrt(0.5);
        double[] half = PoseCodec.unpack(PoseCodec.pack(0, -s, 0, -s));
        // -q is the same rotation as q: the codec may return either.
        assertEquals(1, Math.abs(half[1] * -s + half[3] * -s), 1e-9);
        double[] zero = PoseCodec.unpack(PoseCodec.pack(0, 0, 0, 0));
        assertEquals(1, zero[3], 1e-9);
    }
}
```

- [ ] **Step 2: Watch it fail to compile.** Run: `cd mod && ./gradlew test --tests '*ShipSyncMathTest'`. Expected: compilation fails (`ShipCells`, `ShipHash` and `PoseCodec` don't exist).

- [ ] **Step 3: Cells.** `mod/src/main/java/io/github/chabelabela/worldengine/ship/sync/ShipCells.java`:

```java
package io.github.chabelabela.worldengine.ship.sync;

/**
 * Block and section positions in a ship's frame, packed into a long the way {@code BlockPos.asLong} packs them: 26
 * bits of x, 26 of z and 12 of y, so x and z may be ±33 million and y ±2048. Sections are 16x16x16 blocks, packed the
 * same way by their section coordinates; a block's index inside its section is {@code y << 8 | z << 4 | x}.
 */
public final class ShipCells {
    /** Blocks in one section. */
    public static final int SECTION_BLOCKS = 4096;

    private static final int XZ_BITS = 26;
    private static final int Y_BITS = 12;
    private static final long XZ_MASK = (1L << XZ_BITS) - 1;
    private static final long Y_MASK = (1L << Y_BITS) - 1;
    private static final int X_SHIFT = Y_BITS + XZ_BITS;
    private static final int Z_SHIFT = Y_BITS;

    private ShipCells() {
    }

    public static long pack(int x, int y, int z) {
        return (x & XZ_MASK) << X_SHIFT | (z & XZ_MASK) << Z_SHIFT | (y & Y_MASK);
    }

    public static int x(long packed) {
        return (int) (packed << (64 - X_SHIFT - XZ_BITS) >> (64 - XZ_BITS));
    }

    public static int y(long packed) {
        return (int) (packed << (64 - Y_BITS) >> (64 - Y_BITS));
    }

    public static int z(long packed) {
        return (int) (packed << (64 - Z_SHIFT - XZ_BITS) >> (64 - XZ_BITS));
    }

    /** The key of the section holding block (x, y, z). */
    public static long sectionOf(int x, int y, int z) {
        return pack(x >> 4, y >> 4, z >> 4);
    }

    /** Block (x, y, z)'s index inside its section. */
    public static int indexIn(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | (x & 15);
    }
}
```

- [ ] **Step 4: The hash.** `ShipHash.java`:

```java
package io.github.chabelabela.worldengine.ship.sync;

/**
 * A ship's blocks as one 64-bit number, which the server and each client keep up to date block by block: the sum of a
 * mix of every non-air block's position and state id. Adding a block adds its term and removing it subtracts it, so the
 * hash follows edits in any order, and a client whose copy has drifted from the server's sees a different number.
 * Block entities are not part of it.
 */
public final class ShipHash {
    private long value;

    /** The term of the block at (x, y, z) with state id {@code state}; air (state 0) adds nothing. */
    public static long term(int x, int y, int z, int state) {
        if (state == 0) {
            return 0;
        }
        return mix(ShipCells.pack(x, y, z) * 0x9E3779B97F4A7C15L ^ state);
    }

    /** SplitMix64's finaliser. */
    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** The block at (x, y, z) changes from state id {@code from} to {@code to}. */
    public void change(int x, int y, int z, int from, int to) {
        value += term(x, y, z, to) - term(x, y, z, from);
    }

    public long value() {
        return value;
    }

    public void reset() {
        value = 0;
    }
}
```

- [ ] **Step 5: The pose codec.** `PoseCodec.java`:

```java
package io.github.chabelabela.worldengine.ship.sync;

/**
 * A ship's rotation in one long instead of four floats: the "smallest three" encoding. Of a unit quaternion's four
 * components, the largest in size is left out (it follows from the others, and q and -q are the same rotation, so it
 * can be taken positive); the other three lie within ±1/√2 and keep {@link #BITS} bits each. The rotation comes back
 * within 4e-6 radians: two millimetres at the far end of a 512-block ship.
 */
public final class PoseCodec {
    /** Bits per kept component. */
    public static final int BITS = 20;

    private static final long MASK = (1L << BITS) - 1;
    private static final double RANGE = Math.sqrt(0.5);

    private PoseCodec() {
    }

    /** Packs the unit quaternion (x, y, z, w). */
    public static long pack(double x, double y, double z, double w) {
        double[] q = {x, y, z, w};
        double norm = Math.sqrt(x * x + y * y + z * z + w * w);
        if (!(norm > 0)) {
            q = new double[] {0, 0, 0, 1};
            norm = 1;
        }
        int largest = 0;
        for (int i = 1; i < 4; i++) {
            if (Math.abs(q[i]) > Math.abs(q[largest])) {
                largest = i;
            }
        }
        double sign = q[largest] < 0 ? -1 : 1;
        long packed = (long) largest << (3 * BITS);
        int shift = 2 * BITS;
        for (int i = 0; i < 4; i++) {
            if (i != largest) {
                packed |= quantise(sign * q[i] / norm) << shift;
                shift -= BITS;
            }
        }
        return packed;
    }

    /** The unit quaternion (x, y, z, w) that {@code packed} holds. */
    public static double[] unpack(long packed) {
        int largest = (int) (packed >>> (3 * BITS)) & 3;
        double[] q = new double[4];
        double sum = 0;
        int shift = 2 * BITS;
        for (int i = 0; i < 4; i++) {
            if (i != largest) {
                q[i] = dequantise(packed >>> shift & MASK);
                sum += q[i] * q[i];
                shift -= BITS;
            }
        }
        q[largest] = Math.sqrt(Math.max(0, 1 - sum));
        double norm = Math.sqrt(sum + q[largest] * q[largest]);
        for (int i = 0; i < 4; i++) {
            q[i] /= norm;
        }
        return q;
    }

    private static long quantise(double v) {
        double t = (Math.clamp(v, -RANGE, RANGE) / RANGE + 1) / 2;
        return Math.round(t * MASK);
    }

    private static double dequantise(long bits) {
        return ((double) bits / MASK * 2 - 1) * RANGE;
    }
}
```

- [ ] **Step 6: Run the test.** Run: `cd mod && ./gradlew test --tests '*ShipSyncMathTest'`. Expected: 6 passed.

- [ ] **Step 7: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine/ship/sync mod/src/test/java/io/github/chabelabela/worldengine/ship/sync
git commit -m "M2c: ship cells, the ship hash and the pose codec"
```

---

### Task 2: The pose track and the ship's light

Both are pure, so they are tested without Minecraft running.
- **`PoseTrack`.** The client takes one queued pose per client tick, like an entity's moves, and draws a frame between the last two.
- **`ShipLight`** lights a ship in its own frame, as vanilla lights a world. Sky light comes down from outside and in through open faces. Block light spreads from lamps and from the world's block light outside.

**Files:**
- Create: `mod/src/main/java/…/client/ship/PoseTrack.java`, `ShipLight.java`, `mod/src/test/java/…/client/ship/PoseTrackTest.java`, `ShipLightTest.java`

- [ ] **Step 1: The tests.** `PoseTrackTest.java`:

```java
package io.github.chabelabela.worldengine.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PoseTrackTest {
    private static PoseTrack.Pose at(long tick, double x) {
        return new PoseTrack.Pose(tick, x, 0, 0, 0, 0, 0, 1);
    }

    @Test
    void firstPoseIsDrawnAtOnce() {
        PoseTrack track = new PoseTrack();
        assertNull(track.at(0.5F));
        track.add(at(10, 4));
        assertEquals(4, track.at(0.3F).x());
        assertTrue(track.still());
    }

    @Test
    void framesDrawBetweenTheLastTwoTicks() {
        PoseTrack track = new PoseTrack();
        track.add(at(10, 0));
        track.add(at(11, 2));
        track.tick();
        assertEquals(0, track.at(0).x(), 1e-12);
        assertEquals(1, track.at(0.5F).x(), 1e-12);
        assertEquals(2, track.at(1).x(), 1e-12);
        track.tick();
        assertEquals(2, track.at(0.5F).x(), 1e-12);
        assertTrue(track.still());
    }

    @Test
    void bunchedPosesAreCutBack() {
        PoseTrack track = new PoseTrack();
        track.add(at(1, 0));
        for (int t = 2; t <= 8; t++) {
            track.add(at(t, t));
        }
        track.tick();
        // Seven queued: the oldest five go, and the next of the last two is taken.
        assertEquals(7, track.at(1).x(), 1e-12);
        track.tick();
        assertEquals(8, track.at(1).x(), 1e-12);
    }

    @Test
    void staleAndRepeatedTicksAreIgnored() {
        PoseTrack track = new PoseTrack();
        track.add(at(5, 1));
        track.add(at(5, 9));
        track.add(at(4, 9));
        track.tick();
        assertEquals(1, track.at(1).x(), 1e-12);
        assertTrue(track.still());
    }

    @Test
    void rotationTakesTheShorterArc() {
        double s = Math.sqrt(0.5);
        PoseTrack.Pose a = new PoseTrack.Pose(0, 0, 0, 0, 0, 0, 0, 1);
        // 90 degrees about y, written as -q: the same rotation.
        PoseTrack.Pose b = new PoseTrack.Pose(1, 0, 0, 0, 0, -s, 0, -s);
        double[] mid = PoseTrack.slerp(a, b, 0.5);
        double angle = 2 * Math.acos(Math.abs(mid[3]));
        assertEquals(Math.PI / 4, angle, 1e-9);
    }
}
```

`ShipLightTest.java`:

```java
package io.github.chabelabela.worldengine.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
```

- [ ] **Step 2: The pose track.** `mod/src/main/java/io/github/chabelabela/worldengine/client/ship/PoseTrack.java`:

```java
package io.github.chabelabela.worldengine.client.ship;

import java.util.ArrayDeque;

/**
 * Where the client draws a ship, from the poses the server sends at up to 20 a second. Poses are queued and taken one
 * per client tick, like an entity's moves, and a frame draws the ship between the last two (position linearly,
 * rotation along the shorter arc). If poses bunch up, as after a lag spike, the queue is cut back to
 * {@link #MAX_QUEUED} at once rather than drawn late. A ship that stops gets no more poses and stays where it is.
 */
public final class PoseTrack {
    /** Poses may wait this many ticks. */
    public static final int MAX_QUEUED = 2;

    /** One pose: the anchor block's corner in the world, and the rotation (a unit quaternion). */
    public record Pose(long tick, double x, double y, double z, double qx, double qy, double qz, double qw) {
    }

    private final ArrayDeque<Pose> queued = new ArrayDeque<>();
    private Pose previous;
    private Pose current;
    private long lastTick = Long.MIN_VALUE;

    /** A pose from the server; older ticks than one already taken are ignored. */
    public void add(Pose pose) {
        if (pose.tick() <= lastTick) {
            return;
        }
        lastTick = pose.tick();
        if (current == null) {
            previous = pose;
            current = pose;
        } else {
            queued.add(pose);
        }
    }

    /** One client tick: the next pose becomes the one drawn at the end of the tick. */
    public void tick() {
        if (current == null) {
            return;
        }
        previous = current;
        while (queued.size() > MAX_QUEUED) {
            queued.poll();
        }
        Pose next = queued.poll();
        if (next != null) {
            current = next;
        }
    }

    public boolean hasPose() {
        return current != null;
    }

    /** True if the ship is drawn still: no pose in between ticks to go to. */
    public boolean still() {
        return previous == current && queued.isEmpty();
    }

    /** The pose drawn {@code partialTick} of the way through the current tick; null before the first pose. */
    public Pose at(float partialTick) {
        if (current == null) {
            return null;
        }
        Pose a = previous;
        Pose b = current;
        if (a == b) {
            return b;
        }
        double t = partialTick;
        double[] q = slerp(a, b, t);
        return new Pose(b.tick(), a.x() + (b.x() - a.x()) * t, a.y() + (b.y() - a.y()) * t,
                a.z() + (b.z() - a.z()) * t, q[0], q[1], q[2], q[3]);
    }

    /** Spherical interpolation from a's rotation to b's, along the shorter arc. */
    static double[] slerp(Pose a, Pose b, double t) {
        double bx = b.qx();
        double by = b.qy();
        double bz = b.qz();
        double bw = b.qw();
        double dot = a.qx() * bx + a.qy() * by + a.qz() * bz + a.qw() * bw;
        if (dot < 0) {
            dot = -dot;
            bx = -bx;
            by = -by;
            bz = -bz;
            bw = -bw;
        }
        double wa;
        double wb;
        if (dot > 0.9995) {
            wa = 1 - t;
            wb = t;
        } else {
            double theta = Math.acos(dot);
            double sin = Math.sin(theta);
            wa = Math.sin((1 - t) * theta) / sin;
            wb = Math.sin(t * theta) / sin;
        }
        double x = wa * a.qx() + wb * bx;
        double y = wa * a.qy() + wb * by;
        double z = wa * a.qz() + wb * bz;
        double w = wa * a.qw() + wb * bw;
        double n = Math.sqrt(x * x + y * y + z * z + w * w);
        return new double[] {x / n, y / n, z / n, w / n};
    }
}
```

- [ ] **Step 3: The ship's light.** `ShipLight.java`:

```java
package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * A ship's own light, worked out in its frame (ADR 0001's E3 renderer): the ship is drawn somewhere other than where
 * its blocks are, so the world's light engine can't light it. Light is kept for the ship's non-empty 16x16x16 sections
 * only; everywhere else around them is "outside", where the sky light is {@code skyMax} (the world's sky light at the
 * ship) and the block light {@code outsideBlock} (the world's block light there).
 * <ul>
 *   <li>Sky light comes down each column from outside above, through blocks that let it pass, and in through every
 *       face that borders outside, losing at least 1 per block it spreads, like vanilla's.</li>
 *   <li>Block light spreads from the ship's lamps and torches, and from outside at {@code outsideBlock}.</li>
 * </ul>
 * "Down" is the ship's own down, which is wrong on a tilted ship: it is relit when the light outside changes, not
 * when it turns. Pure: callable off the render thread.
 */
public final class ShipLight {
    /** A block's dampening (0 to 15) in bits 0-3, its light (0 to 15) in bits 4-7, and bit 8 if sky passes down. */
    public static final int SKY_DOWN = 1 << 8;

    private final Long2ObjectMap<byte[]> sky = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectMap<byte[]> block = new Long2ObjectOpenHashMap<>();
    private final int skyMax;
    private final int outsideBlock;

    private ShipLight(int skyMax, int outsideBlock) {
        this.skyMax = skyMax;
        this.outsideBlock = outsideBlock;
    }

    /** One block's light properties, as packed in the arrays {@link #compute} takes. */
    public static short cell(int dampening, int emission, boolean skyDown) {
        return (short) (Math.clamp(dampening, 0, 15) | Math.clamp(emission, 0, 15) << 4 | (skyDown ? SKY_DOWN : 0));
    }

    /**
     * Lights the ship whose sections (by {@link ShipCells} section key) hold these cells, indexed by
     * {@link ShipCells#indexIn}. Air is {@code cell(0, 0, true)}.
     */
    public static ShipLight compute(Map<Long, short[]> sections, int skyMax, int outsideBlock) {
        ShipLight light = new ShipLight(Math.clamp(skyMax, 0, 15), Math.clamp(outsideBlock, 0, 15));
        light.run(sections);
        return light;
    }

    private void run(Map<Long, short[]> sections) {
        for (long key : sections.keySet()) {
            sky.put(key, new byte[ShipCells.SECTION_BLOCKS]);
            block.put(key, new byte[ShipCells.SECTION_BLOCKS]);
        }
        LongArrayFIFOQueue skyQueue = new LongArrayFIFOQueue();
        LongArrayFIFOQueue blockQueue = new LongArrayFIFOQueue();
        columns(sections, skyQueue);
        for (Map.Entry<Long, short[]> entry : sections.entrySet()) {
            long key = entry.getKey();
            short[] cells = entry.getValue();
            int ox = ShipCells.x(key) << 4;
            int oy = ShipCells.y(key) << 4;
            int oz = ShipCells.z(key) << 4;
            for (int i = 0; i < ShipCells.SECTION_BLOCKS; i++) {
                int emission = cells[i] >> 4 & 15;
                if (emission > 0 && emission > block.get(key)[i]) {
                    block.get(key)[i] = (byte) emission;
                    blockQueue.enqueue(ShipCells.pack(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15)));
                }
            }
            // Faces that border outside take outside's light.
            for (int face = 0; face < 6; face++) {
                int axis = face >> 1;
                int step = (face & 1) == 0 ? -1 : 1;
                long neighbour = ShipCells.pack(ShipCells.x(key) + (axis == 0 ? step : 0),
                        ShipCells.y(key) + (axis == 1 ? step : 0), ShipCells.z(key) + (axis == 2 ? step : 0));
                if (sections.containsKey(neighbour)) {
                    continue;
                }
                int fixed = step < 0 ? 0 : 15;
                for (int a = 0; a < 16; a++) {
                    for (int b = 0; b < 16; b++) {
                        int lx = axis == 0 ? fixed : a;
                        int ly = axis == 1 ? fixed : (axis == 0 ? a : b);
                        int lz = axis == 2 ? fixed : b;
                        int i = ly << 8 | lz << 4 | lx;
                        int cost = cost(cells[i]);
                        long pos = ShipCells.pack(ox + lx, oy + ly, oz + lz);
                        raise(sky, key, i, skyMax - cost, pos, skyQueue);
                        raise(block, key, i, outsideBlock - cost, pos, blockQueue);
                    }
                }
            }
        }
        flood(sections, sky, skyQueue);
        flood(sections, block, blockQueue);
    }

    /** Sky light straight down each column, at full strength through blocks that let it pass. */
    private void columns(Map<Long, short[]> sections, LongArrayFIFOQueue queue) {
        List<Long> topDown = new ArrayList<>(sections.keySet());
        topDown.sort(Comparator.comparingInt((Long key) -> ShipCells.y(key)).reversed());
        for (long key : topDown) {
            short[] cells = sections.get(key);
            long above = ShipCells.pack(ShipCells.x(key), ShipCells.y(key) + 1, ShipCells.z(key));
            byte[] skyAbove = sky.get(above);
            byte[] mine = sky.get(key);
            int ox = ShipCells.x(key) << 4;
            int oy = ShipCells.y(key) << 4;
            int oz = ShipCells.z(key) << 4;
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int level = skyAbove == null ? skyMax : skyAbove[z << 4 | x];
                    for (int y = 15; y >= 0 && level > 0; y--) {
                        int i = y << 8 | z << 4 | x;
                        if ((cells[i] & SKY_DOWN) == 0) {
                            level = Math.max(0, level - cost(cells[i]));
                        }
                        if (level > mine[i]) {
                            mine[i] = (byte) level;
                            queue.enqueue(ShipCells.pack(ox + x, oy + y, oz + z));
                        }
                    }
                }
            }
        }
    }

    private static void raise(Long2ObjectMap<byte[]> light, long key, int i, int level, long pos,
            LongArrayFIFOQueue queue) {
        byte[] values = light.get(key);
        if (level > values[i]) {
            values[i] = (byte) level;
            queue.enqueue(pos);
        }
    }

    private static int cost(short cell) {
        return Math.max(1, cell & 15);
    }

    private static void flood(Map<Long, short[]> sections, Long2ObjectMap<byte[]> light, LongArrayFIFOQueue queue) {
        while (!queue.isEmpty()) {
            long pos = queue.dequeueLong();
            int x = ShipCells.x(pos);
            int y = ShipCells.y(pos);
            int z = ShipCells.z(pos);
            int level = light.get(ShipCells.sectionOf(x, y, z))[ShipCells.indexIn(x, y, z)];
            if (level <= 1) {
                continue;
            }
            for (int face = 0; face < 6; face++) {
                int nx = x + (face == 0 ? -1 : face == 1 ? 1 : 0);
                int ny = y + (face == 2 ? -1 : face == 3 ? 1 : 0);
                int nz = z + (face == 4 ? -1 : face == 5 ? 1 : 0);
                long key = ShipCells.sectionOf(nx, ny, nz);
                short[] cells = sections.get(key);
                if (cells == null) {
                    continue; // outside: a fixed source, never lit from in here
                }
                int i = ShipCells.indexIn(nx, ny, nz);
                raise(light, key, i, level - cost(cells[i]), ShipCells.pack(nx, ny, nz), queue);
            }
        }
    }

    /** The sky light (0 to 15) at (x, y, z) in the ship's frame. */
    public int sky(int x, int y, int z) {
        byte[] values = sky.get(ShipCells.sectionOf(x, y, z));
        return values == null ? skyMax : values[ShipCells.indexIn(x, y, z)];
    }

    /** The block light (0 to 15) at (x, y, z) in the ship's frame. */
    public int block(int x, int y, int z) {
        byte[] values = block.get(ShipCells.sectionOf(x, y, z));
        return values == null ? outsideBlock : values[ShipCells.indexIn(x, y, z)];
    }

    /** True if section {@code key} is lit the same as in {@code other}. */
    public boolean sameIn(ShipLight other, long key) {
        return other != null && java.util.Arrays.equals(sky.get(key), other.sky.get(key))
                && java.util.Arrays.equals(block.get(key), other.block.get(key));
    }

    public int skyMax() {
        return skyMax;
    }

    public int outsideBlock() {
        return outsideBlock;
    }
}
```

- [ ] **Step 4: Run the tests.** Run: `cd mod && ./gradlew test --tests '*PoseTrackTest' --tests '*ShipLightTest'`. Expected: 11 passed.

- [ ] **Step 5: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine/client mod/src/test/java/io/github/chabelabela/worldengine/client
git commit -m "M2c: the client's pose track and ship light"
```

---

### Task 3: The ship copy and the payloads

Server and client keep the same `ShipCopy` of a ship. Its sections are copy-on-write, so the client's mesher can read a snapshot on another thread. The payloads carry sections the way chunk packets do: a palette of block states and packed indices. They are registered on both sides in `WorldEngineMod`, before the core is loaded, so that a server without the core and a client with it still agree on them.

**Files:**
- Create: `mod/src/main/java/…/ship/sync/ShipCopy.java`, `ShipPayloads.java`
- Modify: `mod/src/main/java/…/WorldEngineMod.java`

- [ ] **Step 1: The copy.** `mod/src/main/java/io/github/chabelabela/worldengine/ship/sync/ShipCopy.java`:

```java
package io.github.chabelabela.worldengine.ship.sync;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.Arrays;
import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A copy of one ship's blocks in its frame, kept by the server for the players who see the ship and by each of those
 * clients (ADR 0001, option B). Blocks are held in 16x16x16 sections by {@link ShipCells} key; a section array is never
 * changed once shared, but replaced, so a {@link #sections()} snapshot can be read on another thread. Block entities
 * are kept as their client update tags. The {@link ShipHash} follows every change.
 */
public final class ShipCopy {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private Long2ObjectMap<BlockState[]> sections = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectMap<CompoundTag> blockEntities = new Long2ObjectOpenHashMap<>();
    private final ShipHash hash = new ShipHash();

    /** The block at (x, y, z) of the ship's frame: air outside its sections. */
    public BlockState get(int x, int y, int z) {
        BlockState[] section = sections.get(ShipCells.sectionOf(x, y, z));
        return section == null ? AIR : section[ShipCells.indexIn(x, y, z)];
    }

    /** Sets one block; true if it changed. */
    public boolean set(int x, int y, int z, BlockState state) {
        long key = ShipCells.sectionOf(x, y, z);
        int index = ShipCells.indexIn(x, y, z);
        BlockState[] section = sections.get(key);
        BlockState old = section == null ? AIR : section[index];
        if (old == state) {
            return false;
        }
        BlockState[] changed;
        if (section == null) {
            changed = new BlockState[ShipCells.SECTION_BLOCKS];
            Arrays.fill(changed, AIR);
        } else {
            changed = section.clone();
        }
        changed[index] = state;
        sections.put(key, changed);
        hash.change(x, y, z, Block.getId(old), Block.getId(state));
        return true;
    }

    /** Replaces a whole section; its array is the copy's from now on and must not be changed by the caller. */
    public void putSection(long key, BlockState[] states) {
        if (states.length != ShipCells.SECTION_BLOCKS) {
            throw new IllegalArgumentException("A section has 4096 blocks, not " + states.length);
        }
        BlockState[] old = sections.put(key, states);
        int ox = ShipCells.x(key) << 4;
        int oy = ShipCells.y(key) << 4;
        int oz = ShipCells.z(key) << 4;
        for (int i = 0; i < ShipCells.SECTION_BLOCKS; i++) {
            int from = old == null ? 0 : Block.getId(old[i]);
            int to = Block.getId(states[i]);
            if (from != to) {
                hash.change(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15), from, to);
            }
        }
    }

    /** Takes a section from the server, with its block entities. */
    public void apply(ShipPayloads.Section section) {
        long key = section.key();
        putSection(key, section.states());
        int ox = ShipCells.x(key) << 4;
        int oy = ShipCells.y(key) << 4;
        int oz = ShipCells.z(key) << 4;
        for (ShipPayloads.BlockEntityTag be : section.blockEntities()) {
            int i = be.index();
            setBlockEntity(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15), be.tag());
        }
    }

    /** Takes edits from the server. */
    public void apply(ShipPayloads.Edits edits) {
        for (int i = 0; i < edits.positions().length; i++) {
            long pos = edits.positions()[i];
            int x = ShipCells.x(pos);
            int y = ShipCells.y(pos);
            int z = ShipCells.z(pos);
            set(x, y, z, edits.states()[i]);
            setBlockEntity(x, y, z, edits.tags()[i]);
        }
    }

    /** Sets or, with null, removes the block entity tag at (x, y, z); true if it changed. */
    public boolean setBlockEntity(int x, int y, int z, CompoundTag tag) {
        long pos = ShipCells.pack(x, y, z);
        CompoundTag old = tag == null ? blockEntities.remove(pos) : blockEntities.put(pos, tag);
        return !Objects.equals(old, tag);
    }

    /** The block entity tag at a {@link ShipCells}-packed position, or null. */
    public CompoundTag blockEntity(long pos) {
        return blockEntities.get(pos);
    }

    /** The block entity tags by {@link ShipCells}-packed position; not to be changed. */
    public Long2ObjectMap<CompoundTag> blockEntities() {
        return blockEntities;
    }

    /** A snapshot of the sections by key, safe to read on another thread while this copy changes. */
    public Long2ObjectMap<BlockState[]> sections() {
        return new Long2ObjectOpenHashMap<>(sections);
    }

    public int sectionCount() {
        return sections.size();
    }

    public long hash() {
        return hash.value();
    }

    /** Forgets every block. */
    public void clear() {
        sections = new Long2ObjectOpenHashMap<>();
        blockEntities.clear();
        hash.reset();
    }
}
```

- [ ] **Step 2: The payloads.** `ShipPayloads.java`:

```java
package io.github.chabelabela.worldengine.ship.sync;

import io.github.chabelabela.worldengine.WorldEngineMod;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.util.Mth;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What the server tells clients about ships (ADR 0001, option B), and the one thing a client asks back. A player who
 * comes within sight of a ship gets {@link Start} and its blocks in {@link Sections} parts; then {@link Edits} as its
 * blocks change, {@link Poses} while it moves, and {@link Forget} when it leaves their sight. A client whose copy's
 * {@link ShipHash} doesn't match asks for it again with {@link Resync}.
 */
public final class ShipPayloads {
    private ShipPayloads() {
    }

    /** Registers the payloads with Fabric. Call once, from the mod initializer. */
    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(Start.TYPE, Start.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Sections.TYPE, Sections.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Edits.TYPE, Edits.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Poses.TYPE, Poses.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Forget.TYPE, Forget.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Resync.TYPE, Resync.CODEC);
    }

    /**
     * A ship's blocks follow in {@code sections} sections, which make up {@code hash}. {@code anchor} is the plot block
     * that is its (0, 0, 0); {@code min} and {@code max} bound its blocks in its frame.
     */
    public record Start(int id, BlockPos anchor, int[] min, int[] max, int sections, long hash)
            implements CustomPacketPayload {
        public static final Type<Start> TYPE = new Type<>(WorldEngineMod.id("ship_start"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Start> CODEC = CustomPacketPayload.codec(
                Start::write, Start::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(id);
            buf.writeBlockPos(anchor);
            for (int i = 0; i < 3; i++) {
                buf.writeVarInt(min[i]);
                buf.writeVarInt(max[i]);
            }
            buf.writeVarInt(sections);
            buf.writeLong(hash);
        }

        private static Start read(RegistryFriendlyByteBuf buf) {
            int id = buf.readVarInt();
            BlockPos anchor = buf.readBlockPos();
            int[] min = new int[3];
            int[] max = new int[3];
            for (int i = 0; i < 3; i++) {
                min[i] = buf.readVarInt();
                max[i] = buf.readVarInt();
            }
            return new Start(id, anchor, min, max, buf.readVarInt(), buf.readLong());
        }

        @Override
        public Type<Start> type() {
            return TYPE;
        }
    }

    /** One section of a ship: its blocks, and its block entities by index in the section. */
    public record Section(long key, BlockState[] states, List<BlockEntityTag> blockEntities) {
        /** Palette of state ids, then each block's palette index packed as a chunk section packs them. */
        void write(RegistryFriendlyByteBuf buf) {
            buf.writeLong(key);
            Int2IntOpenHashMap index = new Int2IntOpenHashMap();
            IntArrayList palette = new IntArrayList();
            int[] ids = new int[ShipCells.SECTION_BLOCKS];
            for (int i = 0; i < ids.length; i++) {
                int id = Block.getId(states[i]);
                ids[i] = id;
                if (!index.containsKey(id)) {
                    index.put(id, palette.size());
                    palette.add(id);
                }
            }
            buf.writeVarIntArray(palette.toIntArray());
            if (palette.size() > 1) {
                int bits = Mth.ceillog2(palette.size());
                SimpleBitStorage packed = new SimpleBitStorage(bits, ids.length);
                for (int i = 0; i < ids.length; i++) {
                    packed.set(i, index.get(ids[i]));
                }
                buf.writeLongArray(packed.getRaw());
            }
            buf.writeVarInt(blockEntities.size());
            for (BlockEntityTag be : blockEntities) {
                buf.writeShort(be.index());
                ByteBufCodecs.TRUSTED_COMPOUND_TAG.encode(buf, be.tag());
            }
        }

        static Section read(RegistryFriendlyByteBuf buf) {
            long key = buf.readLong();
            int[] palette = buf.readVarIntArray(ShipCells.SECTION_BLOCKS);
            if (palette.length == 0) {
                throw new IllegalArgumentException("A ship section with an empty palette");
            }
            BlockState[] states = new BlockState[ShipCells.SECTION_BLOCKS];
            if (palette.length == 1) {
                java.util.Arrays.fill(states, Block.stateById(palette[0]));
            } else {
                int bits = Mth.ceillog2(palette.length);
                SimpleBitStorage packed = new SimpleBitStorage(bits, ShipCells.SECTION_BLOCKS, buf.readLongArray());
                BlockState[] byIndex = new BlockState[palette.length];
                for (int i = 0; i < palette.length; i++) {
                    byIndex[i] = Block.stateById(palette[i]);
                }
                for (int i = 0; i < states.length; i++) {
                    int p = packed.get(i);
                    if (p >= byIndex.length) {
                        throw new IllegalArgumentException("A ship section's block points past its palette");
                    }
                    states[i] = byIndex[p];
                }
            }
            int count = buf.readVarInt();
            List<BlockEntityTag> blockEntities = new ArrayList<>(Math.min(count, ShipCells.SECTION_BLOCKS));
            for (int i = 0; i < count; i++) {
                int index = buf.readShort() & (ShipCells.SECTION_BLOCKS - 1);
                blockEntities.add(new BlockEntityTag(index, ByteBufCodecs.TRUSTED_COMPOUND_TAG.decode(buf)));
            }
            return new Section(key, states, blockEntities);
        }

        /** About how many bytes {@link #write} takes, to split a ship's sections into parts. */
        int estimatedSize() {
            return 4096 / 2 + 64 + 1024 * blockEntities.size();
        }
    }

    /** A block entity's client update tag, at {@code index} in its section. */
    public record BlockEntityTag(int index, CompoundTag tag) {
    }

    /** Some of the sections a {@link Start} announced. */
    public record Sections(int id, List<Section> sections) implements CustomPacketPayload {
        public static final Type<Sections> TYPE = new Type<>(WorldEngineMod.id("ship_sections"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Sections> CODEC = CustomPacketPayload.codec(
                Sections::write, Sections::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(id);
            buf.writeVarInt(sections.size());
            for (Section section : sections) {
                section.write(buf);
            }
        }

        private static Sections read(RegistryFriendlyByteBuf buf) {
            int id = buf.readVarInt();
            int count = buf.readVarInt();
            List<Section> sections = new ArrayList<>(Math.min(count, 4096));
            for (int i = 0; i < count; i++) {
                sections.add(Section.read(buf));
            }
            return new Sections(id, sections);
        }

        @Override
        public Type<Sections> type() {
            return TYPE;
        }
    }

    /**
     * Blocks of a ship that changed, by {@link ShipCells}-packed position in its frame, with their new state and, for
     * those with a block entity, its update tag (null for none); then the copy's hash after them.
     */
    public record Edits(int id, long[] positions, BlockState[] states, CompoundTag[] tags, long hash)
            implements CustomPacketPayload {
        public static final Type<Edits> TYPE = new Type<>(WorldEngineMod.id("ship_edits"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Edits> CODEC = CustomPacketPayload.codec(
                Edits::write, Edits::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(id);
            buf.writeVarInt(positions.length);
            for (int i = 0; i < positions.length; i++) {
                buf.writeLong(positions[i]);
                buf.writeVarInt(Block.getId(states[i]));
                buf.writeBoolean(tags[i] != null);
                if (tags[i] != null) {
                    ByteBufCodecs.TRUSTED_COMPOUND_TAG.encode(buf, tags[i]);
                }
            }
            buf.writeLong(hash);
        }

        private static Edits read(RegistryFriendlyByteBuf buf) {
            int id = buf.readVarInt();
            int count = buf.readVarInt();
            if (count < 0 || count > 1 << 20) {
                throw new IllegalArgumentException("Too many ship edits: " + count);
            }
            long[] positions = new long[count];
            BlockState[] states = new BlockState[count];
            CompoundTag[] tags = new CompoundTag[count];
            for (int i = 0; i < count; i++) {
                positions[i] = buf.readLong();
                states[i] = Block.stateById(buf.readVarInt());
                tags[i] = buf.readBoolean() ? ByteBufCodecs.TRUSTED_COMPOUND_TAG.decode(buf) : null;
            }
            return new Edits(id, positions, states, tags, buf.readLong());
        }

        @Override
        public Type<Edits> type() {
            return TYPE;
        }
    }

    /**
     * Where ships are at server tick {@code tick}: for ship {@code ids[i]}, its anchor block's corner at
     * {@code positions[3i..3i+2]} and its rotation packed by {@link PoseCodec}. Only ships that moved are in it.
     */
    public record Poses(long tick, int[] ids, double[] positions, long[] rotations) implements CustomPacketPayload {
        public static final Type<Poses> TYPE = new Type<>(WorldEngineMod.id("ship_poses"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Poses> CODEC = CustomPacketPayload.codec(
                Poses::write, Poses::read);

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarLong(tick);
            buf.writeVarInt(ids.length);
            for (int i = 0; i < ids.length; i++) {
                buf.writeVarInt(ids[i]);
                buf.writeDouble(positions[3 * i]);
                buf.writeDouble(positions[3 * i + 1]);
                buf.writeDouble(positions[3 * i + 2]);
                buf.writeLong(rotations[i]);
            }
        }

        private static Poses read(RegistryFriendlyByteBuf buf) {
            long tick = buf.readVarLong();
            int count = buf.readVarInt();
            if (count < 0 || count > 1 << 16) {
                throw new IllegalArgumentException("Too many ship poses: " + count);
            }
            int[] ids = new int[count];
            double[] positions = new double[3 * count];
            long[] rotations = new long[count];
            for (int i = 0; i < count; i++) {
                ids[i] = buf.readVarInt();
                positions[3 * i] = buf.readDouble();
                positions[3 * i + 1] = buf.readDouble();
                positions[3 * i + 2] = buf.readDouble();
                rotations[i] = buf.readLong();
            }
            return new Poses(tick, ids, positions, rotations);
        }

        @Override
        public Type<Poses> type() {
            return TYPE;
        }
    }

    /** The ship left this player's sight, or is gone: drop its copy. */
    public record Forget(int id) implements CustomPacketPayload {
        public static final Type<Forget> TYPE = new Type<>(WorldEngineMod.id("ship_forget"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Forget> CODEC = CustomPacketPayload.codec(
                (p, buf) -> buf.writeVarInt(p.id), buf -> new Forget(buf.readVarInt()));

        @Override
        public Type<Forget> type() {
            return TYPE;
        }
    }

    /** Client to server: this ship's copy doesn't match its hash; send it all again. */
    public record Resync(int id) implements CustomPacketPayload {
        public static final Type<Resync> TYPE = new Type<>(WorldEngineMod.id("ship_resync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Resync> CODEC = CustomPacketPayload.codec(
                (p, buf) -> buf.writeVarInt(p.id), buf -> new Resync(buf.readVarInt()));

        @Override
        public Type<Resync> type() {
            return TYPE;
        }
    }
}
```

- [ ] **Step 3: Register them.** In `WorldEngineMod`, add `import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;` after the `ShipHost` import. Then, after `BlockMasses.register();`, add:

```java
        // Ship payloads too, so clients and servers agree on them whether or not either has the core.
        ShipPayloads.register();
```

- [ ] **Step 4: Compile.** Run: `cd mod && ./gradlew compileJava`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 5: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine/ship/sync mod/src/main/java/io/github/chabelabela/worldengine/WorldEngineMod.java
git commit -m "M2c: the ship copy and the ship payloads"
```

---

### Task 4: The server sends ships to players

`ShipSync` follows a ship for as long as someone sees it, and stops once no one does. For each ship someone sees, it keeps a copy of the ship's blocks and the plot's chunks loaded with a radius-1 ticket.

Why radius 1: in 26.3, `addTicketWithRadius(type, pos, r)` gives level 33 − r, and level 33 is loaded but not ticking. `Level.setBlock` reports a change to `sendBlockUpdated` only in chunks that are at least block-ticking (level 32). So a radius-0 ticket would hide the plot's changes from the sync.

`ShipHost` gets a sync, calls it from its tick and its block-update hook, and tells it about ships added and removed. GameTests give it viewers of their own; the universe host's viewers are the level's players with World Engine. The same finding fixes an M2b bug: the terrain chunks a ship needs had a radius-0 ticket, so they didn't tick, and terrain removed under a resting ship with no player near wasn't seen. M2b's lost-ground GameTest hid it with a forced ticket of its own; it now relies on the ship's ticket.

**Files:**
- Create: `mod/src/main/java/…/ship/sync/ShipSync.java`, `mod/src/gametest/java/…/gametest/ShipSyncGameTests.java`
- Modify: `mod/src/main/java/…/ship/ShipHost.java`, `mod/src/gametest/java/…/gametest/ShipGameTests.java`, `mod/src/gametest/resources/fabric.mod.json`

- [ ] **Step 1: The sync.** `mod/src/main/java/io/github/chabelabela/worldengine/ship/sync/ShipSync.java`:

```java
package io.github.chabelabela.worldengine.ship.sync;

import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.ship.ShipGeometry;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.Ships;
import io.github.chabelabela.worldengine.ship.Shipyard;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;

/**
 * Keeps every player near a ship supplied with a copy of its blocks and with where it is (ADR 0001, option B), however
 * far they are from its plot. Run by the level's {@code ShipHost}, on the server thread:
 * <ul>
 *   <li>Every {@link #TRACK_TICKS} ticks, and the tick after a ship is added, a player who has come within their view
 *       distance of a ship gets {@link ShipPayloads.Start}, the ship's blocks in {@link ShipPayloads.Sections} parts of
 *       about {@link #PART_BYTES}, and its pose; one who has gone {@link #HYSTERESIS} blocks beyond it gets
 *       {@link ShipPayloads.Forget}.
 *   <li>The server keeps its own {@link ShipCopy} of each ship someone sees. Block changes in its plot (every change
 *       sent to clients passes through {@link #onBlockUpdated}) are compared with it once a tick, and what changed goes
 *       out as {@link ShipPayloads.Edits}, with the block entities' update tags. Its plot chunks are kept loaded and
 *       ticking meanwhile, so its blocks work and their changes are seen.
 *   <li>Each tick, the ships that moved go out in one {@link ShipPayloads.Poses} per player.
 * </ul>
 * A ship's box is fixed when it is assembled: changes outside it are not sent.
 */
public final class ShipSync {
    /** How often who sees which ship is checked. */
    public static final int TRACK_TICKS = 10;
    /** A player stops seeing a ship this many blocks beyond their view distance. */
    public static final double HYSTERESIS = 16;
    /** Sections go out in parts of about this many bytes. */
    public static final int PART_BYTES = 256 * 1024;
    /** A player gets a ship again on request at most this often. */
    public static final int RESYNC_TICKS = 40;
    /** The ticket on seen ships' plot chunks is renewed this often; it lasts twice as long. */
    static final int TICKET_REFRESH_TICKS = 20;

    /** Who can see ships: a player, or a GameTest's stand-in. */
    public interface Viewer {
        UUID id();

        /** Where the viewer is, in the host's level. */
        Vec3 position();

        /** How far, in blocks, the viewer sees ships. */
        double viewDistance();

        void send(CustomPacketPayload payload);
    }

    /**
     * The players in {@code level} whose client has World Engine, each seeing ships as far as they see chunks: their
     * view distance, capped by the server's, as chunks are sent.
     */
    public static Collection<Viewer> players(ServerLevel level) {
        int serverChunks = level.getServer().getPlayerList().getViewDistance();
        List<Viewer> players = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            if (ServerPlayNetworking.canSend(player, ShipPayloads.Start.TYPE)) {
                players.add(new PlayerViewer(player,
                        16.0 * Mth.clamp(player.requestedViewDistance(), 2, Math.max(2, serverChunks))));
            }
        }
        return players;
    }

    private record PlayerViewer(ServerPlayer player, double viewDistance) implements Viewer {
        @Override
        public UUID id() {
            return player.getUUID();
        }

        @Override
        public Vec3 position() {
            return player.position();
        }

        @Override
        public void send(CustomPacketPayload payload) {
            if (!player.hasDisconnected()) {
                ServerPlayNetworking.send(player, payload);
            }
        }
    }

    /** A ship someone sees: the server's copy of it, who sees it, and what is still to send. */
    private static final class Watched {
        final ShipRecord ship;
        final ShipCopy copy;
        final Set<UUID> viewers = new HashSet<>();
        final LongLinkedOpenHashSet dirty = new LongLinkedOpenHashSet();
        ShipMotion sent;

        Watched(ShipRecord ship, ShipCopy copy) {
            this.ship = ship;
            this.copy = copy;
            this.sent = ship.motion();
        }
    }

    private final ServerLevel level;
    private final Ships ships;
    private final Supplier<Collection<Viewer>> viewers;
    private final TicketType ticket;
    private final Int2ObjectMap<Watched> watched = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectMap<Watched> watchedByPlot = new Int2ObjectOpenHashMap<>();
    private final Map<UUID, Viewer> known = new HashMap<>();
    private final Map<UUID, Long> lastResync = new HashMap<>();
    private long ticks;
    private boolean trackNext;

    /**
     * Syncs {@code ships}, whose plots are in {@code level}, to {@code viewers} (asked every {@link #TRACK_TICKS}
     * ticks). {@code ticket} keeps seen ships' plot chunks loaded and ticking; null for none.
     */
    public ShipSync(ServerLevel level, Ships ships, Supplier<Collection<Viewer>> viewers, TicketType ticket) {
        this.level = level;
        this.ships = ships;
        this.viewers = viewers;
        this.ticket = ticket;
    }

    /** A block in the level changed: if it is part of a ship someone sees, it is compared next tick. */
    public void onBlockUpdated(BlockPos pos) {
        int plot = Shipyard.plotAt(pos.getX(), pos.getZ());
        if (plot < 0) {
            return;
        }
        Watched w = watchedByPlot.get(plot);
        if (w == null) {
            return;
        }
        BlockPos anchor = w.ship.anchor();
        int x = pos.getX() - anchor.getX();
        int y = pos.getY() - anchor.getY();
        int z = pos.getZ() - anchor.getZ();
        int[] min = w.ship.min();
        int[] max = w.ship.max();
        if (x >= min[0] && y >= min[1] && z >= min[2] && x <= max[0] && y <= max[1] && z <= max[2]) {
            w.dirty.add(ShipCells.pack(x, y, z));
        }
    }

    /** A ship was added: who sees it is checked next tick rather than up to {@link #TRACK_TICKS} later. */
    public void added() {
        trackNext = true;
    }

    /** Ship {@code id} is gone: everyone who saw it forgets it. */
    public void removed(int id) {
        Watched w = watched.remove(id);
        if (w == null) {
            return;
        }
        watchedByPlot.remove(w.ship.plot());
        for (UUID viewer : w.viewers) {
            Viewer v = known.get(viewer);
            if (v != null) {
                v.send(new ShipPayloads.Forget(id));
            }
        }
    }

    /**
     * {@code viewer}'s client asks for ship {@code id} again, its copy having gone wrong: it gets the ship afresh, read
     * from the plot, at most once every {@link #RESYNC_TICKS} ticks. If the server's own copy had gone wrong too, every
     * other viewer of the ship gets it afresh as well.
     */
    public void resync(UUID viewer, int id) {
        Watched w = watched.get(id);
        Viewer v = known.get(viewer);
        if (w == null || v == null || !w.viewers.contains(viewer)) {
            return;
        }
        Long last = lastResync.get(viewer);
        if (last != null && ticks - last < RESYNC_TICKS) {
            return;
        }
        lastResync.put(viewer, ticks);
        flush(w);
        Watched fresh = new Watched(w.ship, read(w.ship));
        fresh.viewers.addAll(w.viewers);
        fresh.sent = w.sent;
        watched.put(id, fresh);
        watchedByPlot.put(w.ship.plot(), fresh);
        boolean everyone = fresh.copy.hash() != w.copy.hash();
        for (UUID other : fresh.viewers) {
            Viewer o = known.get(other);
            if (o != null && (everyone || other.equals(viewer))) {
                sendShip(o, fresh);
            }
        }
    }

    /** One server tick, after the ships' motions were taken from the physics thread. */
    public void tick() {
        ticks++;
        if (trackNext || ticks % TRACK_TICKS == 1) {
            trackNext = false;
            track();
        }
        for (Watched w : watched.values()) {
            flush(w);
        }
        sendPoses();
        if (ticket != null && ticks % TICKET_REFRESH_TICKS == 0) {
            for (Watched w : watched.values()) {
                keepPlotLoaded(w.ship);
            }
        }
    }

    /** The ids of the ships {@code viewer} has been sent and not told to forget. */
    public Set<Integer> seenBy(UUID viewer) {
        Set<Integer> seen = new HashSet<>();
        for (Watched w : watched.values()) {
            if (w.viewers.contains(viewer)) {
                seen.add(w.ship.id());
            }
        }
        return seen;
    }

    /** The server's copy of ship {@code id}, or null if no one sees it. */
    public ShipCopy copyOf(int id) {
        Watched w = watched.get(id);
        return w == null ? null : w.copy;
    }

    /** Checks who sees which ship; see the class documentation. */
    private void track() {
        known.clear();
        for (Viewer v : viewers.get()) {
            known.put(v.id(), v);
        }
        lastResync.keySet().retainAll(known.keySet());
        for (Watched w : List.copyOf(watched.values())) {
            if (ships.get(w.ship.id()) != w.ship) {
                removed(w.ship.id());
            }
        }
        for (ShipRecord ship : ships.all()) {
            Watched w = watched.get(ship.id());
            if (w != null) {
                w.viewers.retainAll(known.keySet());
            }
            double[] box = ShipGeometry.worldBox(ship.motion(), ship.min(), ship.max(), 0);
            for (Viewer v : known.values()) {
                double d = distance(box, v.position());
                boolean sees = w != null && w.viewers.contains(v.id());
                if (!sees && d <= v.viewDistance()) {
                    if (w == null) {
                        w = new Watched(ship, read(ship));
                        watched.put(ship.id(), w);
                        watchedByPlot.put(ship.plot(), w);
                        if (ticket != null) {
                            keepPlotLoaded(ship);
                        }
                    }
                    w.viewers.add(v.id());
                    sendShip(v, w);
                } else if (sees && d > v.viewDistance() + HYSTERESIS) {
                    w.viewers.remove(v.id());
                    v.send(new ShipPayloads.Forget(ship.id()));
                }
            }
            if (w != null && w.viewers.isEmpty()) {
                watched.remove(ship.id());
                watchedByPlot.remove(ship.plot());
            }
        }
    }

    /** The distance from {@code p} to {@code box} (min x, y, z, max x, y, z); 0 inside. */
    static double distance(double[] box, Vec3 p) {
        double dx = Math.max(0, Math.max(box[0] - p.x, p.x - box[3]));
        double dy = Math.max(0, Math.max(box[1] - p.y, p.y - box[4]));
        double dz = Math.max(0, Math.max(box[2] - p.z, p.z - box[5]));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Sends {@code w}'s copy to {@code v}: a start, its sections in parts, and where it was last sent to be. */
    private void sendShip(Viewer v, Watched w) {
        ShipRecord ship = w.ship;
        Long2ObjectMap<List<ShipPayloads.BlockEntityTag>> tags = new Long2ObjectOpenHashMap<>();
        for (var be : w.copy.blockEntities().long2ObjectEntrySet()) {
            long pos = be.getLongKey();
            int x = ShipCells.x(pos);
            int y = ShipCells.y(pos);
            int z = ShipCells.z(pos);
            tags.computeIfAbsent(ShipCells.sectionOf(x, y, z), k -> new ArrayList<>())
                    .add(new ShipPayloads.BlockEntityTag(ShipCells.indexIn(x, y, z), be.getValue()));
        }
        var all = w.copy.sections();
        v.send(new ShipPayloads.Start(ship.id(), ship.anchor(), ship.min(), ship.max(), all.size(), w.copy.hash()));
        List<ShipPayloads.Section> part = new ArrayList<>();
        int bytes = 0;
        for (var entry : all.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            ShipPayloads.Section section = new ShipPayloads.Section(key, entry.getValue(),
                    tags.getOrDefault(key, List.of()));
            if (!part.isEmpty() && bytes + section.estimatedSize() > PART_BYTES) {
                v.send(new ShipPayloads.Sections(ship.id(), List.copyOf(part)));
                part.clear();
                bytes = 0;
            }
            part.add(section);
            bytes += section.estimatedSize();
        }
        if (!part.isEmpty()) {
            v.send(new ShipPayloads.Sections(ship.id(), List.copyOf(part)));
        }
        v.send(posesOf(List.of(w), true));
    }

    /** Reads {@code ship}'s blocks and block entities from its plot, loading its chunks if needed. */
    private ShipCopy read(ShipRecord ship) {
        ShipCopy copy = new ShipCopy();
        BlockPos anchor = ship.anchor();
        int[] min = ship.min();
        int[] max = ship.max();
        int x0 = anchor.getX() + min[0];
        int y0 = Math.max(anchor.getY() + min[1], level.getMinY());
        int z0 = anchor.getZ() + min[2];
        int x1 = anchor.getX() + max[0];
        int y1 = Math.min(anchor.getY() + max[1], level.getMaxY());
        int z1 = anchor.getZ() + max[2];
        for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
            for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                LevelChunk chunk = level.getChunk(cx, cz);
                for (int sy = y0 >> 4; sy <= y1 >> 4; sy++) {
                    LevelChunkSection section = chunk.getSection(level.getSectionIndexFromSectionY(sy));
                    if (section.hasOnlyAir()) {
                        continue;
                    }
                    for (int y = Math.max(y0, sy << 4); y <= Math.min(y1, (sy << 4) + 15); y++) {
                        for (int z = Math.max(z0, cz << 4); z <= Math.min(z1, (cz << 4) + 15); z++) {
                            for (int x = Math.max(x0, cx << 4); x <= Math.min(x1, (cx << 4) + 15); x++) {
                                BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                                if (!state.isAir()) {
                                    copy.set(x - anchor.getX(), y - anchor.getY(), z - anchor.getZ(), state);
                                }
                            }
                        }
                    }
                }
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    BlockPos p = be.getBlockPos();
                    if (p.getX() >= x0 && p.getX() <= x1 && p.getY() >= y0 && p.getY() <= y1 && p.getZ() >= z0
                            && p.getZ() <= z1) {
                        copy.setBlockEntity(p.getX() - anchor.getX(), p.getY() - anchor.getY(),
                                p.getZ() - anchor.getZ(), be.getUpdateTag(level.registryAccess()));
                    }
                }
            }
        }
        return copy;
    }

    /** Sends what changed in {@code w}'s plot since last tick to everyone who sees it. */
    private void flush(Watched w) {
        if (w.dirty.isEmpty()) {
            return;
        }
        BlockPos anchor = w.ship.anchor();
        List<Long> positions = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        List<CompoundTag> tags = new ArrayList<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (long cell : w.dirty) {
            int x = ShipCells.x(cell);
            int y = ShipCells.y(cell);
            int z = ShipCells.z(cell);
            pos.set(anchor.getX() + x, anchor.getY() + y, anchor.getZ() + z);
            BlockState state = level.getBlockState(pos);
            BlockEntity be = level.getBlockEntity(pos);
            CompoundTag tag = be == null ? null : be.getUpdateTag(level.registryAccess());
            boolean changed = w.copy.set(x, y, z, state);
            changed |= w.copy.setBlockEntity(x, y, z, tag);
            if (changed) {
                positions.add(cell);
                states.add(state);
                tags.add(tag);
            }
        }
        w.dirty.clear();
        if (positions.isEmpty()) {
            return;
        }
        ShipPayloads.Edits edits = new ShipPayloads.Edits(w.ship.id(),
                positions.stream().mapToLong(Long::longValue).toArray(), states.toArray(BlockState[]::new),
                tags.toArray(CompoundTag[]::new), w.copy.hash());
        for (UUID id : w.viewers) {
            Viewer v = known.get(id);
            if (v != null) {
                v.send(edits);
            }
        }
    }

    /** Sends each viewer the poses of the ships they see that moved since they were last sent. */
    private void sendPoses() {
        List<Watched> moved = new ArrayList<>();
        for (Watched w : watched.values()) {
            if (!samePose(w.sent, w.ship.motion())) {
                moved.add(w);
            }
        }
        if (moved.isEmpty()) {
            return;
        }
        for (Viewer v : known.values()) {
            List<Watched> mine = new ArrayList<>();
            for (Watched w : moved) {
                if (w.viewers.contains(v.id())) {
                    mine.add(w);
                }
            }
            if (!mine.isEmpty()) {
                v.send(posesOf(mine, false));
            }
        }
        for (Watched w : moved) {
            w.sent = w.ship.motion();
        }
    }

    private static boolean samePose(ShipMotion a, ShipMotion b) {
        return a.x() == b.x() && a.y() == b.y() && a.z() == b.z() && a.qx() == b.qx() && a.qy() == b.qy()
                && a.qz() == b.qz() && a.qw() == b.qw();
    }

    /**
     * The poses of {@code ships}: where they are this tick or, with {@code lastSent}, where they were last sent to be,
     * as of the tick before, so this tick's poses still count.
     */
    private ShipPayloads.Poses posesOf(List<Watched> ships, boolean lastSent) {
        int n = ships.size();
        int[] ids = new int[n];
        double[] positions = new double[3 * n];
        long[] rotations = new long[n];
        for (int i = 0; i < n; i++) {
            Watched w = ships.get(i);
            ShipMotion m = lastSent ? w.sent : w.ship.motion();
            ids[i] = w.ship.id();
            positions[3 * i] = m.x();
            positions[3 * i + 1] = m.y();
            positions[3 * i + 2] = m.z();
            rotations[i] = PoseCodec.pack(m.qx(), m.qy(), m.qz(), m.qw());
        }
        return new ShipPayloads.Poses(lastSent ? ticks - 1 : ticks, ids, positions, rotations);
    }

    /**
     * Keeps {@code ship}'s plot chunks loaded and ticking: radius 1, as a chunk only ticks (and vanilla only reports its
     * block changes) one ticket level above merely loaded.
     */
    private void keepPlotLoaded(ShipRecord ship) {
        BlockPos anchor = ship.anchor();
        int[] min = ship.min();
        int[] max = ship.max();
        for (int cx = (anchor.getX() + min[0]) >> 4; cx <= (anchor.getX() + max[0]) >> 4; cx++) {
            for (int cz = (anchor.getZ() + min[2]) >> 4; cz <= (anchor.getZ() + max[2]) >> 4; cz++) {
                level.getChunkSource().addTicketWithRadius(ticket, new ChunkPos(cx, cz), 1);
            }
        }
    }
}
```

- [ ] **Step 2: The host runs it.** Replace `ShipHost.java` with the version below. Compared with M2b's, it:
  - documents the sync in the class Javadoc, and that a host whose physics thread fails still syncs its ships;
  - fixes an M2b bug: the terrain chunks a ship needs get a radius-1 ticket instead of radius 0, so they really tick, as its Javadoc said. M2b's review gave the ticket type `FLAG_SIMULATION` to make them tick, but a radius-0 ticket gives level 33, which only loads the chunk. Without ticking, vanilla doesn't report the chunk's block changes, so terrain removed under a resting ship far from any player wasn't seen;
  - has a `sync` field, made in the constructor, which takes the viewers' supplier;
  - in `register`, answers `ShipPayloads.Resync` from clients;
  - gives the universe host the level's players as viewers;
  - has a second `forTest` that takes viewers (the first passes none; so does `reloadForTest`);
  - tells the sync about block updates in `onBlockUpdated`, and about added ships (`add`) and removed ones (`remove`);
  - has a `sync()` accessor;
  - in `tick`, runs the sync after taking the ships' motion, and keeps running it once the physics thread has failed.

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
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.github.chabelabela.worldengine.ship.sync.ShipSync;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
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
 *       ship needs are kept loaded and ticking (vanilla reports block changes only in ticking chunks);
 *   <li>sets each ship's gravity from the planet below it ({@link PlanetSpec#gravityAt}), none in empty space;
 *   <li>has its {@link ShipSync} send players near each ship its blocks and where it is;
 *   <li>and queues the next three physics steps, unless the physics thread is already {@link #MAX_PENDING_TICKS}
 *       ticks behind: then the ships slow down rather than fall further behind.
 * </ul>
 * If the physics thread fails, the ships stay where they are, still synced to players.
 *
 * <p>The universe level has one host while the server runs (with the native core). GameTests make their own with
 * {@link #forTest}. Server thread only.
 */
public final class ShipHost implements AutoCloseable {
    /** Blocks around a ship's box whose terrain the physics world gets, besides two ticks of its travel and spin. */
    public static final int MARGIN = 2;
    /** Ticks a terrain section stays in the physics world after no ship needs it any more. */
    public static final int FORGET_TICKS = 100;
    /** Physics ticks may queue up this far behind; beyond, a server tick queues none. */
    public static final int MAX_PENDING_TICKS = 2;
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
    private final ShipSync sync;
    private final Map<Long, Long> fed = new HashMap<>(); // section → tick it was last needed
    private final Set<Long> dirty = new HashSet<>();
    private final Set<Integer> added = new HashSet<>(); // ships the physics world has
    private final Map<Integer, Double> lastGravity = new HashMap<>();
    private long ticks;
    private boolean stopped;

    private ShipHost(ServerLevel level, PhysicsThread physics, Ships ships, Gravity gravity,
            Supplier<Collection<ShipSync.Viewer>> viewers) {
        this.level = level;
        this.physics = physics;
        this.ships = ships;
        this.gravity = gravity;
        this.sync = new ShipSync(level, ships, viewers, shipTicket);
        LIVE.add(this);
    }

    /**
     * Registers the ticket type, the server hooks and the answer to clients asking for a ship again. Call once, from
     * the mod initializer, with the loaded core, after {@link ShipPayloads#register()}.
     */
    public static void register(NativeCore core) {
        shipTicket = Registry.register(BuiltInRegistries.TICKET_TYPE, WorldEngineMod.id("ship"),
                new TicketType(TICKET_TICKS, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION));
        ServerPlayNetworking.registerGlobalReceiver(ShipPayloads.Resync.TYPE, (payload, context) -> {
            ShipHost host = of(context.player().level());
            if (host != null) {
                host.sync.resync(context.player().getUUID(), payload.id());
            }
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ServerLevel overworld = server.overworld();
            if (overworld.getChunkSource().getGenerator() instanceof UniverseChunkGenerator) {
                try {
                    universe = new ShipHost(overworld, PhysicsThread.start(core),
                            overworld.getDataStorage().computeIfAbsent(Ships.TYPE), ShipHost::gravityAt,
                            () -> ShipSync.players(overworld));
                    universe.loadAll();
                } catch (RuntimeException e) {
                    WorldEngineMod.LOGGER.error("World Engine could not start its ship host; ships stay still this "
                            + "session", e);
                    universe = null;
                }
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
     * the calling thread, {@link #TEST_GRAVITY} everywhere, and no one to see its ships. The test calls {@link #tick()}
     * and {@link #close()}.
     */
    public static ShipHost forTest(ServerLevel level, int firstPlot) {
        return forTest(level, firstPlot, List::of);
    }

    /** For GameTests: as {@link #forTest(ServerLevel, int)}, with {@code viewers} to see its ships. */
    public static ShipHost forTest(ServerLevel level, int firstPlot, Supplier<Collection<ShipSync.Viewer>> viewers) {
        return new ShipHost(level, PhysicsThread.inline(WorldEngineMod.core()), Ships.startingAt(firstPlot),
                (x, y, z) -> TEST_GRAVITY, viewers);
    }

    /**
     * For GameTests: a host for {@code level} that takes over {@code ships}, as a starting server does with its saved
     * ships, with its physics on the calling thread.
     */
    public static ShipHost reloadForTest(ServerLevel level, Ships ships) {
        ShipHost host = new ShipHost(level, PhysicsThread.inline(WorldEngineMod.core()), ships,
                (x, y, z) -> TEST_GRAVITY, List::of);
        host.loadAll();
        return host;
    }

    /**
     * Every block change sent to clients passes through here: sections the physics world has are sent again, and
     * changes to ships players see are sent to them.
     */
    public static void onBlockUpdated(ServerLevel level, BlockPos pos) {
        for (ShipHost host : LIVE) {
            if (host.level == level) {
                long key = SectionPos.asLong(pos);
                if (host.fed.containsKey(key)) {
                    host.dirty.add(key);
                }
                host.sync.onBlockUpdated(pos);
            }
        }
    }

    public ServerLevel level() {
        return level;
    }

    public Ships ships() {
        return ships;
    }

    /** What players near the ships are sent. */
    public ShipSync sync() {
        return sync;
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
        for (ShipRecord ship : List.copyOf(ships.all())) {
            try {
                add(ship);
            } catch (RuntimeException e) {
                WorldEngineMod.LOGGER.error("Could not load ship {}; forgetting it", ship.id(), e);
                ships.remove(ship.id());
            }
        }
    }

    /**
     * Adds {@code ship}, already in {@link #ships()}, to the physics world, built from its plot's blocks; false,
     * forgetting the ship, if its plot has nothing to collide with.
     */
    boolean add(ShipRecord ship) {
        int id = ship.id();
        ShipMotion motion = ship.motion();
        if (!isFinite(motion)) {
            WorldEngineMod.LOGGER.error("Ship {}'s motion is not finite; forgetting the ship", id);
            ships.remove(id);
            return false;
        }
        ShipBlocks blocks = new ShipBlocks();
        if (!readPlot(ship, blocks)) {
            WorldEngineMod.LOGGER.error("Ship {}'s plot {} has nothing to collide with; forgetting the ship", id,
                    ship.plot());
            ships.remove(id);
            return false;
        }
        double g = gravity.at(motion.x(), motion.y(), motion.z());
        lastGravity.put(id, g);
        physics.submit(world -> {
            world.addShip(id, motion, blocks);
            world.setShipGravity(id, g);
            ship.setMass(world.shipMass(id));
        });
        added.add(id);
        sync.added();
        return true;
    }

    private static boolean isFinite(ShipMotion m) {
        double[] values = {m.x(), m.y(), m.z(), m.qx(), m.qy(), m.qz(), m.qw(), m.vx(), m.vy(), m.vz(), m.wx(), m.wy(),
            m.wz()};
        for (double v : values) {
            if (!Double.isFinite(v)) {
                return false;
            }
        }
        return true;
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
        sync.removed(id);
        clearPlot(ship);
        lastGravity.remove(id);
        if (added.remove(id)) {
            physics.submit(world -> world.removeShip(id));
        }
        return true;
    }

    /** Sets every block of {@code ship}'s plot to air. */
    void clearPlot(ShipRecord ship) {
        BlockPos anchor = ship.anchor();
        int[] min = ship.min();
        int[] max = ship.max();
        for (BlockPos pos : BlockPos.betweenClosed(anchor.offset(min[0], min[1], min[2]),
                anchor.offset(max[0], max[1], max[2]))) {
            if (!level.getBlockState(pos).isAir()) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), ShipAssembly.REMOVE_FLAGS);
            }
        }
    }

    /** Gives ship {@code id} this velocity (m/s), where it is; false if there is no such ship. */
    public boolean setVelocity(int id, double vx, double vy, double vz) {
        ShipRecord ship = ships.get(id);
        if (ship == null || !added.contains(id)) {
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
        if (!stopped && physics.failure() != null) {
            stopped = true;
            WorldEngineMod.LOGGER.error("World Engine's physics stopped; ships stay where they are until the server "
                    + "restarts", physics.failure());
        }
        if (stopped) {
            sync.tick();
            return;
        }
        ticks++;
        if (takeMotions()) {
            ships.setDirty();
        }
        sync.tick();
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
        if (physics.pendingTicks() < MAX_PENDING_TICKS) {
            physics.tick();
        }
    }

    /** Copies the physics world's latest motions into the ship records; true if any ship moved. */
    private boolean takeMotions() {
        boolean moved = false;
        for (ShipState state : physics.latest().ships()) {
            ShipRecord ship = ships.get(state.id());
            if (ship != null && !state.motion().equals(ship.motion())) {
                ship.setMotion(state.motion());
                moved = true;
            }
        }
        return moved;
    }

    /** Marks the sections around {@code ship} needed, feeds the new ones, and keeps their chunks loaded. */
    private void needTerrainAround(ShipRecord ship, Set<Long> chunks) {
        double[] box = ShipGeometry.worldBox(ship.motion(), ship.min(), ship.max(), MARGIN);
        int minSectionY = level.getMinSectionY();
        int maxSectionY = level.getMaxSectionY();
        int sy0 = Math.max(SectionPos.blockToSectionCoord(box[1]), minSectionY);
        int sy1 = Math.min(SectionPos.blockToSectionCoord(box[4]), maxSectionY);
        for (int sx = SectionPos.blockToSectionCoord(box[0]); sx <= SectionPos.blockToSectionCoord(box[3]); sx++) {
            for (int sz = SectionPos.blockToSectionCoord(box[2]); sz <= SectionPos.blockToSectionCoord(box[5]); sz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(sx, sz);
                long chunkKey = ((long) sx << 32) | (sz & 0xFFFFFFFFL);
                if (chunks.add(chunkKey) && (chunk == null || ticks % (TICKET_TICKS / 2) == 0)) {
                    // Radius 1: the chunk ticks (radius 0 only loads it), and its neighbours are loaded.
                    level.getChunkSource().addTicketWithRadius(shipTicket, new ChunkPos(sx, sz), 1);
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

    private void updateGravity(ShipRecord ship) {
        if (!added.contains(ship.id())) {
            return;
        }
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
            if (takeMotions()) {
                ships.setDirty();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
```

- [ ] **Step 3: Compile.** Run: `cd mod && ./gradlew compileJava`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: The GameTests.** Their viewer stands where the test says. It passes every payload through its codec, as the network would, and keeps the ships it is sent the way a client does. `ShipSyncGameTests.java`:

```java
package io.github.chabelabela.worldengine.gametest;

import io.github.chabelabela.worldengine.content.WorldEngineBlocks;
import io.github.chabelabela.worldengine.ship.ShipAssembly;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.sync.ShipCopy;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import io.github.chabelabela.worldengine.ship.sync.ShipSync;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Ship sync in a real server (M2c): a test's {@link ShipHost} syncs its ships to stand-in players, which pass every
 * payload through its codec, as the network would, and keep a client's copy of each ship from them.
 */
public class ShipSyncGameTests {
    /** Each test's plots, apart from every other test's (and from {@link ShipGameTests}'). */
    private static final AtomicInteger PLOTS = new AtomicInteger(200_000);

    /** A stand-in player: where it is, what it was sent, and the copies it keeps, as a client would. */
    static final class Viewer implements ShipSync.Viewer {
        final UUID id = UUID.randomUUID();
        final RegistryAccess registries;
        final List<CustomPacketPayload> received = new ArrayList<>();
        final java.util.Map<Integer, ShipCopy> copies = new java.util.HashMap<>();
        final java.util.Map<Integer, Long> expected = new java.util.HashMap<>();
        Vec3 position;
        double viewDistance = 64;

        Viewer(ServerLevel level, Vec3 position) {
            this.registries = level.registryAccess();
            this.position = position;
        }

        @Override
        public UUID id() {
            return id;
        }

        @Override
        public Vec3 position() {
            return position;
        }

        @Override
        public double viewDistance() {
            return viewDistance;
        }

        @Override
        public void send(CustomPacketPayload payload) {
            CustomPacketPayload copy = switch (payload) {
                case ShipPayloads.Start p -> roundTrip(ShipPayloads.Start.CODEC, p);
                case ShipPayloads.Sections p -> roundTrip(ShipPayloads.Sections.CODEC, p);
                case ShipPayloads.Edits p -> roundTrip(ShipPayloads.Edits.CODEC, p);
                case ShipPayloads.Poses p -> roundTrip(ShipPayloads.Poses.CODEC, p);
                case ShipPayloads.Forget p -> roundTrip(ShipPayloads.Forget.CODEC, p);
                default -> throw new AssertionError("unexpected payload " + payload);
            };
            received.add(copy);
            switch (copy) {
                case ShipPayloads.Start p -> {
                    copies.put(p.id(), new ShipCopy());
                    expected.put(p.id(), p.hash());
                }
                case ShipPayloads.Sections p -> p.sections().forEach(copies.get(p.id())::apply);
                case ShipPayloads.Edits p -> {
                    copies.get(p.id()).apply(p);
                    expected.put(p.id(), p.hash());
                }
                case ShipPayloads.Forget p -> {
                    copies.remove(p.id());
                    expected.remove(p.id());
                }
                default -> {
                }
            }
        }

        private <T extends CustomPacketPayload> T roundTrip(StreamCodec<RegistryFriendlyByteBuf, T> codec, T payload) {
            RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
            codec.encode(buf, payload);
            T decoded = codec.decode(buf);
            if (buf.readableBytes() != 0) {
                throw new AssertionError(buf.readableBytes() + " bytes left after " + payload.type().id());
            }
            return decoded;
        }

        <T> List<T> received(Class<T> type) {
            return received.stream().filter(type::isInstance).map(type::cast).toList();
        }
    }

    private static void set(GameTestHelper helper, int x, int y, int z, BlockState state) {
        helper.getLevel().setBlock(helper.absolutePos(new BlockPos(x, y, z)), state, Block.UPDATE_ALL);
    }

    /** A 3x3 floor of planks with glass, a torch and a chest on it, and a Ship Core in the middle; assembled. */
    private static ShipRecord ship(GameTestHelper helper, ShipHost host) {
        for (int x = 1; x <= 3; x++) {
            for (int z = 1; z <= 3; z++) {
                set(helper, x, 4, z, Blocks.OAK_PLANKS.defaultBlockState());
            }
        }
        set(helper, 1, 5, 1, Blocks.GLASS.defaultBlockState());
        set(helper, 3, 5, 3, Blocks.TORCH.defaultBlockState());
        set(helper, 1, 5, 3, Blocks.CHEST.defaultBlockState());
        set(helper, 2, 5, 2, WorldEngineBlocks.shipCore().defaultBlockState());
        ShipAssembly.Result result = ShipAssembly.assemble(host, helper.absolutePos(new BlockPos(2, 5, 2)));
        helper.assertTrue(result.ok(), "assembled: " + result.error());
        return result.ship();
    }

    private static Vec3 near(ShipRecord ship) {
        return new Vec3(ship.motion().x(), ship.motion().y() + 3, ship.motion().z() - 5);
    }

    /** The viewer's copy of {@code ship} matches the server's: the same hash, the one it was last sent. */
    private static void assertInSync(GameTestHelper helper, Viewer viewer, ShipHost host, ShipRecord ship) {
        ShipCopy theirs = viewer.copies.get(ship.id());
        ShipCopy ours = host.sync().copyOf(ship.id());
        helper.assertTrue(theirs != null && ours != null, "both have a copy");
        helper.assertTrue(theirs.hash() == ours.hash() && theirs.hash() == viewer.expected.get(ship.id()),
                "the copies match: viewer " + theirs.hash() + ", server " + ours.hash() + ", sent "
                        + viewer.expected.get(ship.id()));
    }

    @GameTest
    public void aPlayerNearAShipIsSentItsBlocksAndPose(GameTestHelper helper) {
        List<ShipSync.Viewer> viewers = new ArrayList<>();
        try (ShipHost host = ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16), () -> viewers)) {
            ShipRecord ship = ship(helper, host);
            Viewer near = new Viewer(helper.getLevel(), near(ship));
            Viewer far = new Viewer(helper.getLevel(), near(ship).add(1_000, 0, 0));
            viewers.add(near);
            viewers.add(far);
            host.tick();
            helper.assertTrue(far.received.isEmpty(), "nothing for a player far away: " + far.received);
            List<ShipPayloads.Start> starts = near.received(ShipPayloads.Start.class);
            helper.assertTrue(starts.size() == 1 && starts.getFirst().id() == ship.id(), "one start: " + starts);
            ShipPayloads.Start start = starts.getFirst();
            helper.assertTrue(start.anchor().equals(ship.anchor()), "the plot anchor");
            int sections = near.received(ShipPayloads.Sections.class).stream().mapToInt(s -> s.sections().size()).sum();
            helper.assertTrue(sections == start.sections() && sections > 0, "every section announced: " + sections);
            assertInSync(helper, near, host, ship);
            ShipCopy copy = near.copies.get(ship.id());
            helper.assertTrue(copy.get(0, 0, 0).is(WorldEngineBlocks.shipCore()), "the core at (0, 0, 0)");
            helper.assertTrue(copy.get(-1, -1, -1).is(Blocks.OAK_PLANKS), "a plank below it");
            helper.assertTrue(copy.get(-1, 0, -1).is(Blocks.GLASS), "the glass");
            helper.assertTrue(copy.get(-1, 0, 1).is(Blocks.CHEST), "the chest");
            helper.assertTrue(copy.blockEntities().size() == 1, "the chest's block entity: " + copy.blockEntities());
            List<ShipPayloads.Poses> poses = near.received(ShipPayloads.Poses.class);
            helper.assertTrue(!poses.isEmpty() && poses.getLast().ids()[0] == ship.id(), "a pose: " + poses);
            double y = poses.getLast().positions()[1];
            helper.assertTrue(Math.abs(y - ship.motion().y()) < 1e-9, "where the ship is: " + y);
            // It falls: each tick, a pose for its new place.
            int before = near.received(ShipPayloads.Poses.class).size();
            host.tick();
            host.tick();
            helper.assertTrue(near.received(ShipPayloads.Poses.class).size() == before + 2, "a pose per tick");
            helper.assertTrue(near.received(ShipPayloads.Start.class).size() == 1, "the blocks are sent once");
        }
        helper.succeed();
    }

    @GameTest
    public void blockChangesInAShipReachThePlayersWhoSeeIt(GameTestHelper helper) {
        List<ShipSync.Viewer> viewers = new ArrayList<>();
        ShipHost host = ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16), () -> viewers);
        ShipRecord ship = ship(helper, host);
        Viewer viewer = new Viewer(helper.getLevel(), near(ship));
        viewers.add(viewer);
        host.tick();
        // Vanilla reports block changes only in ticking chunks: the sync's ticket makes the plot's chunks ticking from
        // the next server tick.
        ServerLevel level = helper.getLevel();
        helper.runAfterDelay(3, () -> {
            try {
                BlockPos anchor = ship.anchor();
                level.setBlock(anchor.offset(-1, 0, -1), Blocks.GOLD_BLOCK.defaultBlockState(), Block.UPDATE_ALL);
                level.setBlock(anchor.offset(1, 0, 1), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                host.tick();
                List<ShipPayloads.Edits> edits = viewer.received(ShipPayloads.Edits.class);
                helper.assertTrue(edits.size() == 1 && edits.getFirst().positions().length == 2,
                        "one payload with both changes: " + edits);
                ShipCopy copy = viewer.copies.get(ship.id());
                helper.assertTrue(copy.get(-1, 0, -1).is(Blocks.GOLD_BLOCK), "the glass became gold");
                helper.assertTrue(copy.get(1, 0, 1).isAir(), "the torch is gone");
                assertInSync(helper, viewer, host, ship);
                // A block entity goes with its block.
                level.setBlock(anchor.offset(-1, 0, 1), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                host.tick();
                helper.assertTrue(copy.blockEntities().isEmpty(), "the chest's block entity went with it");
                assertInSync(helper, viewer, host, ship);
            } finally {
                host.close();
            }
            helper.succeed();
        });
    }

    @GameTest
    public void aPlayerWhoLeavesOrAShipThatGoesIsForgotten(GameTestHelper helper) {
        List<ShipSync.Viewer> viewers = new ArrayList<>();
        try (ShipHost host = ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16), () -> viewers)) {
            ShipRecord ship = ship(helper, host);
            Viewer leaving = new Viewer(helper.getLevel(), near(ship));
            Viewer staying = new Viewer(helper.getLevel(), near(ship));
            viewers.add(leaving);
            viewers.add(staying);
            host.tick();
            helper.assertTrue(leaving.copies.containsKey(ship.id()), "both see it");
            // Just past their view distance: still seen, so as not to flicker at the edge.
            leaving.position = leaving.position.add(leaving.viewDistance + ShipSync.HYSTERESIS / 2, 0, 0);
            for (int t = 0; t < ShipSync.TRACK_TICKS; t++) {
                host.tick();
            }
            helper.assertTrue(leaving.received(ShipPayloads.Forget.class).isEmpty(), "still seen inside the margin");
            leaving.position = leaving.position.add(ShipSync.HYSTERESIS, 0, 0);
            for (int t = 0; t < ShipSync.TRACK_TICKS; t++) {
                host.tick();
            }
            helper.assertTrue(leaving.received(ShipPayloads.Forget.class).size() == 1, "forgotten beyond it");
            helper.assertTrue(!leaving.copies.containsKey(ship.id()), "the copy dropped");
            int poses = leaving.received(ShipPayloads.Poses.class).size();
            host.tick();
            helper.assertTrue(leaving.received(ShipPayloads.Poses.class).size() == poses, "no more poses");
            helper.assertTrue(host.remove(ship.id()), "removed");
            helper.assertTrue(staying.received(ShipPayloads.Forget.class).size() == 1, "a removed ship is forgotten");
            helper.assertTrue(host.sync().copyOf(ship.id()) == null, "the server's copy dropped");
        }
        helper.succeed();
    }

    @GameTest
    public void aClientThatAsksGetsTheShipAgain(GameTestHelper helper) {
        List<ShipSync.Viewer> viewers = new ArrayList<>();
        try (ShipHost host = ShipHost.forTest(helper.getLevel(), PLOTS.getAndAdd(16), () -> viewers)) {
            ShipRecord ship = ship(helper, host);
            Viewer viewer = new Viewer(helper.getLevel(), near(ship));
            Viewer other = new Viewer(helper.getLevel(), near(ship));
            viewers.add(viewer);
            viewers.add(other);
            host.tick();
            viewer.copies.get(ship.id()).set(5, 5, 5, Blocks.STONE.defaultBlockState()); // gone wrong
            host.sync().resync(viewer.id(), ship.id());
            helper.assertTrue(viewer.received(ShipPayloads.Start.class).size() == 2, "sent again");
            assertInSync(helper, viewer, host, ship);
            helper.assertTrue(other.received(ShipPayloads.Start.class).size() == 1,
                    "only to the one who asked, the server's copy being right");
            host.sync().resync(viewer.id(), ship.id());
            helper.assertTrue(viewer.received(ShipPayloads.Start.class).size() == 2,
                    "not again within " + ShipSync.RESYNC_TICKS + " ticks");
        }
        helper.succeed();
    }
}
```

In `mod/src/gametest/resources/fabric.mod.json`, after `"io.github.chabelabela.worldengine.gametest.ShipGameTests"` (which gets a comma), add `"io.github.chabelabela.worldengine.gametest.ShipSyncGameTests"`.

In `ShipGameTests`, the lost-ground test waits three server ticks for the ship's own ticket instead of forcing its chunks. Replace `aShipFallsOntoTheGroundAndComesToRest` with:

```java
    @GameTest
    public void aShipFallsOntoTheGroundAndComesToRest(GameTestHelper helper) {
        ShipHost host = host(helper);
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
        // Vanilla reports block changes only in ticking chunks: the ship's own ticket makes the chunks it needs
        // ticking from the next server tick.
        helper.runAfterDelay(3, () -> {
            try {
                for (int x = 0; x <= 4; x++) {
                    for (int z = 0; z <= 4; z++) {
                        set(helper, x, 0, z, Blocks.AIR.defaultBlockState());
                    }
                }
                for (int t = 0; t < 40; t++) {
                    host.tick();
                }
                ShipState fallen = host.latest(id);
                // It falls at least to the test area's shell, a block below the stone.
                helper.assertTrue(fallen != null && fallen.motion().y() < expected - 0.9,
                        "it falls once the ground is gone: " + fallen);
                helper.assertTrue(host.failure() == null, "physics runs: " + host.failure());
            } finally {
                host.close();
            }
            helper.succeed();
        });
    }
```

and remove its now unused imports of `net.minecraft.server.level.TicketType` and `net.minecraft.world.level.ChunkPos`.

- [ ] **Step 5: Run them.** Run: `cd mod && ./gradlew runGameTest`. Expected: all 37 GameTests pass.

- [ ] **Step 6: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine/ship mod/src/gametest
git commit -m "M2c: the server sends players the ships near them"
```

---

### Task 5: Meshes off the render thread

`ShipMesher.run` works from a snapshot of the ship's blocks, on a background thread:
- it lights the whole ship;
- then it meshes each 16×16×16 section that changed, or whose light changed, as vanilla meshes a chunk section. It uses vanilla's block and fluid renderers, with positions relative to the section, layer by layer;
- it sorts the translucent layer back to front from the camera.

`ShipSectionMesh` uploads one section's meshes on the render thread. It sorts its translucent indices again when the camera has moved a block.

**Files:**
- Create: `mod/src/main/java/…/client/ship/ShipBlockGetter.java`, `ShipMesher.java`, `ShipSectionMesh.java`

- [ ] **Step 1: What the mesher reads.** `mod/src/main/java/io/github/chabelabela/worldengine/client/ship/ShipBlockGetter.java`:

```java
package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;

/**
 * A ship's blocks in its own frame, as the block mesher reads them: from a snapshot of the client's copy, lit by
 * {@link ShipLight}, and tinted as the world is where the ship is. Air outside the ship. Safe off the render thread.
 */
final class ShipBlockGetter implements BlockAndTintGetter {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private final Long2ObjectMap<BlockState[]> sections;
    private final ShipLight light;
    private final ClientLevel level;
    private final BlockPos tintAt;
    private final CardinalLighting cardinalLighting;
    private final int minY;
    private final int height;

    /**
     * {@code sections} by {@link ShipCells} key; {@code tintAt}, the world block whose grass, foliage and water colours
     * the ship takes; {@code minY} and {@code height} bound the ship's frame.
     */
    ShipBlockGetter(Long2ObjectMap<BlockState[]> sections, ShipLight light, ClientLevel level, BlockPos tintAt,
            int minY, int height) {
        this.sections = sections;
        this.light = light;
        this.level = level;
        this.tintAt = tintAt;
        this.cardinalLighting = level.cardinalLighting();
        this.minY = minY;
        this.height = height;
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        BlockState[] section = sections.get(ShipCells.sectionOf(pos.getX(), pos.getY(), pos.getZ()));
        return section == null ? AIR : section[ShipCells.indexIn(pos.getX(), pos.getY(), pos.getZ())];
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        return getBlockState(pos).getFluidState();
    }

    @Override
    public BlockEntity getBlockEntity(BlockPos pos) {
        return null;
    }

    @Override
    public int getBrightness(LightLayer layer, BlockPos pos) {
        return layer == LightLayer.SKY ? light.sky(pos.getX(), pos.getY(), pos.getZ())
                : light.block(pos.getX(), pos.getY(), pos.getZ());
    }

    @Override
    public int getRawBrightness(BlockPos pos, int darkening) {
        return Math.max(light.block(pos.getX(), pos.getY(), pos.getZ()),
                light.sky(pos.getX(), pos.getY(), pos.getZ()) - darkening);
    }

    @Override
    public LevelLightEngine getLightEngine() {
        return LevelLightEngine.EMPTY;
    }

    @Override
    public CardinalLighting cardinalLighting() {
        return cardinalLighting;
    }

    @Override
    public int getBlockTint(BlockPos pos, ColorResolver resolver) {
        return level.getBlockTint(tintAt, resolver);
    }

    @Override
    public int getMinY() {
        return minY;
    }

    @Override
    public int getHeight() {
        return height;
    }
}
```

- [ ] **Step 2: The mesher.** `ShipMesher.java`:

```java
package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockModelLighter;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.joml.Vector3f;

/**
 * Builds a ship's meshes off the render thread: lights the whole ship ({@link ShipLight}), then meshes the 16x16x16
 * sections that changed, or whose light did, as vanilla meshes a chunk section: blocks and fluids, by layer, with
 * positions relative to the section, the translucent layer sorted back to front from the camera. Uploading them is
 * the render thread's ({@link ShipSectionMesh#upload}).
 */
final class ShipMesher {
    private ShipMesher() {
    }

    /** What models, colours and options meshes are made with; taken on the render thread. */
    record Settings(boolean ambientOcclusion, boolean cutoutLeaves, BlockStateModelSet blocks,
            FluidStateModelSet fluids, BlockColors colors) {
    }

    /**
     * One job: a snapshot of the ship's sections, those to mesh again (all of them with {@code all}), the world's
     * light around the ship, the light of the last job (null for none), where the camera is in the ship's frame, and
     * where the world tints it.
     */
    record Input(Long2ObjectMap<BlockState[]> sections, LongSet dirty, boolean all, int skyMax, int outsideBlock,
            ShipLight previousLight, Vector3f camera, ClientLevel level, BlockPos tintAt, int minY, int height,
            Settings settings) {
    }

    /** One section's meshes, by layer, not yet uploaded; the translucent one with its quads' centres for sorting. */
    static final class Built implements AutoCloseable {
        final Map<ChunkSectionLayer, MeshData> meshes = new EnumMap<>(ChunkSectionLayer.class);
        MeshData.SortState sort;
        private final Map<ChunkSectionLayer, ByteBufferBuilder> memory = new EnumMap<>(ChunkSectionLayer.class);
        private ByteBufferBuilder indexMemory;

        @Override
        public void close() {
            meshes.values().forEach(MeshData::close);
            meshes.clear();
            memory.values().forEach(ByteBufferBuilder::close);
            memory.clear();
            if (indexMemory != null) {
                indexMemory.close();
                indexMemory = null;
            }
        }
    }

    /** A job's result: the ship's new light, and the sections meshed again (empty when nothing in them is drawn). */
    record Output(ShipLight light, Long2ObjectMap<Built> sections) implements AutoCloseable {
        @Override
        public void close() {
            sections.values().forEach(Built::close);
        }
    }

    /** Runs one job; see the class documentation. */
    static Output run(Input in) {
        Long2ObjectMap<short[]> cells = new Long2ObjectOpenHashMap<>();
        for (Long2ObjectMap.Entry<BlockState[]> entry : in.sections.long2ObjectEntrySet()) {
            BlockState[] states = entry.getValue();
            short[] packed = new short[ShipCells.SECTION_BLOCKS];
            for (int i = 0; i < packed.length; i++) {
                BlockState state = states[i];
                packed[i] = ShipLight.cell(state.getLightDampening(), state.getLightEmission(),
                        state.propagatesSkylightDown());
            }
            cells.put(entry.getLongKey(), packed);
        }
        ShipLight light = ShipLight.compute(cells, in.skyMax, in.outsideBlock);
        LongSet keys = new LongOpenHashSet();
        if (in.all || in.previousLight == null) {
            keys.addAll(in.sections.keySet());
        } else {
            keys.addAll(in.dirty);
            for (long key : in.sections.keySet()) {
                if (!light.sameIn(in.previousLight, key)) {
                    addWithNeighbours(keys, key);
                }
            }
        }
        keys.retainAll(in.sections.keySet());
        ShipBlockGetter getter = new ShipBlockGetter(in.sections, light, in.level, in.tintAt, in.minY, in.height);
        ModelBlockRenderer blocks = new ModelBlockRenderer(in.settings.ambientOcclusion, true, in.settings.colors);
        FluidRenderer fluids = new FluidRenderer(in.settings.fluids);
        Long2ObjectMap<Built> built = new Long2ObjectOpenHashMap<>();
        BlockModelLighter.enableCaching();
        try {
            for (long key : keys) {
                built.put(key, mesh(in, key, getter, blocks, fluids));
            }
        } catch (RuntimeException | Error e) {
            built.values().forEach(Built::close);
            throw e;
        } finally {
            BlockModelLighter.clearCache();
        }
        return new Output(light, built);
    }

    /** {@code key} and the sections around it, whose blocks' faces and corners read its light. */
    private static void addWithNeighbours(LongSet keys, long key) {
        int x = ShipCells.x(key);
        int y = ShipCells.y(key);
        int z = ShipCells.z(key);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    keys.add(ShipCells.pack(x + dx, y + dy, z + dz));
                }
            }
        }
    }

    private static Built mesh(Input in, long key, ShipBlockGetter getter, ModelBlockRenderer blocks,
            FluidRenderer fluids) {
        Built built = new Built();
        Map<ChunkSectionLayer, BufferBuilder> builders = new EnumMap<>(ChunkSectionLayer.class);
        Function<ChunkSectionLayer, BufferBuilder> builderFor = layer -> builders.computeIfAbsent(layer, l -> {
            ByteBufferBuilder bytes = new ByteBufferBuilder(32 * 1024);
            built.memory.put(l, bytes);
            return new BufferBuilder(bytes, PrimitiveTopology.QUADS, l.vertexFormat());
        });
        BlockQuadOutput output = (x, y, z, quad, instance) ->
                builderFor.apply(quad.materialInfo().layer()).putBlockBakedQuad(x, y, z, quad, instance);
        BlockQuadOutput opaqueOutput = (x, y, z, quad, instance) ->
                builderFor.apply(ChunkSectionLayer.SOLID).putBlockBakedQuad(x, y, z, quad, instance);
        FluidRenderer.Output fluidOutput = builderFor::apply;
        BlockState[] states = in.sections.get(key);
        int ox = ShipCells.x(key) << 4;
        int oy = ShipCells.y(key) << 4;
        int oz = ShipCells.z(key) << 4;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        try {
            for (int i = 0; i < ShipCells.SECTION_BLOCKS; i++) {
                BlockState state = states[i];
                if (state.isAir()) {
                    continue;
                }
                int lx = i & 15;
                int ly = i >> 8;
                int lz = i >> 4 & 15;
                pos.set(ox + lx, oy + ly, oz + lz);
                FluidState fluid = state.getFluidState();
                if (!fluid.isEmpty()) {
                    fluids.tesselate(getter, pos, fluidOutput, state, fluid);
                }
                if (state.getRenderShape() == RenderShape.MODEL) {
                    blocks.tesselateBlock(
                            ModelBlockRenderer.forceOpaque(in.settings.cutoutLeaves, state) ? opaqueOutput : output,
                            lx, ly, lz, getter, pos, state, in.settings.blocks.get(state), state.getSeed(pos));
                }
            }
            for (Map.Entry<ChunkSectionLayer, BufferBuilder> entry : builders.entrySet()) {
                MeshData mesh = entry.getValue().build();
                if (mesh == null) {
                    continue;
                }
                if (entry.getKey() == ChunkSectionLayer.TRANSLUCENT) {
                    built.indexMemory = new ByteBufferBuilder(4 * 1024);
                    built.sort = mesh.sortQuads(built.indexMemory, VertexSorting.byDistance(in.camera.x - ox,
                            in.camera.y - oy, in.camera.z - oz));
                }
                built.meshes.put(entry.getKey(), mesh);
            }
        } catch (RuntimeException | Error e) {
            built.close();
            throw e;
        }
        return built;
    }
}
```

- [ ] **Step 3: A section on the GPU.** `ShipSectionMesh.java`:

```java
package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import java.nio.ByteBuffer;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.lwjgl.system.MemoryUtil;

/**
 * One 16x16x16 section of a ship on the GPU: a vertex buffer per layer, drawn with the sequential quad indices, and
 * for the translucent layer its own index buffer, sorted back to front from where the camera was in the ship's frame
 * and sorted again once the camera has moved {@link #RESORT_DISTANCE} blocks from there. Render thread only.
 */
final class ShipSectionMesh implements AutoCloseable {
    /** The translucent layer is sorted again once the camera is this far from where it was sorted from. */
    static final float RESORT_DISTANCE = 1.0F;

    private record Layer(GpuBuffer vertices, int indexCount) {
    }

    final long key;
    /** The section's corner in the ship's frame. */
    final int ox;
    final int oy;
    final int oz;
    private final Map<ChunkSectionLayer, Layer> layers = new EnumMap<>(ChunkSectionLayer.class);
    private MeshData.SortState sort;
    private GpuBuffer sortedIndices;
    private final Vector3f sortedFrom = new Vector3f();

    private ShipSectionMesh(long key) {
        this.key = key;
        this.ox = ShipCells.x(key) << 4;
        this.oy = ShipCells.y(key) << 4;
        this.oz = ShipCells.z(key) << 4;
    }

    /** Uploads {@code built}, meshed from {@code camera} (the ship's frame); null if it has nothing to draw. */
    static ShipSectionMesh upload(long key, ShipMesher.Built built, Vector3fc camera) {
        if (built.meshes.isEmpty()) {
            return null;
        }
        ShipSectionMesh mesh = new ShipSectionMesh(key);
        for (Map.Entry<ChunkSectionLayer, MeshData> entry : built.meshes.entrySet()) {
            ChunkSectionLayer layer = entry.getKey();
            MeshData data = entry.getValue();
            GpuBuffer vertices = RenderSystem.getDevice().createBuffer(
                    () -> "World Engine ship section " + layer.label(), GpuBuffer.USAGE_VERTEX, data.vertexBuffer());
            mesh.layers.put(layer, new Layer(vertices, data.drawState().indexCount()));
            if (layer == ChunkSectionLayer.TRANSLUCENT && data.indexBuffer() != null) {
                mesh.sort = built.sort;
                mesh.sortedIndices = RenderSystem.getDevice().createBuffer(
                        () -> "World Engine ship section sorted indices", GpuBuffer.USAGE_INDEX, data.indexBuffer());
                mesh.sortedFrom.set(camera);
            }
        }
        return mesh;
    }

    boolean has(ChunkSectionLayer layer) {
        return layers.containsKey(layer);
    }

    int indexCount(ChunkSectionLayer layer) {
        Layer l = layers.get(layer);
        return l == null ? 0 : l.indexCount;
    }

    /** How to draw {@code layer}, which this section {@link #has}. */
    StagedVertexBuffer.ExecuteInfo info(ChunkSectionLayer layer) {
        Layer l = layers.get(layer);
        if (layer == ChunkSectionLayer.TRANSLUCENT && sortedIndices != null) {
            return new StagedVertexBuffer.ExecuteInfo(l.vertices, sortedIndices, sort.indexType(), 0, 0, l.indexCount,
                    PrimitiveTopology.QUADS);
        }
        IndexType type = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).type();
        return new StagedVertexBuffer.ExecuteInfo(l.vertices, null, type, 0, 0, l.indexCount, PrimitiveTopology.QUADS);
    }

    /** True if the translucent layer should be sorted again for a camera at {@code camera} in the ship's frame. */
    boolean needsSort(Vector3fc camera) {
        return sort != null && sortedFrom.distanceSquared(camera) > RESORT_DISTANCE * RESORT_DISTANCE;
    }

    /** The squared distance from {@code camera} (the ship's frame) to the section's centre. */
    float distanceSquared(Vector3fc camera) {
        float dx = ox + 8 - camera.x();
        float dy = oy + 8 - camera.y();
        float dz = oz + 8 - camera.z();
        return dx * dx + dy * dy + dz * dz;
    }

    /** Sorts the translucent quads back to front from {@code camera}, in the ship's frame. */
    void sort(Vector3fc camera) {
        int indexCount = layers.get(ChunkSectionLayer.TRANSLUCENT).indexCount;
        ByteBuffer indices = MemoryUtil.memAlloc(indexCount * sort.indexType().bytes);
        try {
            sort.writeSortedIndexBuffer(indices,
                    VertexSorting.byDistance(camera.x() - ox, camera.y() - oy, camera.z() - oz));
            indices.flip();
            GpuBuffer next = RenderSystem.getDevice().createBuffer(
                    () -> "World Engine ship section sorted indices", GpuBuffer.USAGE_INDEX, indices);
            sortedIndices.close();
            sortedIndices = next;
            sortedFrom.set(camera);
        } finally {
            MemoryUtil.memFree(indices);
        }
    }

    @Override
    public void close() {
        layers.values().forEach(l -> l.vertices.close());
        layers.clear();
        if (sortedIndices != null) {
            sortedIndices.close();
            sortedIndices = null;
        }
        sort = null;
    }
}
```

- [ ] **Step 4: Compile.** Run: `cd mod && ./gradlew compileJava`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 5: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine/client/ship
git commit -m "M2c: ship meshes built off the render thread"
```

---

### Task 6: The client's ships

A `ClientShip` is complete once its sections have all arrived. From then on, every client tick:
- it takes its next pose;
- every half second, it samples the world's light around where it is drawn, only in columns whose light the client has. The client gets a chunk's light just after the chunk, and reads 0 until then. A new ship's first meshes wait up to half a second for that light, so it doesn't appear lit wrongly;
- it starts a meshing job when blocks or light changed and none is running.

A hash that doesn't match the server's, or a payload for a ship the client doesn't know, makes `ClientShips` ask for the ship again, at most once every two seconds per ship. Block entities are made on the client from their update tags, as chunk packets make them, at the plot. `ClientShips.hides` is what the mixins of Task 8 ask.

**Files:**
- Create: `mod/src/main/java/…/client/ship/ClientShip.java`, `ClientShips.java`

- [ ] **Step 1: One ship.** `mod/src/main/java/io/github/chabelabela/worldengine/client/ship/ClientShip.java`:

```java
package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.WorldEngineMod;
import io.github.chabelabela.worldengine.ship.sync.ShipCells;
import io.github.chabelabela.worldengine.ship.sync.ShipCopy;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.Util;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * One ship as a client sees it: its copy of the ship's blocks (filled by the server's start, sections and edits), where
 * the server says it is ({@link PoseTrack}), its meshes on the GPU, and its block entities. Meshing runs off the render
 * thread, one job at a time per ship ({@link ShipMesher}); everything else is on the render thread.
 */
final class ClientShip implements AutoCloseable {
    /**
     * The world's light around the ship is sampled this often, and a new ship's first meshes wait at most this long for
     * the world's light to be known there.
     */
    static final int LIGHT_TICKS = 10;

    final int id;
    private BlockPos anchor;
    private int[] min;
    private int[] max;
    final ShipCopy copy = new ShipCopy();
    final PoseTrack track = new PoseTrack();
    private int expectedSections;
    private long expectedHash;
    private int receivedSections;
    private boolean complete;
    private final Long2ObjectMap<ShipSectionMesh> meshes = new Long2ObjectOpenHashMap<>();
    private final LongSet dirty = new LongOpenHashSet();
    private boolean remeshAll = true;
    private boolean lightChanged;
    private CompletableFuture<ShipMesher.Output> job;
    private boolean jobWasAll;
    private Vector3f jobCamera;
    private ShipLight light;
    private int skyMax = 15;
    private int outsideBlock;
    private boolean lightSampled;
    private int unlitTicks;
    private boolean failed;
    private final Long2ObjectMap<BlockEntity> blockEntities = new Long2ObjectOpenHashMap<>();
    private final Map<BlockEntity, BlockEntityRenderState> renderStates = new IdentityHashMap<>();

    ClientShip(int id) {
        this.id = id;
    }

    /** The server starts sending the ship (again): its copy is refilled; its meshes stay until the new ones are ready. */
    void start(ShipPayloads.Start start) {
        anchor = start.anchor();
        min = start.min().clone();
        max = start.max().clone();
        expectedSections = start.sections();
        expectedHash = start.hash();
        receivedSections = 0;
        copy.clear();
        blockEntities.clear();
        renderStates.clear();
        complete = expectedSections == 0;
        remeshAll = true;
        failed = false;
    }

    /** Some of the ship's sections; true if the copy is complete but doesn't match the server's hash. */
    boolean sections(ShipPayloads.Sections sections, ClientLevel level) {
        for (ShipPayloads.Section section : sections.sections()) {
            copy.apply(section);
            receivedSections++;
            int ox = ShipCells.x(section.key()) << 4;
            int oy = ShipCells.y(section.key()) << 4;
            int oz = ShipCells.z(section.key()) << 4;
            for (ShipPayloads.BlockEntityTag be : section.blockEntities()) {
                int i = be.index();
                refreshBlockEntity(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15), level);
            }
        }
        remeshAll = true;
        failed = false;
        if (!complete && receivedSections >= expectedSections) {
            complete = true;
            return copy.hash() != expectedHash;
        }
        return false;
    }

    /** Blocks of the ship changed; true if the copy no longer matches the server's hash. */
    boolean edits(ShipPayloads.Edits edits, ClientLevel level) {
        copy.apply(edits);
        for (long pos : edits.positions()) {
            int x = ShipCells.x(pos);
            int y = ShipCells.y(pos);
            int z = ShipCells.z(pos);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        dirty.add(ShipCells.sectionOf(x + dx, y + dy, z + dz));
                    }
                }
            }
            refreshBlockEntity(x, y, z, level);
        }
        failed = false;
        return complete && copy.hash() != edits.hash();
    }

    /** Makes the client block entity at (x, y, z) of the ship's frame match the copy's block and tag. */
    private void refreshBlockEntity(int x, int y, int z, ClientLevel level) {
        long key = ShipCells.pack(x, y, z);
        BlockEntity old = blockEntities.remove(key);
        if (old != null) {
            renderStates.remove(old);
        }
        BlockState state = copy.get(x, y, z);
        CompoundTag tag = copy.blockEntity(key);
        if (level == null || anchor == null || !state.hasBlockEntity()
                || !(state.getBlock() instanceof EntityBlock block)) {
            return;
        }
        // At its plot position, so that renderers which look at neighbours (a double chest) find the plot's.
        BlockEntity be = block.newBlockEntity(anchor.offset(x, y, z), state);
        if (be == null) {
            return;
        }
        be.setLevel(level);
        if (tag != null) {
            try {
                be.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
            } catch (RuntimeException e) {
                WorldEngineMod.LOGGER.warn("Ship {}: could not load the block entity at {} {} {}", id, x, y, z, e);
            }
        }
        blockEntities.put(key, be);
    }

    /** One client tick: the next pose, the world's light, and meshing. */
    void tick(ClientLevel level, long tick, ShipMesher.Settings settings, Vector3d camera) {
        track.tick();
        if (!lightSampled || tick % LIGHT_TICKS == 0) {
            sampleLight(level);
        }
        if (job != null && job.isDone()) {
            try {
                take(job.join());
            } catch (RuntimeException e) {
                WorldEngineMod.LOGGER.error("Ship {}: meshing failed; it is drawn again when it changes", id, e);
                failed = true;
            }
            job = null;
        }
        boolean lightKnown = lightSampled || ++unlitTicks > LIGHT_TICKS;
        if (job == null && lightKnown && complete && !failed && track.hasPose()
                && (remeshAll || lightChanged || !dirty.isEmpty())) {
            startJob(level, settings, camera);
        }
    }

    /**
     * The world's sky light just above the ship's box, and its block light around it, as the ship's light outside. Only
     * chunks whose light the client has count (it gets a chunk's light just after the chunk); with none, the last light
     * stays.
     */
    private void sampleLight(ClientLevel level) {
        PoseTrack.Pose pose = track.at(1.0F);
        if (pose == null || min == null) {
            return;
        }
        double[] box = worldBox(pose);
        int sky = -1;
        int block = -1;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i <= 2; i++) {
            for (int k = 0; k <= 2; k++) {
                double x = box[0] + (box[3] - box[0]) * i / 2;
                double z = box[2] + (box[5] - box[2]) * k / 2;
                pos.set(x, box[4] + 1, z);
                if (lit(level, pos)) {
                    sky = Math.max(sky, level.getBrightness(LightLayer.SKY, pos));
                }
                for (int j = 0; j <= 2; j++) {
                    pos.set(x, box[1] + (box[4] - box[1]) * j / 2, z);
                    if (lit(level, pos)) {
                        block = Math.max(block, level.getBrightness(LightLayer.BLOCK, pos));
                    }
                }
            }
        }
        if (sky >= 0) {
            lightSampled = true;
        }
        if (sky >= 0 && sky != skyMax) {
            skyMax = sky;
            lightChanged = true;
        }
        if (block >= 0 && block != outsideBlock) {
            outsideBlock = block;
            lightChanged = true;
        }
    }

    /** Whether the client has the world's light at {@code pos}. */
    private static boolean lit(ClientLevel level, BlockPos pos) {
        int x = SectionPos.blockToSectionCoord(pos.getX());
        int z = SectionPos.blockToSectionCoord(pos.getZ());
        return level.getChunkSource().hasChunk(x, z)
                && level.getLightEngine().lightOnInColumn(SectionPos.getZeroNode(x, z));
    }

    /** The world box (min x, y, z, max x, y, z) of the ship's blocks at {@code pose}. */
    double[] worldBox(PoseTrack.Pose pose) {
        Quaterniond q = new Quaterniond(pose.qx(), pose.qy(), pose.qz(), pose.qw());
        double[] box = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE,
            -Double.MAX_VALUE};
        Vector3d corner = new Vector3d();
        for (int c = 0; c < 8; c++) {
            corner.set((c & 1) == 0 ? min[0] : max[0] + 1, (c & 2) == 0 ? min[1] : max[1] + 1,
                    (c & 4) == 0 ? min[2] : max[2] + 1);
            q.transform(corner).add(pose.x(), pose.y(), pose.z());
            box[0] = Math.min(box[0], corner.x);
            box[1] = Math.min(box[1], corner.y);
            box[2] = Math.min(box[2], corner.z);
            box[3] = Math.max(box[3], corner.x);
            box[4] = Math.max(box[4], corner.y);
            box[5] = Math.max(box[5], corner.z);
        }
        return box;
    }

    /** Where {@code world} is in the ship's frame at {@code pose}. */
    static Vector3d toShip(PoseTrack.Pose pose, Vector3d world) {
        Vector3d local = new Vector3d(world).sub(pose.x(), pose.y(), pose.z());
        return new Quaterniond(pose.qx(), pose.qy(), pose.qz(), pose.qw()).conjugate().transform(local);
    }

    private void startJob(ClientLevel level, ShipMesher.Settings settings, Vector3d camera) {
        PoseTrack.Pose pose = track.at(1.0F);
        Vector3d local = toShip(pose, camera);
        double[] box = worldBox(pose);
        BlockPos tintAt = BlockPos.containing((box[0] + box[3]) / 2, (box[1] + box[4]) / 2, (box[2] + box[5]) / 2);
        int minY = (Math.floorDiv(min[1], 16) - 1) * 16;
        int height = (Math.floorDiv(max[1], 16) + 2) * 16 - minY;
        jobCamera = new Vector3f((float) local.x, (float) local.y, (float) local.z);
        jobWasAll = remeshAll;
        ShipMesher.Input input = new ShipMesher.Input(copy.sections(), new LongOpenHashSet(dirty), remeshAll, skyMax,
                outsideBlock, light, jobCamera, level, tintAt, minY, height, settings);
        dirty.clear();
        remeshAll = false;
        lightChanged = false;
        job = CompletableFuture.supplyAsync(() -> ShipMesher.run(input), Util.backgroundExecutor());
    }

    /** Uploads a finished job's meshes, replacing the sections it meshed (all of them, if it meshed all). */
    private void take(ShipMesher.Output output) {
        try (output) {
            if (jobWasAll) {
                meshes.long2ObjectEntrySet().removeIf(entry -> {
                    if (output.sections().containsKey(entry.getLongKey())) {
                        return false;
                    }
                    entry.getValue().close();
                    return true;
                });
            }
            for (Long2ObjectMap.Entry<ShipMesher.Built> entry : output.sections().long2ObjectEntrySet()) {
                ShipSectionMesh old = meshes.remove(entry.getLongKey());
                if (old != null) {
                    old.close();
                }
                ShipSectionMesh mesh = ShipSectionMesh.upload(entry.getLongKey(), entry.getValue(), jobCamera);
                if (mesh != null) {
                    meshes.put(entry.getLongKey(), mesh);
                }
            }
            light = output.light();
        }
    }

    /** Every model, colour and option is to be meshed again with. */
    void remeshAll() {
        remeshAll = true;
        failed = false;
    }

    BlockPos anchor() {
        return anchor;
    }

    boolean complete() {
        return complete;
    }

    /** The ship's light from the last finished mesh, or null before it. */
    ShipLight light() {
        return light;
    }

    Collection<ShipSectionMesh> meshes() {
        return meshes.values();
    }

    /** True while a meshing job runs or is waiting to start. */
    boolean meshing() {
        return job != null || remeshAll || lightChanged || !dirty.isEmpty();
    }

    Long2ObjectMap<BlockEntity> blockEntities() {
        return blockEntities;
    }

    /** The render state kept for {@code be}, made with {@code create} the first time. */
    BlockEntityRenderState renderState(BlockEntity be, java.util.function.Supplier<BlockEntityRenderState> create) {
        return renderStates.computeIfAbsent(be, b -> create.get());
    }

    @Override
    public void close() {
        meshes.values().forEach(ShipSectionMesh::close);
        meshes.clear();
        if (job != null) {
            job.thenAccept(ShipMesher.Output::close);
            job = null;
        }
        blockEntities.clear();
        renderStates.clear();
    }
}
```

- [ ] **Step 2: All of them.** `ClientShips.java`:

```java
package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.level.UniverseTime;
import io.github.chabelabela.worldengine.ship.Shipyard;
import io.github.chabelabela.worldengine.ship.sync.PoseCodec;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.Collection;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.joml.Vector3d;

/**
 * The ships this client has been sent, by id: it takes the server's {@link ShipPayloads}, keeps each ship's
 * {@link ClientShip} up to date every client tick, and asks the server for a ship again when its copy has gone wrong.
 * Everything is forgotten when the client leaves the level. Render thread only, except {@link #hides}.
 */
public final class ClientShips {
    /** A ship is asked for again at most this often. */
    static final int RESYNC_TICKS = 40;

    private static final Int2ObjectMap<ClientShip> SHIPS = new Int2ObjectOpenHashMap<>();
    private static final Int2LongMap LAST_RESYNC = new Int2LongOpenHashMap();
    private static ClientLevel level;
    private static ShipMesher.Settings settings;
    private static long ticks;
    /** True while the client is in a World Engine universe: its shipyard is then not drawn as terrain. */
    private static volatile boolean universe;

    private ClientShips() {
    }

    /** Registers the payload handlers and the client tick. Call once, from the client initializer. */
    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Start.TYPE, (payload, context) -> start(payload));
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Sections.TYPE,
                (payload, context) -> sections(payload));
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Edits.TYPE, (payload, context) -> edits(payload));
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Poses.TYPE, (payload, context) -> poses(payload));
        ClientPlayNetworking.registerGlobalReceiver(ShipPayloads.Forget.TYPE, (payload, context) -> forget(payload));
        ClientTickEvents.END_CLIENT_TICK.register(ClientShips::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
    }

    /**
     * True if the block column (x, z) is in the shipyard of the universe level the client is in: ship plots are drawn
     * as ships, never as terrain. Any thread.
     */
    public static boolean hides(int x, int z) {
        return universe && x >= Shipyard.ORIGIN_X && Shipyard.plotAt(x, z) >= 0;
    }

    /** The ships known to this client. */
    static Collection<ClientShip> all() {
        return SHIPS.values();
    }

    /** For tests: the ids of the ships this client has. */
    public static int[] ids() {
        return SHIPS.keySet().toIntArray();
    }

    /**
     * For tests: ship {@code id}'s copy's hash, or empty if the client doesn't have it complete, meshed and drawable.
     */
    public static java.util.OptionalLong drawnHash(int id) {
        ClientShip ship = SHIPS.get(id);
        if (ship == null || !ship.complete() || ship.meshing() || !ship.track.hasPose()) {
            return java.util.OptionalLong.empty();
        }
        return java.util.OptionalLong.of(ship.copy.hash());
    }

    /** For tests: how many of ship {@code id}'s sections have meshes on the GPU (0 for no such ship). */
    public static int meshedSections(int id) {
        ClientShip ship = SHIPS.get(id);
        return ship == null ? 0 : ship.meshes().size();
    }

    /** Forgets the ships if the client has changed level, and returns the level (null for none). */
    private static ClientLevel currentLevel() {
        ClientLevel now = Minecraft.getInstance().level;
        if (now != level) {
            clear();
            level = now;
            universe = now != null && UniverseTime.isUniverse(now);
        }
        return now;
    }

    private static void start(ShipPayloads.Start start) {
        if (currentLevel() == null) {
            return;
        }
        SHIPS.computeIfAbsent(start.id(), ClientShip::new).start(start);
    }

    private static void sections(ShipPayloads.Sections sections) {
        ClientLevel now = currentLevel();
        ClientShip ship = SHIPS.get(sections.id());
        if (ship == null) {
            resync(sections.id());
        } else if (ship.sections(sections, now)) {
            resync(sections.id());
        }
    }

    private static void edits(ShipPayloads.Edits edits) {
        ClientLevel now = currentLevel();
        ClientShip ship = SHIPS.get(edits.id());
        if (ship == null) {
            resync(edits.id());
        } else if (ship.edits(edits, now)) {
            resync(edits.id());
        }
    }

    private static void poses(ShipPayloads.Poses poses) {
        currentLevel();
        for (int i = 0; i < poses.ids().length; i++) {
            int id = poses.ids()[i];
            ClientShip ship = SHIPS.get(id);
            if (ship == null) {
                resync(id);
                continue;
            }
            double[] q = PoseCodec.unpack(poses.rotations()[i]);
            ship.track.add(new PoseTrack.Pose(poses.tick(), poses.positions()[3 * i], poses.positions()[3 * i + 1],
                    poses.positions()[3 * i + 2], q[0], q[1], q[2], q[3]));
        }
    }

    private static void forget(ShipPayloads.Forget forget) {
        currentLevel();
        ClientShip ship = SHIPS.remove(forget.id());
        if (ship != null) {
            ship.close();
        }
    }

    /** Asks the server for ship {@code id} again, at most once every {@link #RESYNC_TICKS} ticks. */
    private static void resync(int id) {
        if (LAST_RESYNC.containsKey(id) && ticks - LAST_RESYNC.get(id) < RESYNC_TICKS) {
            return;
        }
        LAST_RESYNC.put(id, ticks);
        if (ClientPlayNetworking.canSend(ShipPayloads.Resync.TYPE)) {
            ClientPlayNetworking.send(new ShipPayloads.Resync(id));
        }
    }

    private static void tick(Minecraft minecraft) {
        ClientLevel now = currentLevel();
        ticks++;
        if (now == null || SHIPS.isEmpty()) {
            return;
        }
        ShipMesher.Settings current = new ShipMesher.Settings(minecraft.options.ambientOcclusion().get(),
                minecraft.options.cutoutLeaves().get(), minecraft.getModelManager().getBlockStateModelSet(),
                minecraft.getModelManager().getFluidStateModelSet(), minecraft.getBlockColors());
        if (!current.equals(settings)) {
            settings = current;
            SHIPS.values().forEach(ClientShip::remeshAll);
        }
        Vector3d camera = new Vector3d(minecraft.gameRenderer.mainCamera().position().x,
                minecraft.gameRenderer.mainCamera().position().y, minecraft.gameRenderer.mainCamera().position().z);
        for (ClientShip ship : SHIPS.values()) {
            ship.tick(now, ticks, settings, camera);
        }
    }

    private static void clear() {
        SHIPS.values().forEach(ClientShip::close);
        SHIPS.clear();
        LAST_RESYNC.clear();
    }
}
```

- [ ] **Step 3: Compile.** Run: `cd mod && ./gradlew compileJava`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine/client/ship
git commit -m "M2c: the client's ships"
```

---

### Task 7: The renderer

`ShipRenderer` is a Fabric feature renderer. Each frame, while the level's submits are collected (`LevelRenderEvents.COLLECT_SUBMITS`), every ship with meshes is placed at its interpolated pose and goes to `submitCustom`:
- once to the solid phase;
- and, if it has translucent blocks, once to the translucent phase, which orders it by distance among other translucent things.

Its block entities go through their own renderers, at the ship's pose and in its light. When its groups are prepared, the renderer:
- writes a model-view transform per section;
- copies vanilla's prepared moving-block render type with that transform.

When its groups are executed, it draws from the sections' own buffers, through vanilla's OIT path when the stage asks for it.

**Files:**
- Create: `mod/src/main/java/…/client/ship/ShipRenderer.java`, `mod/src/main/java/…/client/WorldEngineClient.java`
- Modify: `mod/src/main/resources/fabric.mod.json`

- [ ] **Step 1: The renderer.** `mod/src/main/java/io/github/chabelabela/worldengine/client/ship/ShipRenderer.java`:

```java
package io.github.chabelabela.worldengine.client.ship;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.FeatureRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.SubmitRenderPhases;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.FeatureRenderer;
import net.minecraft.client.renderer.feature.FeatureRendererType;
import net.minecraft.client.renderer.feature.submit.TranslucentSubmit;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Draws the client's ships (ADR 0001's E3 renderer, made a feature renderer): each frame, every ship with meshes is
 * placed at its interpolated pose, its sections outside the view are dropped, and it is submitted to vanilla's solid
 * phase (solid and cutout layers) and, if it has translucent blocks, to its translucent phase, where vanilla orders it
 * among other translucent things by distance (or draws it with order-independent transparency). Its block entities
 * are submitted through their own renderers, at the ship's pose and in the ship's light.
 *
 * <p>Sections are drawn with vanilla's moving-block pipelines from their own GPU buffers ({@link ShipSectionMesh});
 * only a model-view transform per section is written each frame. Translucent sections are sorted again, nearest
 * first, at most {@link #RESORTS_PER_FRAME} a frame.
 */
public final class ShipRenderer implements FeatureRenderer<ShipRenderer.Submit> {
    public static final FeatureRendererType<Submit> TYPE = FeatureRendererType.create("World Engine ship");
    /** Translucent sections sorted again per frame, at most. */
    static final int RESORTS_PER_FRAME = 16;
    /** Half a section's diagonal: a section, however turned, fits in a cube this far around its centre. */
    private static final double SECTION_RADIUS = 8 * Math.sqrt(3);
    private static final ChunkSectionLayer[] OPAQUE_LAYERS = {ChunkSectionLayer.SOLID, ChunkSectionLayer.CUTOUT};
    private static final ChunkSectionLayer[] TRANSLUCENT_LAYERS = {ChunkSectionLayer.TRANSLUCENT};

    /**
     * One ship in one phase: its pose (the ship's frame to the world, relative to the camera), the camera in the
     * ship's frame, and its sections in view.
     */
    public record Submit(Matrix4f pose, Vector3f camera, List<ShipSectionMesh> sections, boolean translucent,
            float distanceToCameraSq) implements TranslucentSubmit {
        @Override
        public FeatureRendererType<Submit> featureType() {
            return TYPE;
        }
    }

    private record Draw(PreparedRenderType type, ShipSectionMesh mesh, ChunkSectionLayer layer) {
    }

    private final List<List<Draw>> groups = new ArrayList<>();
    private int resorts;

    /** Registers the renderer and its submissions. Call once, from the client initializer. */
    public static void register() {
        FeatureRendererRegistry.register(TYPE, ShipRenderer::new);
        LevelRenderEvents.COLLECT_SUBMITS.register(ShipRenderer::collect);
    }

    /** Submits every ship in view, and its block entities. */
    private static void collect(LevelRenderContext context) {
        CameraRenderState camera = context.levelState().cameraRenderState;
        float partialTick = context.levelState().worldPartialTicks;
        Vec3 cam = camera.pos;
        SubmitNodeCollector collector = context.submitNodeCollector();
        for (ClientShip ship : ClientShips.all()) {
            PoseTrack.Pose pose = ship.track.at(partialTick);
            if (pose == null || ship.meshes().isEmpty() && ship.blockEntities().isEmpty()) {
                continue;
            }
            Quaterniond rotation = new Quaterniond(pose.qx(), pose.qy(), pose.qz(), pose.qw());
            Matrix4f matrix = new Matrix4f()
                    .translate((float) (pose.x() - cam.x), (float) (pose.y() - cam.y), (float) (pose.z() - cam.z))
                    .rotate(new Quaternionf(rotation));
            Vector3d local = ClientShip.toShip(pose, new Vector3d(cam.x, cam.y, cam.z));
            Vector3f camLocal = new Vector3f((float) local.x, (float) local.y, (float) local.z);
            List<ShipSectionMesh> visible = new ArrayList<>();
            boolean translucent = false;
            Vector3d centre = new Vector3d();
            for (ShipSectionMesh mesh : ship.meshes()) {
                rotation.transform(centre.set(mesh.ox + 8, mesh.oy + 8, mesh.oz + 8)).add(pose.x(), pose.y(),
                        pose.z());
                if (camera.cullFrustum.isVisible(new AABB(centre.x - SECTION_RADIUS, centre.y - SECTION_RADIUS,
                        centre.z - SECTION_RADIUS, centre.x + SECTION_RADIUS, centre.y + SECTION_RADIUS,
                        centre.z + SECTION_RADIUS))) {
                    visible.add(mesh);
                    translucent |= mesh.has(ChunkSectionLayer.TRANSLUCENT);
                }
            }
            if (!visible.isEmpty()) {
                collector.submitCustom(SubmitRenderPhases.SOLID, new Submit(matrix, camLocal, visible, false, 0));
                if (translucent) {
                    double[] box = ship.worldBox(pose);
                    double dx = (box[0] + box[3]) / 2 - cam.x;
                    double dy = (box[1] + box[4]) / 2 - cam.y;
                    double dz = (box[2] + box[5]) / 2 - cam.z;
                    collector.submitCustom(SubmitRenderPhases.TRANSLUCENT_BLOCKS_AND_ITEMS,
                            new Submit(matrix, camLocal, visible, true, (float) (dx * dx + dy * dy + dz * dz)));
                }
            }
            submitBlockEntities(ship, pose, rotation, matrix, local, camera, partialTick, collector);
        }
    }

    private static void submitBlockEntities(ClientShip ship, PoseTrack.Pose pose, Quaterniond rotation,
            Matrix4f matrix, Vector3d camLocal, CameraRenderState camera, float partialTick,
            SubmitNodeCollector collector) {
        ShipLight light = ship.light();
        BlockPos anchor = ship.anchor();
        if (light == null || anchor == null || ship.blockEntities().isEmpty()) {
            return;
        }
        BlockEntityRenderDispatcher dispatcher = Minecraft.getInstance().getBlockEntityRenderDispatcher();
        // The camera where it is in the ship's frame, as if the ship were in its plot: for renderers' distance checks.
        Vec3 cameraAtPlot = new Vec3(anchor.getX() + camLocal.x, anchor.getY() + camLocal.y,
                anchor.getZ() + camLocal.z);
        PoseStack poseStack = new PoseStack();
        Vector3d centre = new Vector3d();
        for (BlockEntity be : ship.blockEntities().values()) {
            BlockPos at = be.getBlockPos();
            int x = at.getX() - anchor.getX();
            int y = at.getY() - anchor.getY();
            int z = at.getZ() - anchor.getZ();
            rotation.transform(centre.set(x + 0.5, y + 0.5, z + 0.5)).add(pose.x(), pose.y(), pose.z());
            if (!camera.cullFrustum.isVisible(new AABB(centre.x - 1, centre.y - 1, centre.z - 1, centre.x + 1,
                    centre.y + 1, centre.z + 1))) {
                continue;
            }
            BlockEntityRenderState state = extract(dispatcher, ship, be, partialTick, cameraAtPlot);
            if (state == null) {
                continue;
            }
            int emission = be.getBlockState().getLightEmission();
            state.lightCoords = LightCoordsUtil.pack(Math.max(light.block(x, y, z), emission), light.sky(x, y, z));
            poseStack.pushPose();
            poseStack.mulPose(matrix);
            poseStack.translate(x, y, z);
            dispatcher.submit(state, poseStack, collector, camera);
            poseStack.popPose();
        }
    }

    /** {@code be}'s render state this frame, or null if it has no renderer or is too far to draw. */
    @SuppressWarnings("unchecked")
    private static <E extends BlockEntity, S extends BlockEntityRenderState> S extract(
            BlockEntityRenderDispatcher dispatcher, ClientShip ship, E be, float partialTick, Vec3 cameraAtPlot) {
        BlockEntityRenderer<E, S> renderer = dispatcher.getRenderer(be);
        if (renderer == null || !be.getType().isValid(be.getBlockState()) || !renderer.shouldRender(be, cameraAtPlot)) {
            return null;
        }
        S state = (S) ship.renderState(be, renderer::createRenderState);
        renderer.extractRenderState(be, state, partialTick, cameraAtPlot, null);
        return state;
    }

    @Override
    public void beginPrepare(FeatureFrameContext context) {
        resorts = 0;
    }

    @Override
    public void prepareGroup(FeatureFrameContext context, List<Submit> submits, boolean strictlyOrdered) {
        Map<ChunkSectionLayer, PreparedRenderType> prepared = new EnumMap<>(ChunkSectionLayer.class);
        Matrix4f view = RenderSystem.getModelViewMatrixCopy();
        boolean oit = Minecraft.getInstance().gameRenderer.useImprovedTransparency();
        List<Draw> draws = new ArrayList<>();
        for (Submit submit : submits) {
            List<ShipSectionMesh> sections = submit.sections;
            if (submit.translucent) {
                sections = new ArrayList<>(sections);
                Vector3f camera = submit.camera;
                sections.sort(Comparator.comparingDouble((ShipSectionMesh mesh) -> mesh.distanceSquared(camera)));
                if (!oit) {
                    for (ShipSectionMesh mesh : sections) {
                        if (resorts < RESORTS_PER_FRAME && mesh.needsSort(camera)) {
                            mesh.sort(camera);
                            resorts++;
                        }
                    }
                }
                sections = sections.reversed(); // back to front
            }
            for (ShipSectionMesh mesh : sections) {
                for (ChunkSectionLayer layer : submit.translucent ? TRANSLUCENT_LAYERS : OPAQUE_LAYERS) {
                    if (!mesh.has(layer)) {
                        continue;
                    }
                    PreparedRenderType base = prepared.computeIfAbsent(layer, l -> renderType(l).prepare());
                    GpuBufferSlice transform = RenderSystem.getDynamicUniforms().writeTransform(
                            new Matrix4f(view).mul(submit.pose).translate(mesh.ox, mesh.oy, mesh.oz));
                    draws.add(new Draw(new PreparedRenderType(base.name(), base.pipeline(), base.oitPipelineSet(),
                            transform, base.scissorState(), base.textures()), mesh, layer));
                    RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).requestIndexCount(mesh.indexCount(layer));
                }
            }
        }
        groups.add(draws);
    }

    private static RenderType renderType(ChunkSectionLayer layer) {
        return switch (layer) {
            case SOLID -> RenderTypes.solidMovingBlock();
            case CUTOUT -> RenderTypes.cutoutMovingBlock();
            case TRANSLUCENT -> RenderTypes.translucentMovingBlock();
        };
    }

    @Override
    public void executeGroup(FeatureFrameContext context, OitStage stage, RenderPass renderPass, int groupIndex,
            List<Submit> submits, boolean strictlyOrdered) {
        for (Draw draw : groups.get(groupIndex)) {
            if (stage != null) {
                draw.type.drawFromBufferOit(draw.mesh.info(draw.layer), stage, renderPass);
            } else {
                draw.type.drawFromBuffer(draw.mesh.info(draw.layer), renderPass);
            }
        }
    }

    @Override
    public void finishExecute(FeatureFrameContext context) {
        groups.clear();
    }
}
```

- [ ] **Step 2: The client entrypoint.** `mod/src/main/java/io/github/chabelabela/worldengine/client/WorldEngineClient.java`:

```java
package io.github.chabelabela.worldengine.client;

import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.client.ship.ShipRenderer;
import net.fabricmc.api.ClientModInitializer;

/** World Engine on the client: ships the server sends are kept ({@link ClientShips}) and drawn ({@link ShipRenderer}). */
public final class WorldEngineClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientShips.register();
        ShipRenderer.register();
    }
}
```

In `mod/src/main/resources/fabric.mod.json`, the `"main"` entrypoint's list gets a `"client"` one after it:

```json
    "main": [
      "io.github.chabelabela.worldengine.WorldEngineMod"
    ],
    "client": [
      "io.github.chabelabela.worldengine.client.WorldEngineClient"
    ]
```

- [ ] **Step 3: Compile.** Run: `cd mod && ./gradlew compileJava`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine/client mod/src/main/resources/fabric.mod.json
git commit -m "M2c: the ship renderer"
```

---

### Task 8: Plots aren't terrain

A ship is drawn where it is, so its blocks in the plot must not be drawn too. Both chunk meshers read blocks through one method each, which now gives air in the universe's shipyard:
- vanilla's `RenderSectionRegion`;
- Sodium's `LevelSlice`. Its mixin is `@Pseudo` and optional, so it is skipped when Sodium isn't installed.

**Files:**
- Create: `mod/src/main/java/…/mixin/client/RenderSectionRegionMixin.java`, `SodiumLevelSliceMixin.java`
- Modify: `mod/src/main/resources/worldengine.mixins.json`

- [ ] **Step 1: Vanilla.** `mod/src/main/java/io/github/chabelabela/worldengine/mixin/client/RenderSectionRegionMixin.java`:

```java
package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Vanilla's chunk mesher sees the universe's shipyard as air: ships are drawn where they are, not in their plots. */
@Mixin(RenderSectionRegion.class)
abstract class RenderSectionRegionMixin {
    @ModifyReturnValue(method = "getBlockState", at = @At("RETURN"))
    private BlockState worldengine$hideShipyard(BlockState state, BlockPos pos) {
        return ClientShips.hides(pos.getX(), pos.getZ()) ? Blocks.AIR.defaultBlockState() : state;
    }

    @ModifyReturnValue(method = "getFluidState", at = @At("RETURN"))
    private FluidState worldengine$hideShipyardFluids(FluidState state, BlockPos pos) {
        return ClientShips.hides(pos.getX(), pos.getZ()) ? Fluids.EMPTY.defaultFluidState() : state;
    }
}
```

- [ ] **Step 2: Sodium.** `SodiumLevelSliceMixin.java`:

```java
package io.github.chabelabela.worldengine.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.chabelabela.worldengine.client.ship.ClientShips;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Sodium's chunk mesher, when Sodium is installed, sees the universe's shipyard as air too
 * ({@link RenderSectionRegionMixin}). Its slice reads every block, fluids included, through this method.
 */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.world.LevelSlice")
abstract class SodiumLevelSliceMixin {
    @ModifyReturnValue(method = "getBlockState(III)Lnet/minecraft/world/level/block/state/BlockState;",
            at = @At("RETURN"), require = 0)
    private BlockState worldengine$hideShipyard(BlockState state, int x, int y, int z) {
        return ClientShips.hides(x, z) ? Blocks.AIR.defaultBlockState() : state;
    }
}
```

- [ ] **Step 3: List them.** In `mod/src/main/resources/worldengine.mixins.json`, the `"client"` list becomes:

```json
  "client": [
    "client.RenderSectionRegionMixin",
    "client.SkyRendererMixin",
    "client.SodiumLevelSliceMixin"
  ],
```

- [ ] **Step 4: Compile.** Run: `cd mod && ./gradlew compileJava`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 5: Commit.**

```bash
git add mod/src/main/java/io/github/chabelabela/worldengine/mixin/client mod/src/main/resources/worldengine.mixins.json
git commit -m "M2c: ship plots aren't drawn as terrain"
```

---

### Task 9: A client GameTest that watches ships

The test builds on the ground a little south of spawn, after teleporting there so that the chunks are loaded, and assembles the structure. Each step waits until the client draws a copy whose hash is the server's (after an edit, the server's copy must change first). It then counts gold pixels in the screenshot:
- before assembly;
- after assembly, where the structure was;
- at the plot, where none should be drawn, though the client has the plot's blocks;
- back at the ship, which must be drawn and lit again.

The screenshots are for a person too; CI uploads them.

**Files:**
- Create: `mod/src/gametest/java/…/gametest/client/ShipClientGameTest.java`
- Modify: `mod/src/gametest/resources/fabric.mod.json`

- [ ] **Step 1: The test.** `ShipClientGameTest.java`:

```java
package io.github.chabelabela.worldengine.gametest.client;

import io.github.chabelabela.worldengine.client.ship.ClientShips;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import io.github.chabelabela.worldengine.ship.sync.ShipCopy;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.OptionalLong;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Ships in a real client (M2c): a gold structure is built on the ground of a World Engine world and assembled, and
 * the test checks that the client gets a copy that matches the server's, that the ship is drawn where the structure
 * was (screenshots, counting gold pixels), that an edit in its plot reaches the client, that its plot is not drawn as
 * terrain, and that a ship comes back, lit, to a player who returns. A second ship is dropped beside the first to fall
 * and tip over onto it. The screenshots are also for a person to look at (CI uploads them).
 * Runs with {@code ./gradlew runClientGameTest}; it needs a display (CI uses a virtual one).
 */
public class ShipClientGameTest implements FabricClientGameTest {
    /** Ticks to wait for something the client should see within a few seconds. */
    private static final int TIMEOUT = 400;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext singleplayer = context.worldBuilder()
                .adjustSettings(creator -> creator.setWorldType(creator.getNormalPresetList().stream()
                        .filter(type -> type.preset() != null
                                && type.preset().is(Identifier.fromNamespaceAndPath("worldengine", "universe")))
                        .findFirst().orElseThrow()))
                .create()) {
            TestServerContext server = singleplayer.getServer();
            server.runCommand("gamemode spectator @a");
            server.runCommand("weather clear");
            server.runCommand("time set 6000");
            int x = 0;
            int z = 40;
            // The player's chunks are loaded with tickets, so commands can change blocks there.
            server.runCommand(String.format(Locale.ROOT, "tp @a %.1f 200 %.1f 0 17", x + 0.5, z - 9.5));
            server.waitFor(s -> s.overworld().isLoaded(new BlockPos(x - 6, 0, z - 6))
                    && s.overworld().isLoaded(new BlockPos(x + 12, 0, z + 6))
                    && s.overworld().isLoaded(new BlockPos(x - 6, 0, z + 6))
                    && s.overworld().isLoaded(new BlockPos(x + 12, 0, z - 6)), TIMEOUT);
            int ground = server.computeOnServer(
                    s -> s.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, x, z));
            int y = ground + 1; // the structure's floor
            server.runCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:stone", x - 4, ground,
                    z - 4, x + 10, ground, z + 4));
            server.runCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:gold_block", x - 2, y,
                    z - 2, x + 2, y + 1, z + 2));
            server.runCommand(String.format(Locale.ROOT, "setblock %d %d %d minecraft:glass", x - 1, y + 2, z - 1));
            server.runCommand(String.format(Locale.ROOT, "setblock %d %d %d minecraft:torch", x + 1, y + 2, z + 1));
            server.runCommand(String.format(Locale.ROOT, "setblock %d %d %d minecraft:chest", x - 1, y + 2, z + 1));
            server.runCommand(String.format(Locale.ROOT, "setblock %d %d %d worldengine:ship_core", x, y + 2, z));
            String view = String.format(Locale.ROOT, "tp @a %.1f %d %.1f 0 17", x + 0.5, y + 4, z - 9.5);
            server.runCommand(view);
            context.waitTicks(100);
            int before = goldIn(context.takeScreenshot("worldengine-ship-1-before-assembly"));
            if (before < 2_000) {
                throw new AssertionError("the structure should fill the view before assembly: " + before
                        + " gold pixels");
            }

            server.runCommand(String.format(Locale.ROOT, "worldengine ship assemble %d %d %d", x, y + 2, z));
            int id = server.computeOnServer(s -> newest(s).id());
            long hash = expectInSync(context, server, id, "after assembly");
            context.waitTicks(10);
            int after = goldIn(context.takeScreenshot("worldengine-ship-2-assembled"));
            if (after < before / 2) {
                throw new AssertionError("the ship should be drawn where the structure was: " + after
                        + " gold pixels, " + before + " before");
            }
            if (context.computeOnClient(minecraft -> ClientShips.meshedSections(id)) == 0) {
                throw new AssertionError("the ship has no meshes");
            }

            // An edit in the plot reaches the client.
            server.runOnServer(s -> {
                BlockPos anchor = ship(s, id).anchor();
                s.overworld().setBlock(anchor.offset(0, -1, -2), Blocks.DIAMOND_BLOCK.defaultBlockState(),
                        Block.UPDATE_ALL);
            });
            server.waitFor(s -> {
                Long now = serverHash(s, id);
                return now != null && now != hash;
            }, TIMEOUT);
            expectInSync(context, server, id, "after an edit");
            context.waitTicks(10);
            context.takeScreenshot("worldengine-ship-3-edited");

            // A second ship, an upside-down L dropped beside the first with its arm over it: it lands on its foot and
            // tips over onto the first.
            int high = y + 7;
            server.runCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:gold_block", x + 6, high,
                    z, x + 6, high + 3, z));
            server.runCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:gold_block", x + 3, high + 3,
                    z, x + 5, high + 3, z));
            server.runCommand(String.format(Locale.ROOT, "setblock %d %d %d worldengine:ship_core", x + 6, high + 4,
                    z));
            server.runCommand(String.format(Locale.ROOT, "tp @a %.1f %d %.1f 0 15", x + 3.5, y + 7, z - 14.5));
            server.runCommand(String.format(Locale.ROOT, "worldengine ship assemble %d %d %d", x + 6, high + 4, z));
            int second = server.computeOnServer(s -> newest(s).id());
            if (second == id) {
                throw new AssertionError("the second structure should be assembled");
            }
            expectInSync(context, server, second, "the second ship");
            context.takeScreenshot("worldengine-ship-4-falling");
            server.waitFor(s -> {
                ShipHost host = ShipHost.of(s.overworld());
                return host != null && host.latest(second) != null && host.latest(second).sleeping();
            }, TIMEOUT);
            context.waitTicks(10);
            context.takeScreenshot("worldengine-ship-5-landed");

            // At the plot, seen as the structure was, the ship's blocks are on the client but not drawn as terrain.
            BlockPos anchor = server.computeOnServer(s -> ship(s, id).anchor());
            server.runCommand(String.format(Locale.ROOT, "tp @a %.1f %d %.1f 0 17", anchor.getX() + 0.5,
                    anchor.getY() + 2, anchor.getZ() - 9.5));
            context.waitTicks(100);
            if (!context.computeOnClient(minecraft -> minecraft.level.getBlockState(anchor.offset(0, -1, 0))
                    .is(Blocks.GOLD_BLOCK))) {
                throw new AssertionError("the client should have the plot's blocks");
            }
            int atPlot = goldIn(context.takeScreenshot("worldengine-ship-6-plot-hidden"));
            if (atPlot > before / 20) {
                throw new AssertionError("the plot should not be drawn as terrain: " + atPlot + " gold pixels");
            }
            if (context.computeOnClient(minecraft -> ClientShips.meshedSections(id)) != 0) {
                throw new AssertionError("a ship far away should be forgotten");
            }

            // Back at the ship, it comes back, lit as before.
            server.runCommand(view);
            expectInSync(context, server, id, "after coming back");
            context.waitTicks(10);
            int back = goldIn(context.takeScreenshot("worldengine-ship-7-back"));
            if (back < before / 2) {
                throw new AssertionError("the ship should be drawn again, lit: " + back + " gold pixels, " + before
                        + " before");
            }
        }
    }

    private static ShipRecord newest(MinecraftServer server) {
        return ShipHost.of(server.overworld()).ships().all().stream()
                .max(java.util.Comparator.comparingInt(ShipRecord::id)).orElseThrow();
    }

    private static ShipRecord ship(MinecraftServer server, int id) {
        return ShipHost.of(server.overworld()).ships().get(id);
    }

    /** The hash of the server's copy of ship {@code id}, as players are sent it, or null if no one sees the ship. */
    private static Long serverHash(MinecraftServer server, int id) {
        ShipCopy copy = ShipHost.of(server.overworld()).sync().copyOf(id);
        return copy == null ? null : copy.hash();
    }

    /** Waits until the client draws ship {@code id} from a copy that matches the server's; returns its hash. */
    private static long expectInSync(ClientGameTestContext context, TestServerContext server, int id, String when) {
        OptionalLong drawn = OptionalLong.empty();
        Long ours = null;
        for (int t = 0; t < TIMEOUT; t++) {
            drawn = context.computeOnClient(minecraft -> ClientShips.drawnHash(id));
            ours = server.computeOnServer(s -> serverHash(s, id));
            if (drawn.isPresent() && ours != null && drawn.getAsLong() == ours) {
                return ours;
            }
            context.waitTick();
        }
        throw new AssertionError("ship " + id + " " + when + ": the client draws " + drawn + ", the server has "
                + ours);
    }

    /** How many pixels of {@code screenshot} are the yellow of gold blocks, lit or in shade. */
    private static int goldIn(Path screenshot) {
        BufferedImage image;
        try {
            image = ImageIO.read(screenshot.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        int count = 0;
        for (int py = 0; py < image.getHeight(); py++) {
            for (int px = 0; px < image.getWidth(); px++) {
                int rgb = image.getRGB(px, py);
                int r = rgb >> 16 & 0xFF;
                int g = rgb >> 8 & 0xFF;
                int b = rgb & 0xFF;
                if (r > 150 && g > 110 && b < g / 2 && r - b > 100) {
                    count++;
                }
            }
        }
        return count;
    }
}
```

In `mod/src/gametest/resources/fabric.mod.json`, after `"io.github.chabelabela.worldengine.gametest.client.SkyClientGameTest"` (which gets a comma), add `"io.github.chabelabela.worldengine.gametest.client.ShipClientGameTest"`.

- [ ] **Step 2: Run it.** Run: `cd mod && ./gradlew runClientGameTest` (on Linux without a display: `xvfb-run -a -s "-screen 0 1280x720x24" ./gradlew runClientGameTest`). Expected: both client GameTests pass. `mod/build/run/clientGameTest/screenshots/` has the sky test's four screenshots and seven `worldengine-ship-*` ones. Look at them:
  1. **Before assembly:** the gold structure, with its glass, torch, chest and core, on a stone platform at sea level.
  2. **Assembled:** the same picture.
  3. **Edited:** a diamond block in the gold.
  4. **Falling:** from further back, an upside-down gold L in the air beside the ship.
  5. **Landed:** the L tipped over onto the ship.
  6. **At the plot:** no gold.
  7. **Back:** the ship again, lit as in the first.

- [ ] **Step 3: The whole build.** Run: `cd mod && ./gradlew build`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit.**

```bash
git add mod/src/gametest
git commit -m "M2c: a client GameTest that watches ships"
```

---

### Task 10: Push, CI, docs

- [ ] **Step 1: Push and watch CI.** Every job must pass. The `mod` job runs:
  - the 37 GameTests;
  - both client GameTests, whose screenshots it uploads as `client-screenshots`.

  Look at the ship screenshots, as in Task 9.

- [ ] **Step 2: Docs.**
  - **`docs/ROADMAP.md` §5 M2:**
    - in the "Plans" list, mark this plan done;
    - in the ship assembly bullet, replace "They are drawn from M2c." with "**Drawn from M2c** ([plan](superpowers/plans/2026-12-10-m2c-seeing-ships.md)): ships near a player are synced to them and drawn where they are, interpolated, with block entities and the world's light.";
    - in "Next steps", record M2c as done, with its manual checks (which include M2b's) open, and M2d as next.
  - **`docs/superpowers/plans/2026-11-24-m2-overview.md`:** mark M2c done, and add "(green in CI)". In its table of decisions, after "world light on a moving ship without re-meshing", note that M2c re-meshes only the sections whose light changed, and leaves light without re-meshing to M2e's performance pass.
  - **`README.md`:**
    - the status line: M2c done, ships are drawn, M2d next;
    - in the table, add ", done" to this plan's line.

- [ ] **Step 3: Commit and push.**

```bash
git add README.md docs
git commit -m "M2c: docs"
git push
```

- [ ] **Step 4: Manual checks** (owner, in a new World Engine world, in creative). They cover M2b's checks too, now that ships can be seen.
  1. **A Ship Core** is in the creative Functional Blocks tab, and looks like a lodestone.
  2. **Assemble and fall:**
     - build a lopsided raft of planks in the air, with a torch, a glass block and a chest on it;
     - put a Ship Core on it and use the core with an empty hand.

     The chat says "Ship 1 assembled: … blocks". The raft stays in view, falls, tips over its heavy side and comes to rest on the ground, moving smoothly. `/worldengine ship list` shows it "at rest", and `/worldengine ship info 1` shows its mass and about 9.8 m/s².
  3. **It looks right:**
     - the torch lights the planks around it;
     - the glass, and stained glass if you add some, show what is behind them, including water (ice stays behind: it is natural ground);
     - the chest is drawn;
     - at night (`/time set night`) the ship darkens with the world, within half a second;
     - with Smooth Lighting switched off and on again, the ship is redrawn with it.
  4. **The ground stays:** build a raft standing on grass or stone and assemble it. Only the raft goes, and the grass stays drawn under it.
  5. **Launch:** `/worldengine ship velocity 1 0 20 0`. The ship rises and falls back smoothly, and comes to rest again.
  6. **Far and back:** fly about 300 blocks away (beyond your render distance) and come back. The ship disappears, then is drawn again where it was.
  7. **The plot is empty:** `/tp @s 20000000 100 0` (the shipyard). Nothing is drawn there, though the ship's blocks are. `/tp` back.
  8. **Saved:** save and quit, reopen the world. The ship is where it was, and drawn.
  9. **The moon:** `/worldengine goto moon`, assemble a ship there. `info` shows about 1.6 m/s², and it falls slower.
  10. **Remove:** `/worldengine ship remove 1`. The ship disappears, and the list no longer shows it.
  11. **Two players** (Open to LAN, a second client): both see the same ship fall and land.
  12. **Improved Transparency** (Video Settings): with it on, the glass and stained glass still show the ship and the world behind them.
  13. **With Sodium** (optional): install Sodium for 26.3, and repeat checks 2, 3 and 7.

---

## Known limits (by design, for later)

- **Players walk through ships, and can't stand or build on them** (M2d). Entities aboard aren't carried (M2d).
- **Block entities aboard are drawn, not run** on the client: a chest's lid doesn't open, and animated block entities stand still. Particles and sounds from a ship's blocks play at its plot.
- **A tilted ship is lit as if it were upright,** and light follows the world's with up to half a second's delay. The sections whose light changed are meshed again (the M2 overview wanted light without re-meshing; that is left to M2e's performance pass).
- **A ship's box is fixed when it is assembled.** Changes in its plot outside the box aren't sent (M2d grows it).
- **Poses aren't extrapolated:** a ship is drawn one to two ticks behind the server.
- **Only clients with World Engine see ships.**
- **Each client keeps a copy of every ship within its view distance,** and meshes it. Large or many ships cost memory and meshing time (measured in M2e).
- **Without Improved Transparency, a ship's stained glass is drawn after the world's water, or before it if the water's surface is between the camera and the middle of the ship.** So a ship half under water can hide some water behind its glass, or some glass behind the water. The world's own stained glass hides a ship's stained glass behind it.
- **A ship's torches don't light the world around it.**
- **Shaders (Iris)** are untested (ROADMAP §6: best effort).
- **The terrain around every ship ticks,** and the chunks next to it are loaded, wherever the ship is. Many ships spread out cost memory and ticking (measured in M2e).

Found in the code review and left for later:

- **Changes vanilla doesn't report aren't synced:** a change in a plot chunk before its ticket makes it tick (the first tick or two a ship is watched), and block-entity data that changes without a block update, as for vanilla's own clients. Block entities aren't in the hash, so a wrong one isn't noticed until the block changes.
- **A ship's tints (grass, leaves, water) are taken where it is when it is meshed,** and kept until its sections are meshed again.
- **Every meshing job works out the whole ship's light,** however small the change (measured in M2e).
- **If a Sodium update renames what the Sodium mixin targets,** the mixin, optional so that the mod runs without Sodium, does nothing, and plots are drawn as terrain at the shipyard, far from players.

## Self-review against the M2 overview, ROADMAP and ADR 0001

| Requirement | Where |
|---|---|
| A snapshot on first sight, then deltas (overview, ADR 0001) | `ShipSync.track`, `sendShip`, `flush` (Task 4) |
| An incremental hash (overview) | `ShipHash` (Task 1), kept by `ShipCopy` (Task 3), checked by `ClientShips` (Task 6) |
| Split snapshots (overview) | `Sections` parts of about 256 KiB (Tasks 3–4) |
| Block-entity changes (overview) | `ShipSync.flush` compares update tags (Task 4); `ClientShip.refreshBlockEntity` (Task 6) |
| The client's ship copy (overview) | `ShipCopy` (Task 3), `ClientShip` (Task 6) |
| Per-section meshes built off the render thread (overview) | `ShipMesher` (Task 5) |
| Vanilla's moving-block pipelines; frustum culling (overview) | `ShipRenderer` (Task 7) |
| Sorted translucency and OIT (overview) | `ShipSectionMesh.sort` (Task 5), `ShipRenderer.prepareGroup` and `executeGroup` (Task 7) |
| Block entities (overview) | `ShipRenderer.submitBlockEntities` (Task 7) |
| World light on a moving ship (overview, ADR 0001's E3) | `ShipLight` (Task 2), `ClientShip.sampleLight` (Task 6); re-meshing on light changes is a documented deviation |
| Ship plots hidden from vanilla's mesher and from Sodium's (overview) | Task 8 |
| Poses at 20 Hz with client interpolation (overview) | `ShipSync.sendPoses` (Task 4), `PoseTrack` (Task 2) |
| A cheaper pose payload: numeric id, quantisation (overview) | `Poses` (Task 3), `PoseCodec` (Task 1) |
| First visible demo: a structure falls and tumbles onto the terrain (overview) | The client GameTest's screenshots 4–5 (Task 9); manual check 2 |
