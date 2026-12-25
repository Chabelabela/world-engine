# M4b: the planet, drawn

**Status:** done (2026-12-25). A design record: what was built, how it was checked, and its limits.

**Goal:** beyond the chunks the ground goes on to the horizon, bends, and is the same planet one sees from orbit.

**Builds on:** [M4a](2026-12-25-m4a-far-terrain-data.md).

---

## What there is

All in `client/far`:

| Class | What it does |
|---|---|
| `FarTerrain` | Knows the planets, asks for tiles, has their quads made in the background. |
| `TileTree` | Which tiles are needed from where, and which are drawn. |
| `Charts` | How the faces of the cube lie in the level around the camera. |
| `Ground` | Where a tile's ground is drawn: flat, round, or in between. |
| `Faces` | Which sides of a tile can't be seen from here. |
| `ChunkCover` | Where Minecraft draws the ground, and where we do. |
| `BlockLooks` | What colour a block is from far away. |
| `FarRenderer` | Draws it. |
| `FarSettings` | How fine: off, low, normal, high. |

## How it works

### From flat to round
- Where chunks are, the ground is exactly as flat as the level. From there it bends until, three times as far away, it is where the sphere has it.
- With height all of it bends, between 900 and 1,150 m. A ship goes to orbit at 1.5 km, when nothing is left to change.
- Where the ground is, is worked out on the CPU for 25 points of each tile. The GPU only draws straight lines between them. So tiles, and the pieces they are made of, always meet, and all of it can be tested without a GPU.
- Around a corner of the cube three faces meet, which can't all be laid out flat. There the ground is round however near it is.

### From fine to coarse
- A cell is between 1.5 and 3 pixels at 1080p.
- With distance every quad slides from its own shape to that of the next coarser level. Where a level ends, both are the same: no gap and no jump.
- A tile that has just arrived starts out in its parent's shape and unfolds.

### Near and far
- A chunk that Minecraft draws takes the place of the far ground. `ChunkCover` alone decides which do, for both.
- Climbing above 700 m the chunks give way from the outside in, and at 900 m only the far ground is left. All that can be built ends below that.
- Where a chunk isn't there yet, one sees the far ground instead of a hole.

### Colours and light
- The colour of a block is the mean of its texture on this client, with its biome's tint, so resource packs count.
- The light is Minecraft's own, and turns into that of space with height.
- Sides are shaded by the level's axes, as Minecraft does it, and all alike where the ground is round.

## Faults found on the way

- **Three million quads** in the first picture. Woods as canopies, rounded heights, leaving out what faces away and what is out of the picture made it 0.7 million at worst.
- **Dots of sky in the ground,** first because long quads bent otherwise than the short ones beside them, then because the GPU rounds positions to 1/256 of a pixel. Now quads overlap by a bit more than that. (That wasn't enough at flat angles: see [M4b-2](2026-12-25-m4b2-edges-of-faces.md).)
- **A hole below the camera** when flying at 800 m and at 70 m over a wood: Minecraft leaves out what is more than its view distance below, and leaves hid the ground from our reckoning.
- **Neighbours that weren't there:** the four faces along the equator lie side by side in the level, without a band between them, and so were taken for round.

## Checked

| What | How | Result |
|---|---|---|
| Tiles meet, at every level and across faces | unit test, 8 places, over 10,000 points | within 2 mm nearby, a millionth of the distance far away |
| Near the camera the ground is where the level has it; far away where the sphere has it | unit test | within 1 mm; within 1 cm, besides what a flat piece is lower than the sphere in its middle |
| Nothing is left out that could be seen | client test, 11 views, against a picture with everything drawn | no pixel is different |
| No sky in the ground | client test, 12 views by day | no pixel |
| Work per frame | client test | at most 680,000 quads (1.4 million triangles) and 375 draws; see the overview for the limits |
| Night, rain, the moon | client test | pictures looked at |

Without a GPU, a frame takes one to two seconds here. So other client tests run with the far terrain off, and how fast it is on a real one isn't known yet.

## Limits

- The strips along the edges of the cube's faces have no trees. *(Solved by M4b-2.)*
- Under water, in lava and in powder snow the far ground isn't drawn; fog hides it there.
- Borders between biomes can look very straight from above. They are: moisture changes that slowly over a planet.
- Near the poles, ground light follows longitude (as since M1f).
