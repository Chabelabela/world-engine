# World Engine

A Minecraft (Java Edition 26.3, Fabric) mod that turns the game into a physically simulated universe: planets you can walk all the way around, spacecraft built from blocks that fly real orbits, and worlds that keep evolving without you. A Rust simulation core runs alongside Minecraft. The mod calls it through Java's Foreign Function & Memory API.

**North Star:** build a spacecraft, launch from a procedurally generated planet, reach orbit, fly to its moon, land, and come home, all in one continuous simulation with no loading screens.

**Status:** milestones M0 to M5 are built, and green in CI on Windows and Linux. What there is:

- **A universe** (World Type *World Engine*): a round home planet and its moon, whose ground you can follow all the way around. The sun rises and sets by where you are.
- **Ships** built from any blocks around a *Ship Core*. You stand, walk and build on them while they fly, alone or together. They float, sink, break, come apart into stages and are saved with the world.
- **Real orbits**: ships fly from the ground into space and on to the moon, with a map, planned burns and time warp up to 100 times. The crew floats up there.
- **A planet to look at**: beyond Minecraft's chunks the ground goes on to the horizon and curves away, under one sky with haze, sunsets and clouds, from the ground up to orbit.
- **Creative or survival**: all parts can be crafted from what the home planet has, and tanks are filled from canisters.
- **Spacecraft engineering**: tanks, engines, gas jets, decouplers, wings, legs, heat shields and parachutes, air that slows and heats, a cockpit that shows and holds directions, space suits and rooms that hold air.

Scripted real clients check all this, and they draw in software. Nobody has judged yet how M2 to M5 look, feel and run on a real graphics card. What is known not to work is listed under *Limits* in each milestone's last record ([M4](docs/superpowers/plans/2026-12-25-m4f-exit-test.md#limits), [M5](docs/superpowers/plans/2026-12-27-m5h-the-ultimate-test.md#limits)).

