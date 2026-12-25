# M4f: the exit test, other render mods, and the record of M4

**Status:** done on 2026-12-25. A design record: what was built, how it was checked, and its limits.

**Goal:** show that M4 does what it promised: from the ground to 10 km with no visible pop or seam, each body seen from the other, within the limits on work per frame, beside other render mods, and with two players on a dedicated server.

**Builds on:** [M4a](2026-12-25-m4a-far-terrain-data.md) to [M4e](2026-12-25-m4e-what-is-really-there.md).

---

## The recorded ascent

`AscentClientGameTest` stands on a ship's deck, lets it climb from the ground to 10 km, and takes a picture every time it is 4% higher: about 550 of them. The way leads through the last chunks giving way to tiles, the ground becoming round, and the handoff to orbit at 1.5 km.

`Recording` compares each picture with the one before it. For every pixel it works out which place on the planet is seen there, and looks where that was in the last picture. What still differs has come, gone or changed. It is measured on squares of 16 × 16 pixels, and a pop is how much more a square changes in one picture than in those before and after it.

**What it found, and what was done:**

- **A jolt at the handoff to orbit.** The ship skipped two ticks on the way up, and stood still for two on the way down. Now a tick's way changes by at most 5% in both directions.
- **Chunks switched to tiles from one frame to the next.** Now they dissolve: on the last fifth of the way out to the render distance, more and more pixels show the tile over the chunk. A chunk that has just been built takes over from its tile within half a second in the same way.
- **A thin blue line in shallow sea,** along the edge where Minecraft's chunks end, as long as one was low. The recording can't find it, as it is there in every picture; watching the video did. Two things were wrong:
  - The far ground's side was painted like water, and seen through Minecraft's own water. So it was water twice. Now it has the colour of the bed from where Minecraft's water begins, a ninth of a block lower.
  - Chunks gave way as a whole, by how far their middle was away, and the last ones hadn't given way when they ended. Now every pixel goes by how far away its own place is, and nothing of a chunk is left at the render distance. No edge of a chunk is seen any more, and sea plants thin out where they used to stop at a straight line.
- **Thin grey lines on the tops of clouds,** where two cells of the same height meet: rounding made rays hit a side that isn't there.

**The measure was tested too,** on copies with something broken on purpose:

| Broken on purpose | Found |
|---|---|
| One tile missing in one frame | yes: 54 of 255, where 12 are allowed |
| Everything 6% darker from one frame to the next | yes: all of the picture changes by 1.4 of 255, where 1 is allowed and 0.45 is normal |
| Tiles that don't slide into the shape of the next level | no. It can't be seen either: a cell is two or three pixels wide |
| The ground turning round all at once, at a render distance of 8 chunks | no. That moves it by half a pixel |

## Beside other render mods

| Mod | What happens |
|---|---|
| **Sodium 0.9.4** | Works. The whole ascent was flown with it. Chunks give way to tiles as without it. Sodium has its own screen for video settings, without our button: use `/farterrain`. |
| **Iris 1.12.3, no shaderpack** | Works. |
| **Iris with a shaderpack** | Best effort, see below. Tried with Complementary Reimagined 5.10.1 and MakeUp Ultra Fast 9.6b. |
| **Distant Horizons 3.5.0** | World Engine asks it to pause while it draws the planet itself, and to go on elsewhere. Two far terrains can't both be there, and Distant Horizons doesn't know that the world is round. |
| **Voxy 0.2.21** | World Engine keeps it from drawing where the planet is drawn round, for the same reason. Voxy needs OpenGL 4.6, and the software driver here has 4.5. Told to claim 4.6 it ran, and the pictures were right. |

**What World Engine overrides with a shaderpack.** Iris lets nothing be drawn in the level that the pack has no shader for, and no pack has one for a planet. So:

- Near the ground everything is the pack's: chunks, water, shadows, sky, fog and clouds. Chunks end at the render distance, in the pack's fog, and there is no far terrain.
- Between 128 m and 384 m above sea level the pack's sky gives way to World Engine's: planet, air, clouds, sun, moon and stars. It is drawn into a picture of its own after the pack is done, and put where the pack drew nothing solid. The pack's fog where chunks end gives way with it, but only from the ground. What stands on it stays visible.
- On the moon and in space that is so from the ground up.
- Ships, players and chunks are always the pack's.
- Packs get the time of day of the place where the camera is.

## Seeing what it costs

- **F3** has a line for it (`worldengine:far_terrain`, off by default): tiles, triangles, draws, and how many milliseconds the GPU takes for the ground, the air and the clouds. The GPU is only asked while the line is shown.
- **Video Settings** has a button for the far terrain (off, low, normal, high), and `/farterrain` does the same.

## Trying it in the game

In a new world with World Type **World Engine**, in creative mode.

1. Look around from a hill or the shore: the land goes on beyond the chunks, and far off it drops behind the curve.
2. Fly a rocket up ([how to](2026-12-24-m3e-exit-test.md#trying-it-in-the-game)), or use `/tp @s ~ 1500 ~` in spectator mode. From 5,000 m the whole horizon is round.
3. Build something tall and bright, go 500 m away, and look back.
4. `/tp @s 106144 200 0` leads to the moon. Home hangs in its sky.
5. In Video Settings, *Far Terrain* sets how fine it is. If the picture is slow, turn on `worldengine:far_terrain` in the F3 settings (F3 + F6) and send the GPU times it shows.

## Checked

| What | How | Result |
|---|---|---|
| The ascent | client test, limits of 80 of 255 while there are chunks and 12 above | the largest change is 27 to 60 of 255 from run to run while there are chunks, and 10 above; never more than 190,000 quads in 152 draws |
| The moon from home, and home from the moon | client test, size and place of the disc | 584 and 9,040 pixels, none beside, no gaps |
| F3 line, command, button | client test | pass |
| Chunks and tiles look alike | client test, the same views both ways | 5.5 and 4.3 of 255 apart |
| No line where chunks end | client test: pixels in a shallow sea that are clearly bluer than those above and below | 84, and 103 with Sodium, where 400 are allowed. The version with the line has 1,418 |
| A chunk is there wherever the far ground leaves room for it | unit test against Minecraft's own rule for which chunks a player gets | pass |
| Most work in a frame | all client tests of M4 | 888,612 quads and 314 draws, of 1,000,000 and 400 |
| Two players on a dedicated server | the built mod, each player 80 ms away and up to 60 ms more: a tower is built, both fly to orbit, the server restarts, both come back and land | pass. Both see the tower from 600 m, the same 337 pixels of it before the restart, after it, and after the flight |
| CPU time on the render thread | client test with a clock in the code | 1 to 2 ms a frame, on 4 cores that were busy drawing in software |

## Limits

- **How long a real GPU takes hasn't been measured.** Here everything is drawn in software. The work per frame is within the limits, and the F3 line shows the time on any machine. The budget is 3 ms at 1080p on a GeForce RTX 3060.
- **Vines and leaves hanging from trees** aren't in tiles. They vanish when the chunk goes. In the ascent that is the largest change left, on a few squares, about 100 m away.
- **Falling from orbit onto land that nobody has been to** can make the server wait for a chunk, for 4 s in one run here. Minecraft does that with anyone who moves faster than it makes land. The far terrain's thread did nothing meanwhile.
- **With a shaderpack** the pack's light on chunks and World Engine's on the ground beyond aren't the same, so on the moon one can tell where chunks end.
