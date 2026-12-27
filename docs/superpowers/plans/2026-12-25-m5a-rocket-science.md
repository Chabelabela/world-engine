# M5a: rocket science in the core

**Status:** done (2026-12-25). A design record: what was built, how it was checked, and its limits.

**Goal:** the core knows all the physics that a mission to the moon and back needs, before any of it has a block.

**Builds on:** the [M5 overview](2026-12-25-m5-overview.md), decisions 1, 3, 4 and 5.

---

## What there is

| Where | What |
|---|---|
| `we-sim/atmosphere.rs` | The home planet's air by altitude: Earth's standard atmosphere, 28.3 times lower, three times as dense, gone at 2,400 m. The moon has none. |
| `we-physics/air.rs` | What air does to a hull: pushes on what faces it, pulls a little on what faces away, and rubs along the rest. |
| `we-physics/parts.rs`, `flying.rs` | Engines, gas jets, wings and control surfaces, parachutes, legs and wheels, and the tanks they burn from. |
| `we-physics/steering.rs` | Wheels, swivelling engines, control surfaces and jets turn a ship together, and hold its nose in a direction. |
| `we-physics/six.rs` | All that slows a ship, as one 6 × 6 matrix, solved together with its motion. |
| `Sim::set_heading`, `Sim::split_ship` | Prograde, retrograde and six more, in both frames; and one ship becoming two, on the ground and in orbit. |
| ABI v16, `NativeCore` | `setShipParts`, `setShipTanks`, `setShipHeading`, `splitShip`; and every ship's state now has its mass, its tanks, the air around it and how it moves through that. |

## How it works

- **Drag comes from the hull's patches** of M2f, each pushed by its area, its angle to the air and how much of it nothing stands in front of. No block has a drag number.
- **Everything that slows is solved for, not added.** Air, parachutes, wings and the damping of legs go into one matrix with the ship's mass. However big a parachute is, it can't push a ship backwards within a step, so nothing shakes.
- **Engines** burn 2.7 kg of oxidizer with each kilogram of fuel, a block of one with a block of the other, from the tanks with their number, evenly. Thrust falls as the air gets denser. The ship gets lighter as it burns, and its centre of mass moves.
- **Wings** lift by their angle to the air, up to a stall at 17°, and then lose most of it.
- **Parachutes** open within 2 s once there is air to fill them, and never pull harder than their lines hold.
- **Legs** are springs that look for the ground below them. Each carries its share of the ship's mass. Feet grip and wheels roll.
- **Steering** gives each part its share by what it can do. Gas jets come last, because what they use is gone.
- **The level's grid is stretched** (ADR 0001), so real speeds are a little higher than the grid's. Air has to count the real ones, or the drag changes by 13% where a ship goes to orbit. The tests found that.

## The mission

A test flies it with an autopilot that does what a pilot can do: throttle, steering, dropping a stage, legs, parachutes. A rocket of 103 t, with two stages and a capsule:

| Leg | Δv used | Notes |
|---|---|---|
| Pad to a 3 km orbit | 454 m/s | 13 s under thrust, coasting, then 4 s more |
| To the moon | 78 m/s | |
| Capture and landing | 97 m/s | lands with 528 m/s left |
| Back to an orbit of the moon | 85 m/s | |
| Home | 21 m/s | with 422 m/s to spare |
| Air, parachutes, splashdown | 0 | in at up to 389 m/s, at most 53 m/s² in the air, down at 6.2 m/s |

That is 735 m/s in all. 2,123 seconds of flight take half a second to compute.

## Checked

| What | Result |
|---|---|
| Terminal speed, drag of a cube, a tower with a nose and one without, against known figures | cube 0.84, flat end 1.28, stepped nose 0.52 |
| The rocket equation, thrust at sea level and in a vacuum, engines that run dry | within 1% |
| A plane glides, stalls, and is steered by its surfaces alone | yes |
| Drop tests on legs, rolling and braking, a slope | stands without shaking |
| The same flight in the level and in orbit, in air, with a parachute out | within 0.3 m/s |
| Eight directions held in both frames | within 0.03 rad |
| A spinning ship coming apart in orbit | both parts where they were, to 1 µm |
| 20 rockets of 1,000 blocks each in thick air, engines, wings and jets at work | 0.49 ms per tick |
| The same 20 standing on their legs | 0.62 ms per tick |

The budget is 8 ms per tick.

## Limits

- Air has no wind. It turns with the planet.
- Nothing is supersonic. The fastest ship in thick air is slower than sound.
- One part's wake doesn't reach another part.
- A wing doesn't shade a control surface, and the ground doesn't help a wing.
- Air is felt by the outer hull alone: a hole doesn't let it in.
- ~~The mission is flown with one rocket so far.~~ Since M5h a heavy one and one without stages fly it too.
