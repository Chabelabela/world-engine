# M5h: the Ultimate Test

**Status:** done on 2026-12-27. A design record: what was checked, what that turned up, how to try it, and the limits of M5.

**Goal:** M5's exit criterion (ROADMAP §5). Build a spacecraft, launch from a procedurally generated planet, reach orbit, fly to its moon, land, and come home, all in one continuous simulation with no loading screens. Three ways: one player in one go, two players aboard on a server, and a headless autopilot in CI.

**Builds on:** the [M5 overview](2026-12-25-m5-overview.md) and [M5a](2026-12-25-m5a-rocket-science.md) to [M5g](2026-12-26-m5g-the-moon-as-a-place.md).

---

## The rocket

`/function worldengine:moon_rocket` puts it on the ground: 228 blocks, two stages, and a cabin for two over a heat shield. The [playing guide](../../PLAYING.md#to-the-moon-and-back) says step by step how to fly it. All three tests fly that rocket, or one with its numbers.

## Way one: one player

`MissionClientGameTest` flies in a real client, in survival mode, with the keys a player has and what the panel, the ball and the map tell. No command helps on the way. It runs in CI.

| Part of the flight | What happened, in CI on 2026-12-27 |
|---|---|
| Up | engines off at 990 m and 243 m/s, on the way to 3,163 m, at 0.72 of what the skin stands |
| Round home | burnt 109.3 m/s for an orbit from 3,018 to 3,184 m |
| To the moon | burnt 88.0 m/s, 340 m off, and 19 m off after a correction of 0.9 m/s |
| Round the moon | burnt 62.6 m/s for an orbit from 1,666 to 1,766 m |
| Down | burnt 5.3 m/s, braked from 287 m on, and landed quietly 0.5 m from the chosen spot, with 40% of the propellant left |
| On the moon | out of the seat, down the ladder, a walk, a flag, and back in the seat |
| Off the moon | round it again after another 24.9 m/s |
| Home | burnt 22.0 m/s, and needed no correction; the cabin came in at 349 m/s, and its skin reached 1,740 K |
| Landed | parachutes wanted at 812 m; down on a mountain, 43.2 of the cabin's 45.1 t left; the pilot opened the door |

With time warp, that took 13 minutes in one session. Where the flight ends differs from run to run, as a real client is never quite on time: another came down in the sea.

## Way two: two players on a server

A pilot and a guest flew the same rocket on a dedicated server from the pad to the moon and home again. Both were scripted real clients in survival mode, behind a line with a delay of 80 ms that varied by up to 60 ms. Three copies of Minecraft drawing in software are more than this machine does in real time, so the server ran at 8 ticks a second instead of 20, and the delay was made as much longer. The flight took 36 minutes that way.

| Part of the flight | What happened |
|---|---|
| Up | 0.67 of what the skin stands |
| Round home | burnt 101.6 m/s |
| To the moon | burnt 84.0 m/s, and 45 m off after two corrections of 0.7 m/s together |
| Round the moon | burnt 60.1 m/s |
| Down | burnt 5.0 m/s, 24 m off; the plain was uneven there, so the pilot went 19 m aside, and landed quietly |
| On the moon | both got out, walked, saw each other, and climbed back in |
| Off the moon | round it again after another 26.3 m/s |
| Home | burnt 24.0 m/s, and needed no correction; the skin reached 1,730 K |
| Landed | on a slope, 94 of the cabin's 96 blocks left, both players well |

The guest was aboard in every tick, but for the walk. The server never fell behind.

This was the second such flight that came home. The first, some fixes earlier, did too, and fell behind once, by 4 seconds: see [the limits](#limits). A third began near the moon and came down on a mountain, 451 m up; the cabin tipped over and lost 6 blocks, and both were well.

## Way three: headless

`core/crates/we-sim/tests/mission.rs` flies the core alone, with a scripted autopilot, in half a second. It is part of the core's tests in CI, on three platforms. A slim rocket, a heavy one, and one without stages all come home.

## What the test turned up

All of this is fixed.

1. **A tiny planned burn never ended.** When one tick of the engine was more than the whole burn, the panel said "Burn now" until the tanks were empty.
2. **On the moon one couldn't climb in at a door.** In weak gravity one shot up a metre past the top of the ladder, hit the lintel, and fell back.
3. **A stage let go in orbit jumped 512 blocks** for players with a slow connection, until its first place came.
4. **Whoever was in orbit when their ship was gone** was left in the empty shipyard, falling into the void. They wake up at their spawn point now, with all their things.
5. **Ladders on a ship** held on to blocks beside them, not only to the wall they hang on, and nobody could climb aboard by one from the ground.
6. **Whoever stood beside a wall when the ship leaned over** past 45° ended up inside the wall and the floor, and stayed there. They turn about their middle now when there is no room to turn about their feet. The server looked too little at what a client says about this: a doctored one could have led through walls. It checks now.
7. **Over an uneven line the speed shown jumped,** and the course on the map with it, as it came from how far the ship was drawn to move. It counts the server's ticks now.
8. **The way home was planned too low.** With its lowest point at 500 m, the cabin was slow enough for its parachutes only at 400 to 470 m, and once a mountain came first. At 750 m they open at 600 to 700 m, by a model that fits three measured flights. The highest mountain of 60 planets tried is 547 m high. At 841 m the cabin flew out of the air once more, and came back five minutes later. The playing guide says 750 m now.
9. **Crossing a seam changed how fast a ship was.** Two faces of a planet meet at a seam, and there the lines of the blocks' grid bend, by up to 60° at a corner. A ship went on over the blocks as before, so one that crossed at a slant was really faster or slower at once: by 5% on one way down to the moon, whose lowest point went from 288 to 355 m and its highest from 1,766 to 3,772 m, and by up to 70% near a corner. Fast ships keep their real speed now. They still go straight on over the blocks.
10. **Whoever had no room to lie down when a ship leaned over** was left in a wall, or put through a one-block floor to the outside. They stay as they stood now, until there is room, and nobody who turns over comes out behind a wall.
11. **Landing over a slow line, a pilot who steers by hand to the end can tip the ship over,** as each correction comes too late. The playing guide says to hold *Up* for the last 20 m now, and the tests do.
12. **The jar was three times as large as it need be.** It held debug data.
13. **The server stood still for seconds while a cabin came home** with players aboard, at up to 350 m/s and over land nobody had seen. There were two causes. Vanilla looks at what is around a player in each of their ticks and moves, and has the whole server wait until that land is generated. It does the same once a second to see which structure a player is in. For whoever is aboard a ship, land that isn't there yet is empty now. The other was the stage they had let go: it burnt up with nobody near, and for each block it lost the server waited for the place where its blocks are kept. That is loaded first now, and the server goes on meanwhile.
14. **A cabin that had come home rolled over and over in the sea, for good.** Its pilot had chosen *Retrograde* for the way down. In the sea the way it moves is half a metre a second of bobbing, which turns all the time, and the ship turned after it. Slower than 3 m/s a ship keeps the attitude it has now.
15. **A cabin that had landed hot burned on.** Where a hard landing knocked off part of its shield, the blocks behind it counted as as hot as the shield, and burned away with the cabin standing still. They are cool at first now, and skin burns only while the air around it is hot enough for that.

## What it costs

Twenty moon rockets on a dedicated server with nobody on it, on 4 cores. The budget is 10 ms a tick.

| The whole server tick, with everything else Minecraft does | Mean | 99 of 100 ticks take less than |
|---|---|---|
| No ships | 1.6 ms | 3.3 ms |
| 20 at rest | 1.2 to 1.4 ms | 3.0 ms |
| 20 in orbit | 1.2 ms | 2.4 ms |
| 20 thrown up at 140 m/s, through the air | 1.1 ms | 2.1 ms |
| 20 hit the ground and break within a few seconds | 2.9 ms | 53 to 138 ms |

So ships in flight cost less than what the server's own tick varies by. Crashes cost a tick or two each.

## Beside other mods

The tests of the cockpit, the capsule's way home, the moon and the stages also pass with Sodium 0.9.4 and Iris 1.12.3. Those of the cockpit, the capsule and the moon pass with Sodium and Distant Horizons 3.5.0. What M4 found about [shaderpacks and Voxy](2026-12-25-m4f-exit-test.md#beside-other-render-mods) still holds.

## What a public 0.1 still needs

- ~~A licence.~~ It is [MIT](../../../LICENSE) since 2026-12-27.
- **Somebody with a real graphics card** who plays it for an evening: how it looks, how it feels, how fast it is.
- **A place to publish it,** and that place's rules on mods that bring native libraries.

Done for it: a [playing guide](../../PLAYING.md), a [list of changes](../../../CHANGELOG.md), the licences of all libraries in the jar, and Linux libraries that load on systems from 2016 on (they needed one from 2022).

## Limits

What M5 as a whole can't do yet. The records of its phases list more for each part.

- ~~**Creative mode only.** There are no recipes. Tanks can't be refilled, only replaced.~~ [Both are there](2026-12-27-survival-and-a-new-look.md) since 2026-12-31.
- **No docking,** and one can't get from one ship to another in orbit.
- **Whoever lands leaning stays leaning,** while the assist holds the ship steady: turn it upright with W A S D.
- **The ladder outside the moon rocket's cabin burns off** on the way home. Its rungs are of wood.
- **A hard landing costs blocks.** On its five parachutes the cabin comes down at 9 m/s near the sea, but at 13 to 18 m/s on high mountains, where the air is thinner. That knocks off 4 to 14 of its 94 blocks. The crew sits through it.
- **A server may stop for some seconds** while a cabin comes home, once Minecraft saves the thousands of chunks it has left behind. It was 4 seconds once, with three copies of Minecraft on 4 cores.
- **Dropped stages stay** as ships until they burn up, crash, or are removed.
- **A burn can be planned only within the sphere of influence** the ship is in, and one at a time.
- **How it looks and runs on a real graphics card hasn't been seen.** All tests draw in software.
