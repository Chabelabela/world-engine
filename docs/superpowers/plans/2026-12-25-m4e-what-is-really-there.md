# M4e: what is really there

**Status:** done (2026-12-25). A design record: what was built, how it was checked, and its limits.

**Goal:** the far terrain shows what is in the world, not only what the generator would make: trees as they grew, and whatever somebody built or dug, seen from afar and from orbit, and kept with the world.

**Builds on:** [M4a](2026-12-25-m4a-far-terrain-data.md), [M4b](2026-12-25-m4b-the-planet-drawn.md).

---

## How it works

**Looking at chunks.** `ChunkWatch` looks at a chunk from above when it is loaded, again two seconds after a block in it changes, and for the last time when it is unloaded. It spends 1.5 ms of a tick on that at most, and goes on in the next. `ChunkLooks` is what it sees, column by column: the top block, its biome, how deep the water is, and of a tree its leaves, how thick the crown is, and what is below.

- What is in a band beyond a face's edge is noted for the face it is a copy of.
- Blocks are also set by chunks being generated, on other threads. The hook doesn't wait for a chunk there: the generator may be waiting for the server thread, and both would wait forever. Those chunks are looked at when they are loaded.
- A changed chunk is held on to until it has been looked at. A busy server may stop handing it out long before it unloads it.

**Keeping it.** `RealGround` sums a chunk up for every level of the far terrain, from cells of 1 m to cells of 256 m, and keeps that in tiles of 64 × 64 cells as the generated ones. They are saved with the world, in `worldengine-far/<planet>/`, in region files like Minecraft's own. Only places where someone has been take up room.

- Cells of 1 and 2 m stand for one column. Cells of 4 to 16 m are what most of their columns are. Larger ones stand for the chunk at their middle.
- In cells from 4 m on, a wood is as high and as dense all over a chunk as its trees are on average. With each cell on its own, chunks that had been there looked rough beside generated ones.

**Sending it.** `FarTiles` lays what is known over what the generator makes. When something changes, clients that have the tile are told, at most every two seconds, and ask for it again.

**Trees with trunks.** Real trees are often much taller than the generator's stand-ins, and were drawn as green pillars down to the ground. Now the mesh has two layers:

- The ground is closed everywhere. Trunks stand on it.
- Crowns are slabs above it, open underneath, as thick as their leaves. One looks through below them.
- The undersides of crowns, and the parts of their sides that other crowns hide from above, are drawn only for tiles whose trees reach above the camera.
- Quads that needn't be drawn are drawn along with others if that saves a call.
- It is darker in a wood: the ground under leaves is 0.73 times as bright as in the open, trunks 0.6 times, leaves 0.93 times. Measured in pictures of the same wood drawn by Minecraft; without that, tiles were 12% too bright, and one would have seen chunks give way to them.

The core's ABI is now 14.

## Checked

| What | How | Result |
|---|---|---|
| The mesh: closed ground, crowns, trunks, curtains between levels, nothing left out that could be seen | Rust and unit tests | pass |
| What chunks look like: ground, water, snow, trees, houses of logs, bands | server tests | pass |
| Kept and read again, at all levels, across faces' edges | server test | pass |
| A chunk that is out of reach is still looked at, in time or when it goes | server test | pass |
| Each of the 36,864 columns around a place has its true height | client test, on its server | none wrong |
| A wood drawn from its blocks and from tiles, seen from 75 m above | client test, the same view both ways, squares of 8 × 8 pixels compared; the shore of a sea likewise | 5.5 and 4.2 of 255 apart on average |
| A red tower 600 m away: none, built, from 1,100 m above, torn down, built again as its chunk goes, world closed and opened again | client test, red pixels counted | there when it should be, gone when not |
| No sky through the ground. Between trunks on a ridge it may be seen, up to 16 pixels below the leaves | client test, 17 views, three of them all around | 0 pixels |
| The same picture with all drawn that is left out because it can't be seen | client test, 12 of these views | 0 pixels differ |

Most work in a frame, in all those views and those of the air and the clouds: 888,612 quads (1.78 million triangles) and 314 draws. The limits are 2 million and 400.

That is after a correction. An earlier version of this record said 980,253 quads. It was counted before the ground under trees was shaded, which lets fewer quads be joined, and without the views of the air's and the clouds' tests. With both, the worst view had 1,147,458 quads, over the limit, as CI showed. Since then the finest tiles at the normal setting reach 352 m instead of 384 m.

## Limits

- **One height and one crown per column.** Overhangs, bridges, arches and floating islands are drawn as solid from the top down, unless they are trees. What is under a roof isn't seen.
- **Trees without leaves** can't be told from houses of logs, and are solid down to the ground.
- **Cells of 1 and 2 m take one column each,** so at 2 m a wall or a fence one block thick may be missed. From 32 m on, a cell stands for one chunk of several, and a single building may not be seen from orbit.
- **What nobody has been to is the generator's guess.** Its trees are stand-ins, lower than real tall ones. Where they meet real ones one can tell.
- **Worlds from before M4e** show what is there once their chunks have been loaded again.
- **Light is the same everywhere of a kind.** Clearings are a little brighter than Minecraft's, whose ground is darker beside trees too. Lamps don't light the far terrain.
- **Ships aren't in the far terrain.** They are drawn as ships, as far as Minecraft sends them.
- The worst view is within 12% of the limit for triangles. M4f's timers show what that means on a GPU.
- If the server is killed rather than stopped, the last changes since the world was saved are lost, as Minecraft's own.
- In a chunk with no leaves left standing, a wood that was cut down is gone from afar two seconds later. In a dense wood small clearings, less than a quarter of a chunk, aren't seen from far away.
