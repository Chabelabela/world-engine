# M3d: the map and the orbit HUD

**Status:** done (2026-12-24). A design record: what was built, how it was checked, and its limits.

**Goal:** a pilot sees where their ship is, where it goes if nobody touches the engines, and what comes next, and can warp time without typing commands.

**Builds on:** the [M3 overview](2026-12-24-m3-overview.md) and [M3c](2026-12-24-m3c-crew-in-orbit.md).

---

## What there is

| Where | What |
|---|---|
| `Course` | Where a ship goes from here: its conic, the lines to draw of it, and how it ends: on the ground, in the reach of another body, or never. `next` is the course after that. |
| `Warps` | The steps of time warp: 1, 2, 5, 10, 25, 50, 100. |
| `Navigator` | Where the client's player is in space and what their ship's course is; the keys for the map and for warp. |
| `OrbitReadout` | The numbers of an orbit as text, for the flight panel and the map alike. |
| `FlightMarks` | The marks over what a pilot sees. |
| `MapScreen`, `MapView`, `MapGlobes`, `MapLines` | The map: the screen, its camera, the planets and the lines. |
| `SpacePayloads.Warp` | A pilot's wish for a warp. |

## How it works

### The flight panel
- In orbit it shows the body, the altitude, the speed in space and the climb, instead of the readings for the ground.
- Once a ship is higher than 700 m, or will get there, it also shows the highest and lowest point of its course with the time until each, and what comes next: the ground, the moon, or how long once round takes.
- A lowest point under the ground is red, one above it is green.

### The marks
- A ring with wings for the way the ship goes and a crossed one for the way back, two chevrons for up, and a small wing for the way the engines push.
- Those out of sight wait, fainter, on a ring round the middle of the view, on the side to turn to.
- Below 1,150 m, "the way the ship goes" is over the ground. Above, where the sky has turned into space, it is in space.

### The map (M)
- It shows the planets as they stand and as they are lit, the moon's orbit and its sphere of influence, the ship, its course, and the highest and lowest points.
- When the course meets the moon, the moon is also drawn where it will be by then, with the ship's way past it. Turning the map to the moon then shows that place.
- Dragging turns it, the wheel zooms, and a button goes from home to the moon to the ship. What lies behind a planet is hidden.
- The game goes on behind it, and the pilot's keys still fly the ship. So one can burn while watching the orbit change.
- It works on foot, too: it then shows where one is.

### Time warp (`,` and `.`, or the map's buttons)
- The server takes a wish only from someone in the control seat of a ship in orbit. As before, the lowest wish of all pilots in orbit counts, and engines or the ground coming close end the warp.
- When a pilot wants it faster than another one does, the other is told.
- Who asks for warp while their engines burn is told why it doesn't come.

## Faults found on the way
- **The speed was late:** a ship's speed is evened out on the client, as poses don't come evenly. That left it 0.15 s behind, 1.5 m/s in free fall, and the highest point too high by as much as that makes. The course now uses a speed with that lag taken out.
- **A ship could be sent into orbit twice (a fault of M3b):** the server looked at the newest physics results twice in a tick. If new ones came in between, it took an answer for old and asked again, and the physics stopped until the server was restarted. It takes one look per tick now. The fault showed only now and then, on a busy machine, so there is a way to run physics for tests that has results come in at the worst moment, always (`PhysicsThread.untimely`). All server tests ran with it once, and physics never stopped.
- **Server tests ran in the world of the run before:** ships left there by tests that stop their server got in the way of others now and then. Every run gets a new world now, as in CI.

## Checked

| What | How | Result |
|---|---|---|
| Courses: circles, falls, the way to the moon and past it | unit tests | end where the core says, to the metre |
| The cost of a course | measured | 7 to 76 µs, so it is worked out anew every tick |
| The map's camera, and that the globes are where the lines are | unit tests | within 0.01 pixels |
| The marks, in sight and on the ring | unit tests | they don't jump between the two |
| The readouts in orbit against `we-orbit` on the server | client test | within 0.1% |
| How high the panel says a ship will get, 2 s after its launch | client test, against its flight | within 6 m of 1,300 |
| The map key, flying from the map, warp by key and by button | client test | as described above |
| Up into orbit and down again while results come in at the worst moment | server test | once up, once down |
| Warp from the deck, from the seat, and with numbers that are none | server test | only from the seat, never above 100 or below 1 |

## Known limits
- "Ground" is the time to sea level: mountains come earlier.
- The map can't plan a burn. It shows what the course is, so one burns until it is the right one.
- Of a course, the map shows the part up to the next body and the one about it, no further.
- The keys for the map and for warp can be changed as any other. Some map mods use M as well.
