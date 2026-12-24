# M3c: the crew in orbit

**Status:** done (2026-12-24). A design record: what was built, how it was checked, and its limits.

**Goal:** whoever flies into orbit floats there, unless their ship has artificial gravity, and sees what is really outside: a black sky, the stars, the sun, the planet and the moon.

**Builds on:** the [M3 overview](2026-12-24-m3-overview.md) and [M3b](2026-12-24-m3b-orbit-on-the-server.md).

---

## What there is

| Where | What |
|---|---|
| `Pull`, `Weight` | What pulls on those aboard a ship in orbit, and how they get about without weight. |
| `ArtificialGravityBlock` | With a redstone signal, everything aboard its ship has its weight in orbit. |
| `Outside`, `Daylight` | How far the sky has turned into space at a place, and whether the sun shines there. |
| `Globe`, `Globes` | What a planet looks like from far away. The server works it out, and tells each client once. |
| `SpacePayloads` | The two packets of space: `Orbit` (where a ship is and how it moves) and `Planet` (a globe). |
| `OrbitTrack` | A client's own reckoning of where a ship in orbit is. |
| `SpaceView`, `GlobeRenderer` | Which way the sun, the stars and the planets are from the camera, and the drawing of the planets. |
| `CameraRoll` | Eases the camera from one "up" to the other when a tilted ship goes into orbit or comes back. |

## How it works

### Weight
- A ship that coasts pulls on nobody, so everything aboard floats: players, creatures, dropped items, arrows.
- Its engines do pull: whoever floats falls behind while they burn, as hard as the ship speeds up.
- With an artificial-gravity block that has a signal, everyone stands on the floor as on the ground, and the engines aren't felt. Its reach is the ship's box and a little around it.
- Players float where they look. Near something solid they push themselves along, about as fast as they walk. Away from everything they have the little jets of their suit, up to 8 m/s. A line keeps them within reach of the ship.

### The sky
- Between 700 and 1,150 m above a planet the sky turns into space: the blue, the fog, the clouds and the rain go, and the stars come out. All mountains end below that, and a ship goes into orbit above it. So at the switch itself there is nothing left to change.
- Aboard in orbit it is day in the sunlight and night in the planet's shadow, for the light as well as for anything that asks what time it is.
- The sun and the stars are Minecraft's own, turned to where they really are.

### The planets
- A globe has 256 × 256 cells on each face for home and 128 × 128 for the moon, each with the colour that a map has for the real ground there. That is finer than the overview had it (64 × 64), as those cells were too coarse from 1.5 km up.
- They are lit by the sun, with a dusk, and the night side isn't quite black.
- The moon in the sky is that same globe, at its real place and with its real phase. It takes the place of Minecraft's moon, also as seen from the ground.

### Where the ship is
- A client gets a ship's place, speed and spin, and works out by itself where it is from then on, with the same code as the server. A new packet is only sent when that has become wrong by half a metre or a tenth of a degree, and every two seconds.
- Small corrections are glided into, so nothing is seen of them.

## Faults found on the way
- **A ship in orbit lit itself:** it took the light around it from its own blocks in the shipyard, and so was half dark by day.
- **Rain on the ground was seen and felt in orbit:** snow fell in space, and the light aboard was dimmer.

## Checked

| What | How | Result |
|---|---|---|
| Floating, falling behind the engines, standing with gravity | server tests | as described above |
| Through the switch with a tilted, turning ship, every tick | client test | the sun, home, the moon and the camera's "up" never jump |
| What is seen by day, by night, from high up, from the moon | client test | screenshots looked at; day, night and the sun also measured |
| Rain on the ground | client test | the same light in orbit with and without |
| Warp at 100 times | client test | the ship moves evenly, and ends up where the server has it |
| Packets for a ship in orbit | server test | 240 B/s turning, 1.2 KB/s under thrust, 75 B/s in warp (budget: 2 KB/s) |
| The globes | server test | seas where the ground is under water; 0.7 s for home and 0.1 s for the moon, in the background |

## Known limits
- The globes are a stand-in until M4 draws the real terrain. From 1.5 km up their cells can be seen.
- Between about 700 m and the switch the real ground near the ship and the globe behind it are both there, and don't match at the edge of the view.
- Planets don't cast shadows on each other: there are no eclipses.
- The roadmap's first version had engines not felt by those who float. They are, as it came with the rest.
