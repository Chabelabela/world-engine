# M4b-2: the edges of faces

**Status:** done (2026-12-25). A design record: what was built, how it was checked, and its limits.

**Goal:** trees, grass and snow right up to the edges of the cube's faces, the same on both copies of the ground there.

**Builds on:** [M1e-2](2026-11-22-m1e2-overlap-bands.md), [M4b](2026-12-25-m4b-the-planet-drawn.md).

---

## Why

Along seven of the cube's edges the ground is there twice (M1's bands). Minecraft plants its trees by chance, chunk by chunk, and would plant other ones on either copy, so M1 planted none, in a strip about 150 blocks wide on both sides. On foot one hardly noticed. From above, the strips drew the edges of the cube on the planet.

## How it works

- **The core plants the trees.** Far tiles had trees already, which only depend on the seed and the place. `we_trees_over` gives those whose leaves reach over a chunk's ground (ABI v12).
- **`EdgePlants` builds them** in the chunks along the edges, with grass, ferns, flowers and snow, all from the place on the face and not from the place in the level. Both copies are the same block for block.
- **No trunk stands within three blocks of an edge,** so no crown reaches over one.
- **Far away, tiles show the very same trees** that are there in the strips.
- Everywhere else Minecraft goes on planting its own.

## Sky in the ground

M4b's test looked in a few fixed directions and found no sky in the ground. In a hundred and twenty others there was some in every sixth picture. Three causes, and what was done:

- **Trees cut open.** A far tree is a hollow box of leaves. Where Minecraft's chunks end in the middle of one, one looked into it and out at its missing back.
  - Tiles now know how high the ground is under each tree (`FarTile.hollow`, one byte a column, mostly zeros), and have quads for that ground and for the steps in it.
- **Chunks lower than the far ground,** by a dug hole, or by the ninth of a block that lava lacks.
  - Where a chunk may end, a curtain hangs 32 blocks down from the far ground.
  - Both are only drawn for tiles that touch a chunk, and there both sides of every quad are.
- **Dots far away.** Quads overlapped by a bit along the ground. Seen at a very flat angle, that is less than the 1/256 of a pixel GPUs round to.
  - Now the shader makes each quad larger by 1/64 of a pixel all round on the screen, at whatever angle it is seen.

## Checked

| What | How | Result |
|---|---|---|
| Both copies are alike | server test over a wooded strip | no block is different, among them 5,302 logs, 41,250 leaves, 15,932 of snow and 1,433 of grass |
| Trees stand where tiles show leaves | tests in the core and in Java | every one |
| Crossing an edge on foot | client test of M1e | passes, picture and all |
| Nothing is open | core test, over every edge of every cell: where there is ground, air or the inside of a tree on one side and something else on the other, there is a side between them, and nowhere else | passes |
| No sky in the ground | client test, 13 views by day, and all around in three places (36 more). Any sky counts that isn't joined to the one above, not only single pixels | no pixel |
| The same, with a tilted camera | once, 120 random directions in five places | 167 pixels before, 6 after: two on the moon's dark side, four in one gap in a ridge that is narrower than a pixel |

## A fault from M3

The test on GitHub saw a tilted planet. When a ship goes to orbit the camera turns with it, over 14 ticks of the world's time. Whoever left the game from the pilot's seat after that, and then opened a younger world, saw that one tilted until it was as old. Now it is forgotten with the world.

## Limits

- **Worlds made before this** keep their bare strips where chunks exist already.
- The trees along the edges come in fewer shapes than Minecraft's own, and there are no fallen logs, bees or mushrooms.
- Away from the edges, far trees are about as many as the real ones but not the same ones, until M4e.
