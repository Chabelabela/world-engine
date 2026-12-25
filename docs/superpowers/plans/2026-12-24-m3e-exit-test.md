# M3e: the exit test, and what M3 is like as a whole

**Status:** done (2026-12-24). A design record: what was checked, what that turned up, how to try it, and the limits of M3.

**Goal:** M3's exit criterion (ROADMAP §5), checked with real clients: a crude rocket flown by hand reaches a stable orbit that survives save, reload and time warp, and the panel's highest and lowest points match `we-orbit` within 0.1%.

**Builds on:** the [M3 overview](2026-12-24-m3-overview.md) and [M3d](2026-12-24-m3d-map-and-orbit-hud.md).

---

## The exit test

`RocketClientGameTest` flies in a real client, with the keys a player has and what the panel, the marks and the map tell. It runs in CI. The rocket is the one [below](#trying-it-in-the-game).

| Part | Result |
|---|---|
| Up from the ground, leaning east on the way, engines off when the panel promises 3,000 m | after a climb to 1,526 m |
| Into orbit with a second burn at the highest point | between 3,046 and 3,296 m, once round in 5 minutes |
| The panel's highest and lowest points against `we-orbit`, from the server's own numbers | within half a metre, or 0.014%; 0.1% is allowed |
| Once round and more at 100 times the speed of time | the same orbit to the centimetre |
| The world is closed and opened again | the same orbit to the centimetre, the pilot back in the seat |
| Braking, coming down, and landing on the engines | on dry ground at 1.6 m/s; pilot and rocket whole |

## Two players and a real server

By hand, with the built jar on a dedicated Fabric 26.3 server, and two real clients over a link that is 80 to 140 ms slow each way:

| What | Seen by both |
|---|---|
| Up into orbit under thrust, one in the seat and one standing | both aboard on every tick, no jump at the switch |
| Floating, and standing with artificial gravity | each sees the other where they are |
| Time warp by key at 25 times | the same orbit afterwards |
| The server stops and starts again while both are in orbit | both back in the same place aboard, the pilot in the seat, on the same orbit |
| Coming down, the ship upside down | see the first fault below; after its fix nobody leaves the ship |
| The ship is removed while both are away | both come back on the ground |

A world from M2 opened with its ships in place.

## Added after the test

Two limits of M3 that are none any more:

- **Whoever is in a falling ship falls with it, below 1.2 km too.** The core measures how much of a ship's weight something holds up, be it the ground, water or engines (`ShipState.weight`, ABI v10): all of it at rest and in steady flight, none in free fall. Everyone aboard has as much of their weight. So they float on in a ship that comes out of orbit, get about as they do there, and come down on the floor as the engines brake. At the switch nothing moves aboard. A bump is evened out over a few ticks, and nobody weighs more than usual, or they couldn't jump up a step while the engines push hard. With artificial gravity everyone keeps their whole weight. What will hold ships up later, such as air (M5), counts by itself.
- **A pilot comes back in the seat.** The seat is saved with the player. On joining they are put beside it, and sit down as soon as their client has the ship, a moment later. If the seat is gone or someone else sits there, they stay beside it.

## What that turned up, all fixed

1. **A ship that came down upside down lost whoever stood in it** (M3b). Their feet stayed where they were at the switch while "up" turned round. So they were inside the deck, and came out on its other side, outside the ship. Now they turn over about their middle where there is room, and their eyes and what others see follow without a jump.
2. **Eyes were too low on tilted ships** (M2f): by 10 cm at 20° and half a metre at 45°. The game judged reach, sight and suffocation from there, and aimed at a ship's blocks from there.
3. **Whoever left a ship in flight was moved by its speed twice in that tick** (M2d): 2 m at 40 m/s.
4. The test of the view in space failed in CI now and then, as it read the camera from the picture before. Players never saw anything of that.

## What it costs

On 4 cores that also drew the picture in software. Ships of 1,000 blocks with four thrusters:

| Per server tick, mean | All ships together | Physics, on its own thread |
|---|---|---|
| 20 ships on the ground (budget: 2 ms) | 0.40 ms | 1.4 ms |
| 20 in orbit, nobody aboard | 0.21 ms | 0.12 ms |
| The same with a player and 5 pigs in one of them | 0.37 ms | 0.14 ms |
| 20 in orbit, engines on | 0.50 ms | 0.26 ms |
| 20 in orbit, time warp at 100 | 0.40 ms | 0.12 ms |

| Per frame on the client, median | |
|---|---|
| Panel and marks in orbit | 0.4 ms |
| The open map | 2.4 ms, drawn without a graphics card |

## Other mods

The tests of the orbit, the view, the map, the flight panel and the rocket also pass with Sodium 0.9.4 and Lithium 0.26.6, and their pictures look the same.

## Trying it in the game

In a new world with World Type **World Engine**, in creative mode.

**The rocket**, 5 × 5 blocks:

1. *Bottom layer:* a *Thruster* with its nozzle down in each corner, a *Ship Core* in the middle, and a *Reaction Wheel* on either side of the core.
2. *Two layers of concrete* over it, 5 × 5 each. In the lower one, 3 *gold blocks* in a row in the middle: heavy things low down keep it steady.
3. *On top*, a *Control Seat* in the middle that looks north. A row of glass in front and a wall behind are for the looks.
4. Stand on it, use the core, then use the seat. *Thrust/weight* on the panel should say about 1.7.

**Into orbit:**

1. Hold Space until the throttle is at 100%, and go straight up to about 250 m.
2. Lean over to the east bit by bit, with C if you look north: about 45° at 650 m, almost flat at 1,500 m. East is the way the planet turns, so its spin helps.
3. Watch *Apoapsis* on the panel, the highest point you will get to. When it says 3,000 m, cut the engines with X.
4. Coast. At about 1,500 m the panel changes, and everyone aboard who isn't in a seat floats. The mark with wings is the way you go: turn until the small wing, the way the engines push, lies on it.
5. A few seconds before the highest point, full throttle. *Periapsis*, the lowest point, comes up from below. When it is green and as high as you like, press X. That is an orbit.

**There:**

- **M** opens the map. Drag to turn it, use the wheel to zoom, and the button to look at the moon or the ship. The keys still fly the ship.
- **.** and **,** make time go faster and slower, up to 100 times, or use the map's buttons. It needs the engines off.
- Sneak gets you up. Without an *Artificial Gravity Block* with a redstone signal you float: W takes you where you look, and Space and Shift up and down.

**Down again:**

1. Turn to the crossed mark, the way back, and burn until *Speed* is down to about 70 m/s. That is how fast the planet's own turning carries the ground along below you, so over the ground you then hardly move at first.
2. Point up, towards the two chevrons, and let it fall; whoever isn't seated floats on until the engines push. Below 1.2 km the panel and the marks are about the ground again: engines that push towards the crossed mark take off the fall and whatever drift there is.
3. Brake in time: with this rocket, be no faster than about 80 m/s at 1,100 m and 25 m/s at 130 m.

`/worldengine ship orbit` puts a ship into orbit without flying there, and `/worldengine ship list` tells its number.

## Known limits of M3

- **Below 1.2 km**, those aboard feel only how the ship moves up and down, not how it speeds up or turns sideways.
- **A server can stand still for 2 to 4 seconds** as a fast ship comes out of orbit, while Minecraft loads the land where it arrives; and for about 2 seconds at its start, while it reads the ships and the land around them. Seen on 4 cores that also ran both players' games. Everyone keeps their place aboard.
- **Planets from afar are a stand-in** made of coarse cells until M4, and from 700 m up the real ground and the globe behind it don't match at the edge of the view.
- **Nothing brakes a ship but its engines** and nothing uses fuel until M5. An orbit just above the ground is possible.
- **Ships in orbit don't see or touch each other**, and don't dock until M7.
- **The map doesn't plan burns.** It shows what the course is now, and the time to the ground is the time to sea level.
- **The map's key, M**, is also used by some map mods. It can be changed in the controls.
- The blocks have no recipes yet.

**Not checked:** how it looks and feels on a real graphics card, Iris and its shaders, and a network between two machines.
