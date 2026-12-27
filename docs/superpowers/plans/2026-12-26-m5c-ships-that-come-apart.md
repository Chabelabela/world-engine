# M5c: ships that come apart

**Status:** done (2026-12-26). A design record: what was built, how it was checked, how to try it, and its limits.

**Goal:** a rocket drops its stages, and whatever is no longer joined to a ship becomes a ship of its own, with whoever is aboard.

**Builds on:** the [M5 overview](2026-12-25-m5-overview.md) and [M5b](2026-12-25-m5b-rockets-and-planes.md).

---

## New block

| Block | What it does |
|---|---|
| Decoupler | Holds two parts of a ship together at its two ends until it is fired. Then it lets go and pushes them apart. A layer of them lies the same way if each is put beside the last. |

## How it works

- **Stages find themselves.** Whatever hangs together without a set decoupler in between is a stage. The one with the Control Seat (or else the Ship Core) is the last. The pilot drops the outermost with **V**, and all that is as far out as it, such as a pair of boosters, goes at once.
- **Each stage feeds its own engines.** Tanks don't feed engines across a set decoupler, and only the outermost stages burn.
- **A redstone signal** fires one decoupler at any time, on whichever stage it is.
- **Anything can come apart**, not only stages. When blocks are taken away and what is left no longer hangs together, each piece of four blocks or more becomes a ship. Smaller bits turn into items, unless a decoupler let go of them.
- **Each piece goes on as it was**: where it was, as fast and as tilted, with what is in its tanks, and with the push of the decouplers shared between both sides by their mass.
- **Everyone stays with what they stand on.** Whoever floats beside a ship in orbit goes with the piece next to them.
- **No blink on the client.** The server says which blocks went where. Each client draws the old mesh in both places until the new ones are ready.
- **Ships in orbit see each other** up to 1 km away, and see those over the ground below. All clients work out where ships are from one shared clock, so that two of them side by side don't shake.
- **The panel** shows how many stages are left, and the speed left for this stage and for all.
- **The camera outside** glides to its new place when the ship changes its size.

## How to try it

1. Build a rocket from the bottom up: engines, tanks, a layer of Decouplers, one engine, tanks, another layer of Decouplers, then a cabin with the Ship Core and a Control Seat.
2. Use the Ship Core, sit down and take off.
3. When the panel says that this stage has no speed left, press **V**. Press **F5** to watch it fall away.

## Checked

| What | Result |
|---|---|
| Three stages and two boosters are dropped from the outside in, and each burns its own tanks | right |
| Momentum before and after a stage is dropped, on the ground and in orbit | the same |
| A deck sawn in two, and one with blocks taken out where others still hold | two ships; still one |
| Crew, animals, items and whoever floats beside the ship | each with their own piece |
| A ship reloaded after a restart | knows its stages |
| Server GameTests | all 149 pass |
| A real client: the first stage dropped at 1,330 m, with the rocket reaching orbit four ticks before it | the pilot doesn't move, and the stage is in sight every tick |
| A real client: the second stage dropped in orbit, with someone beside it | they go with it, and see the rocket within 0.3 m of where it is |
| Two players on a dedicated server, one on each part, over a slow network, on the ground and in orbit | both stay exactly where they are, on the ship they stand on, with no tick without one (since a fix in M5h) |
| Cost: a ship of 32,768 blocks breaks in two | one tick of about 0.1 s, once; 25 ms for one of 4,096 (since M5e, which keeps places for the pieces ready) |

## Limits

- Dropped stages stay as ships, and keep the chunks around them loaded. `/worldengine ship remove <id>` takes one away. Those that come down through the air may burn up on the way since M5d.
- The crew of another ship in orbit isn't shown, and one can't board another ship there. Docking comes later.
- Ships in orbit are seen up to 1 km away.
- At most 16 ships come of one at once. The smallest bits beyond that become items.
