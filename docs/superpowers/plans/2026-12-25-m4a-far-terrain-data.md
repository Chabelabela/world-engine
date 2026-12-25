# M4a: the far terrain's data

**Status:** done (2026-12-25). A design record: what was built, how it was checked, and its limits.

**Goal:** a client can know what the ground looks like anywhere on a planet, as coarse or fine as it needs, without knowing the world's seed.

**Builds on:** the [M4 overview](2026-12-25-m4-overview.md).

---

## What there is

| Where | What |
|---|---|
| `we-planet/tiles.rs` | The columns of a tile: 64 × 64 cells and one more on every side. A cell of level `l` is `2^l` blocks across and stands for one real column. |
| `we-planet/quads.rs` | The quads a tile is drawn with, 16 bytes each. |
| `we-ffi/far.rs`, `NativeFar` | ABI v11: tiles, quads, and directions on the sphere. |
| `FarTileMaker` | Turns columns into what is seen of them: the block on top, its biome, and the depth of water. |
| `FarTiles` | The server's side: makes tiles in the background, keeps them, and sends them. |
| `TileKey`, `FarTile`, `FarPayloads` | A tile's name, what is in it, and the packets. |

## How it works

- Each face is a quadtree. The home planet's has 9 levels (1 to 256 m a cell), the moon's 7.
- **The client asks, the server decides.** A client asks for the tiles it needs, the nearest and coarsest first. The server limits how much it sends each player per second.
- **Trees** stand for the real ones, about as many as Minecraft plants. Up to 2 m a cell they are single trees; from 4 m on a wood is one canopy, its colour mixed with the ground's as much as that shows between the leaves.
- **Heights are rounded to half a cell.** Nobody sees the difference, and it saves most of the quads on slopes.
- **Every quad knows two shapes:** its own, and that of the next coarser level. See M4b for what that is good for.
- Quads are sorted by where they face, so that those facing away can be left out without looking at each.

## Checked

| What | How | Result |
|---|---|---|
| Every cell shows the real column it stands for | Rust, all levels, across face edges too | exact |
| A quad's two shapes meet those beside it | Rust | no gaps |
| What a client gets is what the server made | server test | the same, after the wire |
| Tiles against real chunks | server test, 768 columns | heights within half a cell, the same blocks |

## Limits

- One height per column: no caves, no overhangs, nothing under a roof.
- Trees aren't where the real ones are, and nothing built is seen. That is M4e.
