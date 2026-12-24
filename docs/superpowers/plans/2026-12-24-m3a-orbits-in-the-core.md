# M3a: orbits in the core

**Status:** done (2026-12-24). A design record: what was built, how it was checked, and its limits.

**Goal:** everything about planets, orbits and the way between surface and space that needs no Minecraft: exact, tested, and callable from Java.

**Builds on:** the [M3 overview](2026-12-24-m3-overview.md) and its decisions, M1a (`we-orbit`, `we-frames`), M2 (`we-physics`).

---

## What there is

| Where | What |
|---|---|
| `we-orbit::propagate` | Where something is after any time on any path under one body's pull: circles, ellipses, escapes, straight up and down. By universal variables, so one formula serves all. |
| `we-orbit::Conic` | The path itself: lowest and highest point, period, plane, and the time until each, or until a given height. |
| `CelestialSystem::reference` | Home and its moon, exactly as the mod has them. Replaces the made-up "demo" system of M0. |
| `we-frames` | `CubeSphere::axes` (the attitude of the grid at a point) and `PlanetLayout::near_level` (the face a point just outside the net belongs to). |
| `we-sim::Clock` | The ships' clock and the planets' clock, and how fast one runs against the other. |
| `we-sim::Planet` | A point of the level to space and back, with velocity and attitude; and how things fall in the level (`fall`). |
| `we-sim::next_crossing` | When a coasting ship gets into another sphere of influence. |
| `we-sim::Sim` | All of it together: the physics world of M2, ships in orbit, the handoff both ways, clocks and warp. |
| ABI v9 | `we_body_*`, `we_orbit_*`, `we_surface_to_space`, `we_space_to_surface` without a handle; `we_physics_*` gained orbits, clocks and warp. The `we_universe_*` handle of M0 is gone. |
| `NativeOrbits`, `NativeCore.PhysicsWorld` | The same in Java. |

## How it works

### A ship in orbit
- The core keeps its body, and the place and velocity of its centre of mass at some moment (`epoch`). Where it is now is worked out from those, never from the last step. So a coasting ship doesn't drift, whatever the warp and however long.
- Its rigid body waits at a *berth*, 10,000 km up in the physics world, without gravity. There Rapier turns it, runs its wheels and pushes it with its engines. After each step, what the berth shows of speed and movement is added to the orbit, and the body is put back. A ship that only turns shows none.
- During warp the berths stand still: attitudes are frozen, and spin goes on afterwards.
- When a ship's blocks change, its centre of mass is another point of it. The orbit follows.

### The handoff
- Place, velocity, attitude and spin of the centre of mass go through `Planet::to_space` or back. The planet's turning is counted with the clock's pace, so a planet that stands still gives a ship no speed.
- The grid's lines aren't square to each other off the middle of a face. The attitude uses the rotation nearest to them, which turns both lines by the same angle.

### Falling in the level
The frame turns and the grid is bent, so a free ship's path in it is a curve. `Planet::fall` gives gravity downwards and, for what moves, the rest: the bend of the grid along its way, and the Coriolis pull. The outward pull of the spin fades in between 20 and 60 m/s. Things at rest weigh what their planet's gravity says, and boats don't drift.

### Looking ahead
- Leaving a sphere: the time to reach its radius, by formula.
- Entering a moon's: steps no longer than the distance left over the greatest possible closing speed, so none can jump over it, then halving down to rounding. A path that can't come near the moon isn't searched at all.
- Each ship also knows when it will get below 1,500 m, even if that is after a crossing. M3b ends warp by it.

### Two halves that agree
`NativeOrbitsTest` compares the mod's planets with the core's: names, sizes, gravity, days, and where each of the 12 faces lies in the level. The moon's day in the mod changed for that, from 160 minutes to its month of 48, and its noon is now at the first world midnight, when it is full.

## Checked

| What | Result |
|---|---|
| `propagate` against small steps of a plain integrator, against the classical elements, and there and back | agree, on all kinds of paths |
| 100 orbits in 1.5 million steps, each from the last | energy off by less than 1 part in 10¹⁰, place by less than 1 cm |
| A ship in orbit for 500 s, then 100 turns in warp | within 1 mm, and never left its path |
| Up and down again on four places of both planets, one with time standing still | place within 0.01 mm, speed within 0.001 mm/s, attitude and spin the same |
| Falling in the level against the exact orbit, 10 s at 90 to 270 m/s, with the planet turning and standing still | within 2 cm and 5 mm/s |
| The same ship flown in both frames for 10 s at up to 330 m/s | within 0.55 m and 1 cm/s, which is what Rapier's steps of 1/60 s make of any fall |
| Thrust for 2 s along the way | highest point within 0.1% of what the formula says |
| Past the moon and back out of its sphere, with and without warp | within 1 mm of each other |
| 64 shots at the moon against a brute-force search | the same hits, at the same times |
| Cost of 20 ships of 1,000 blocks in orbit | 0.09 ms a tick, coasting or under thrust |

## Known limits
- One planet and one moon count for a ship at a time (patched conics), as decided.
- A ship that spends less than 1 ms in a sphere of influence may miss it.
- Ships in orbit don't touch each other (M7).
- Between 20 and 60 m/s, a ship in the level feels only part of the planet's outward pull (0.33 m/s² at most).
