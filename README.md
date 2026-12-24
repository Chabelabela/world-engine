# World Engine

A Minecraft (Java Edition 26.3, Fabric) mod that turns the game into a physically simulated universe: planets you can walk all the way around, spacecraft built from blocks that fly real orbits, and worlds that keep evolving without you. A Rust simulation core runs alongside Minecraft. The mod calls it through Java's Foreign Function & Memory API.

**North Star:** build a spacecraft, launch from a procedurally generated planet, reach orbit, fly to its moon, land, and come home, all in one continuous simulation with no loading screens.

**Status:** M0 (foundations) and all of M1, the spatial engine (M1a, M1c, M1d, M1e-1, M1e-2 and M1f), are built and green in CI on Linux, Windows and macOS, including GameTests in a headless server and, on Linux, a client GameTest under a virtual display. The M1b frame-handoff spike ran, and its design record, [ADR 0001](docs/adr/0001-frames-and-handoff.md), is accepted. Creating a world with World Type **World Engine** gives a universe level with the home planet and its moon, and you can walk or fly across its seams onto the neighbouring cube faces. The terrain carries on across each seam in an overlap band, a turned copy of the neighbouring face, and blocks placed or broken there are mirrored onto that face. The sun rises and sets with the planet's spin: local time follows longitude, each planet keeps its own day, and the sky is turned to your latitude. The manual in-game checks of M0 and M1 passed on 2026-11-24. M2, physics and ships (M2a to M2f), is built and green in CI: a Rust physics core on Rapier, ships on the server, ships drawn on the client, riding and building aboard them, flying them, and boats and submarines. A *Ship Core* block turns the structure it is part of into a ship, which falls, tumbles, comes to rest on the terrain and is saved with the world. Players near a ship see it move, with its block entities and the world's light, and `/worldengine ship` lists and launches ships. Players stand, walk and build on ships while they fly, turn and tilt, alone or together. Thrusters, reaction wheels and a control seat fly a ship, over a planet's seams too. In water, a ship floats as deep as it weighs, leans under its load, swamps through holes and capsizes; its hull keeps the sea out, and propellers, rudders, ballast tanks and pumps drive a boat or a submarine. M3, the planetary system (M3a to M3e), is built and green in CI: ships fly from the ground into real orbits about the home planet and its moon and back with everyone aboard, on exact paths that are saved with the world, and time there can be warped up to 100 times. In orbit the crew floats, or stands with an artificial-gravity block, and sees the planet, the moon, the sun and the stars where they are. A map and the flight panel show where a ship goes. How to fly a rocket into orbit is [written down](docs/superpowers/plans/2026-12-24-m3e-exit-test.md#trying-it-in-the-game). M2 and M3 were checked with scripted real clients; nobody has judged yet how they look and feel on a real graphics card.

| Document | What it is |
|---|---|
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

## Building

Prerequisites: Rust stable ≥ 1.85, JDK 25.

```bash
cd core && cargo test --workspace     # Rust core
cd mod  && ./gradlew build            # builds the core for this machine, runs all tests and GameTests, makes the jar
cd mod  && ./gradlew runClient        # dev client using the freshly built core
```

`build/libs/world-engine-<version>.jar` bundles the core for the machine that built it. CI produces a jar for Windows x64 and Linux x64/arm64 on every push (the `world-engine-mod-windows-linux` artifact). It does not work on Macs: there the game starts, but the mod stays inactive. For a jar that also holds the macOS arm64/x64 libraries, start the CI workflow by hand with *macos* ticked. GitHub offers that button once this workflow file is on `main`, and the run needs a free Mac runner.