| Document | What it is |
|---|---|
| [docs/PLAYING.md](docs/PLAYING.md) | **Start here to play:** how to install it, and how to fly to the moon and back |
| [docs/VISION.md](docs/VISION.md) | The original concept |
| [docs/ROADMAP.md](docs/ROADMAP.md) | The master plan: architecture, the spatial model, milestones M0–M10, risks, open decisions |
| [docs/superpowers/plans/2026-11-20-m0-foundations.md](docs/superpowers/plans/2026-11-20-m0-foundations.md) | Step-by-step implementation plan for milestone 0 (Rust core + Fabric mod + CI), done |
| [docs/superpowers/plans/2026-11-20-m1-overview.md](docs/superpowers/plans/2026-11-20-m1-overview.md) | M1 (spatial engine) overview: phases M1a–M1f, design decisions, spike questions |
| [docs/superpowers/plans/2026-11-20-m1a-foundations-and-frames.md](docs/superpowers/plans/2026-11-20-m1a-foundations-and-frames.md) | Step-by-step plan for M1a: M0 review carry-overs and the `we-frames` cube-sphere math |
| [docs/superpowers/plans/2026-11-20-m1b-handoff-spike.md](docs/superpowers/plans/2026-11-20-m1b-handoff-spike.md) | Experiment plan for the frame-handoff spike, ending in ADR 0001 |
| [docs/superpowers/plans/2026-11-20-m1c-planet-terrain.md](docs/superpowers/plans/2026-11-20-m1c-planet-terrain.md) | Step-by-step plan for M1c: deterministic planet terrain behind a thread-safe batched FFI call, done |
| [docs/superpowers/plans/2026-11-20-m1d-universe-level.md](docs/superpowers/plans/2026-11-20-m1d-universe-level.md) | Step-by-step plan for M1d: the World Engine world type, universe chunk generator, planet layout and GameTests, done |
| [docs/adr/0001-frames-and-handoff.md](docs/adr/0001-frames-and-handoff.md) | ADR 0001 (accepted): frames and the surface ↔ ship handoff, from the M1b spike |
| [docs/superpowers/plans/2026-11-22-m1e1-seam-crossing.md](docs/superpowers/plans/2026-11-22-m1e1-seam-crossing.md) | Step-by-step plan for M1e-1: carrying entities across a planet's seams, done |
| [docs/superpowers/plans/2026-11-22-m1e2-overlap-bands.md](docs/superpowers/plans/2026-11-22-m1e2-overlap-bands.md) | Step-by-step plan for M1e-2: overlap bands at the seams and edit mirroring, done |
| [docs/superpowers/plans/2026-11-23-m1f-time-of-day.md](docs/superpowers/plans/2026-11-23-m1f-time-of-day.md) | Step-by-step plan for M1f: per-planet time of day and a sky turned to your latitude, done |
| [docs/superpowers/plans/2026-11-24-m2-overview.md](docs/superpowers/plans/2026-11-24-m2-overview.md) | Overview of M2, physics and ships: phases M2a–M2f, and the design decisions a Rapier probe measured |
| [docs/superpowers/plans/2026-11-24-m2a-physics-core.md](docs/superpowers/plans/2026-11-24-m2a-physics-core.md) | Step-by-step plan for M2a: the physics core (`we-physics`, its C ABI, the Java bridge and the physics thread), done |
| [docs/superpowers/plans/2026-12-09-m2b-ships-on-the-server.md](docs/superpowers/plans/2026-12-09-m2b-ships-on-the-server.md) | Step-by-step plan for M2b: the Ship Core, the shipyard, block densities, and ships that fall, rest and are saved, done |
| [docs/superpowers/plans/2026-12-10-m2c-seeing-ships.md](docs/superpowers/plans/2026-12-10-m2c-seeing-ships.md) | Step-by-step plan for M2c: ships synced to the players near them, and drawn where they are, with block entities and the world's light, done |
| [docs/superpowers/plans/2026-12-23-m2d-riding-and-building.md](docs/superpowers/plans/2026-12-23-m2d-riding-and-building.md) | Design record of M2d: standing, walking and building on moving ships, how it was checked, how to try it, and its limits, done |
| [docs/superpowers/plans/2026-12-23-m2e-flight.md](docs/superpowers/plans/2026-12-23-m2e-flight.md) | Design record of M2e: thrusters, reaction wheels, the control seat, crossing seams, performance and the exit test, done |
| [docs/superpowers/plans/2026-12-23-m2f-floating.md](docs/superpowers/plans/2026-12-23-m2f-floating.md) | Design record of M2f: boats and submarines, what its probe measured, performance and the exit test, done |
| [docs/superpowers/plans/2026-12-24-m3-overview.md](docs/superpowers/plans/2026-12-24-m3-overview.md) | Overview of M3, the planetary system: phases M3a–M3e, and the design decisions a prototype measured |
| [docs/superpowers/plans/2026-12-24-m3a-orbits-in-the-core.md](docs/superpowers/plans/2026-12-24-m3a-orbits-in-the-core.md) | Design record of M3a: orbits, clocks and the handoff in the core, done |
| [docs/superpowers/plans/2026-12-24-m3b-orbit-on-the-server.md](docs/superpowers/plans/2026-12-24-m3b-orbit-on-the-server.md) | Design record of M3b: ships go into orbit and back, time warp, the moon on its orbit, saving, done |
| [docs/superpowers/plans/2026-12-24-m3c-crew-in-orbit.md](docs/superpowers/plans/2026-12-24-m3c-crew-in-orbit.md) | Design record of M3c: zero-g, artificial gravity and the view from orbit, done |
| [docs/superpowers/plans/2026-12-24-m3d-map-and-orbit-hud.md](docs/superpowers/plans/2026-12-24-m3d-map-and-orbit-hud.md) | Design record of M3d: the map, the orbit on the flight panel, and the keys for time warp, done |
| [docs/superpowers/plans/2026-12-24-m3e-exit-test.md](docs/superpowers/plans/2026-12-24-m3e-exit-test.md) | Design record of M3e: the exit test, how to fly a rocket into orbit, performance, and the known limits of M3, done |
| [docs/superpowers/plans/2026-12-25-m4-overview.md](docs/superpowers/plans/2026-12-25-m4-overview.md) | Overview of M4, planetary rendering: phases M4a–M4f, the design decisions, and the limits on work per frame, done |
| [docs/superpowers/plans/2026-12-25-m4a-far-terrain-data.md](docs/superpowers/plans/2026-12-25-m4a-far-terrain-data.md) | Design record of M4a: the far terrain as tiles, made on the server and sent to clients, done |
| [docs/superpowers/plans/2026-12-25-m4b-the-planet-drawn.md](docs/superpowers/plans/2026-12-25-m4b-the-planet-drawn.md) | Design record of M4b: the planet drawn round, from the chunks' edge to the horizon and from orbit, done |
| [docs/superpowers/plans/2026-12-25-m4b2-edges-of-faces.md](docs/superpowers/plans/2026-12-25-m4b2-edges-of-faces.md) | Design record of M4b-2: trees and snow along the edges of faces, alike on both copies, done |
| [docs/superpowers/plans/2026-12-25-m4c-the-air.md](docs/superpowers/plans/2026-12-25-m4c-the-air.md) | Design record of M4c: sky, haze, sunsets and the rim of the air seen from orbit, done |
| [docs/superpowers/plans/2026-12-25-m4d-the-clouds.md](docs/superpowers/plans/2026-12-25-m4d-the-clouds.md) | Design record of M4d: clouds over the whole planet, done |
| [docs/superpowers/plans/2026-12-25-m4e-what-is-really-there.md](docs/superpowers/plans/2026-12-25-m4e-what-is-really-there.md) | Design record of M4e: real trees and buildings seen from afar, kept with the world, done |
| [docs/superpowers/plans/2026-12-25-m4f-exit-test.md](docs/superpowers/plans/2026-12-25-m4f-exit-test.md) | Design record of M4f: the recorded ascent, other render mods, how to try it, and the known limits of M4, done |
| [docs/superpowers/plans/2026-12-25-m5-overview.md](docs/superpowers/plans/2026-12-25-m5-overview.md) | Overview of M5, spacecraft engineering and the Ultimate Test: phases M5a–M5h, the design decisions and the numbers they rest on, in progress |
| [docs/superpowers/plans/2026-12-25-m5a-rocket-science.md](docs/superpowers/plans/2026-12-25-m5a-rocket-science.md) | Design record of M5a: air, engines, wings, parachutes, legs and splitting in the core, and a headless flight to the moon and back, done |
| [docs/superpowers/plans/2026-12-25-m5b-rockets-and-planes.md](docs/superpowers/plans/2026-12-25-m5b-rockets-and-planes.md) | Design record of M5b: tanks, engines, gas jets, wings, legs and wheels in the game, and how to build a lander and a plane, done |
| [docs/superpowers/plans/2026-12-26-m5c-ships-that-come-apart.md](docs/superpowers/plans/2026-12-26-m5c-ships-that-come-apart.md) | Design record of M5c: decouplers and stages, and ships that come apart into ships, done |
| [docs/superpowers/plans/2026-12-26-m5d-coming-home.md](docs/superpowers/plans/2026-12-26-m5d-coming-home.md) | Design record of M5d: hot air, heat shields and parachutes, and how to bring a capsule home, done |
| [docs/superpowers/plans/2026-12-26-m5e-strength.md](docs/superpowers/plans/2026-12-26-m5e-strength.md) | Design record of M5e: ships that break in crashes, under strain and in deep water, done |
| [docs/superpowers/plans/2026-12-26-m5f-the-cockpit.md](docs/superpowers/plans/2026-12-26-m5f-the-cockpit.md) | Design record of M5f: the ball, the ring of directions to hold, stage figures, and burns planned on the map, done |
| [docs/superpowers/plans/2026-12-26-m5g-the-moon-as-a-place.md](docs/superpowers/plans/2026-12-26-m5g-the-moon-as-a-place.md) | Design record of M5g: craters, weak gravity, vacuum, the Space Suit, and rooms that hold air, done |
| [docs/superpowers/plans/2026-12-27-m5h-the-ultimate-test.md](docs/superpowers/plans/2026-12-27-m5h-the-ultimate-test.md) | Design record of M5h: to the moon and back in one go, three ways, performance, other mods, and the known limits of M5, done |
| [docs/superpowers/plans/2026-12-27-survival-and-a-new-look.md](docs/superpowers/plans/2026-12-27-survival-and-a-new-look.md) | Design record of the recipes, canisters and gauges for survival, and of the new textures and how they are drawn, done |

## Building

Prerequisites: Rust stable ≥ 1.85, JDK 25.

```bash
cd core && cargo test --workspace     # Rust core
cd mod  && ./gradlew build            # builds the core for this machine, runs all tests and GameTests, makes the jar
cd mod  && ./gradlew runClient        # dev client using the freshly built core
```

`build/libs/world-engine-<version>.jar` bundles the core for the machine that built it. CI produces a jar for Windows x64 and Linux x64/arm64 on every push (the `world-engine-mod-windows-linux` artifact). It does not work on Macs: there the game starts, but the mod stays inactive. For a jar that also holds the macOS arm64/x64 libraries, start the CI workflow by hand with *macos* ticked. GitHub offers that button once this workflow file is on `main`, and the run needs a free Mac runner.

## Licence

[MIT](LICENSE). The licences of the libraries in the native core are in the jar, under `licenses`.
