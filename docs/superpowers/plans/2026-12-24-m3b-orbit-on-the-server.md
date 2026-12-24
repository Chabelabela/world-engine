# M3b: orbit on the server

**Status:** done (2026-12-24). A design record: what was built, how it was checked, and its limits.

**Goal:** a ship that climbs high enough goes into orbit by itself, with everyone and everything aboard, and comes back down the same way. Time in orbit can be warped, and all of it survives saving.

**Builds on:** the [M3 overview](2026-12-24-m3-overview.md), [ADR 0001](../../adr/0001-frames-and-handoff.md) and [M3a](2026-12-24-m3a-orbits-in-the-core.md).

---

## What there is

| Where | What |
|---|---|
| `ShipHost` | Hands ships over to orbit above 1,500 m and back below 1,200 m. Gets the ground ready before one comes down. |
| `ShipRecord` | Where a ship in orbit is (`orbit`, `inOrbit`), saved with the world. |
| `SpaceTime` | The ships' clock, the planets' clock (Minecraft's day clock) and time warp, 1 to 100 times. |
| `ShipJump`, `FrameJump`, `SeamJump` | The way everyone aboard goes from one frame to another. M2e's quarter turns over a seam are one kind; any rotation at all is the other. |
| `GuessedGround` | Ground for fast ships where chunks aren't loaded yet, from the planet's own generator. |
| Packet `Handoff` | Tells clients that a ship goes over to another frame, and where it is there. |
| Commands | `/worldengine ship orbit <id> <planet> <altitude>`, `/worldengine warp [times]`. `ship list`, `ship info` and `where` say where a ship in orbit is. |

## How it works

### Where a ship in orbit is
Its blocks have always been in the shipyard, far from any planet. In the surface frame the ship is only *drawn* and *felt* elsewhere. In orbit it simply is where its blocks are: its frame there is exactly the identity. So whoever is aboard stands among real blocks that don't move, and everything M2 does for riders works unchanged. Its real place, in space, is kept beside that.

### The switch
1. The host sees a ship's middle pass 1,500 m and asks the physics world to take it into orbit. That happens between two physics steps, a tick or so later.
2. When the answer is in, everyone aboard jumps: their places, velocities and looks are turned from one frame to the other, so that in the ship nothing changes.
3. A client is told of the switch before anything else of that tick. Its own player jumps when the ship does on its screen.

Coming down is the same the other way round. Whatever is within 64 blocks of the ship in orbit comes along, also things that float beside it.

Because a ship in orbit is told apart by altitude alone, a fast ship that is low stays in the surface frame, where it can hit the ground.

### Time
- The planets' clock is Minecraft's day clock. The ships' clock counts the time that ships have flown, and is saved.
- Whoever flies a ship in orbit may wish for a warp, and the lowest wish counts. A command can order one while nobody flies.
- It ends when a ship fires its engines, when the pilot's ship reaches another body, and 20 s before any ship comes down to 1,500 m. Near that moment it slows down by itself, never more than half the time left in one tick.
- If the game ends during a warp, the day clock gets its own rate back when it starts again.

### Fast ships and the ground
- Chunks ahead of a ship are loaded as in M2e, but no longer where the ship will still be above everything.
- Where a ship is and the chunk isn't there yet, the physics world gets the ground as the generator will make it: without trees, buildings and caves. The real chunk takes its place once it is loaded.
- A ship so fast that it passes a whole seam band in a tick still crosses the seam.

## Faults found on the way

- **What floated beside a ship in orbit stayed behind** when it came down, because it wasn't counted as aboard. It is now, up to 64 blocks away.
- **Whoever stood on a tilted deck slipped by 5 to 10 cm** at the switch: the little speed with which everything on the ground is always about to fall was turned along with the rest. It stays straight down now.
- **When the server stopped in the tick of a switch**, those aboard could be saved on the other side of it. The last answer of the physics world is now taken before they are let go.

## Checked

| What | How | Result |
|---|---|---|
| Up and down again with a player and a mob, tilted and turning | server test | places in the ship within 2 cm |
| The same, on a real client, standing and seated, every tick | client test | places within 3 cm of the ones before, looks within 0.02 (about 1°), and never out of step with the server by more than 5 cm |
| Physics late by several ticks during a switch | server test | nobody is lost |
| Warp at 100 times, save and reload | server test | the ship is where the formula says |
| Warp ends in time | server test | 1,500 m is passed at normal speed |
| Two pilots with different wishes, engines | server test | the lowest counts; engines end it |
| From home's orbit to the moon's sphere | server test | the ship's planet changes, warp ends |
| 500 m/s into ground that isn't loaded | server test | stopped by it |
| Passing a seam band in one tick | server test | crosses |
| Put by command from orbit to the ground | server test | with everyone aboard |

All of it passed at the end: 113 server tests, 190 unit tests, and the nine client tests, those of M2 among them.

## Known limits
- Everyone still falls towards the deck in orbit, the sky there is still blue, and the ground isn't seen from high up. All that is M3c.
- When a ship is tilted, the camera's roll changes at once at the switch, as up is then the ship's (M3c).
- Guessed ground has no trees or buildings, so a very fast ship may pass through one that isn't loaded.
- Ships in orbit don't see or touch each other.
