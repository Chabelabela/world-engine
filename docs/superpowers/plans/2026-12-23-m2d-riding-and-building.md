# M2d Riding and Building Aboard — Design Record

**Goal (M2 overview):** stand, walk and build on moving, turned ships, alone or with others.

**Status: done** (2026-12-23). Unlike M2a–M2c, this phase has no step-by-step plan that replays the code. It was drafted, tested in the game and corrected in the repository itself, in two parts: riding (`332dfd7`) and building. This document says what was built and why, how it was checked, how to try it, and what it can't do.

---

## What it does

- **Riding.** Whoever lands on a ship is aboard: carried along with it, turned with its heading, and standing along its deck. They walk, jump, sneak at its edges and duck under its ceilings as in the world. They stay aboard while they jump or fall near it. Whoever leaves goes on with the ship's speed.
- **Building.** Players aim at a ship's blocks, place, use and break them as in the world, however the ship is turned and however fast it flies. The ship grows past the box it was assembled in, and its body (shape, mass, centre of mass) follows, moving on as it did.
- **What blocks do aboard.** Chests open and close, torches burn and light the ship, sand falls onto the deck, drops land aboard, arrows stick, and sounds and particles come from where the ship is.
- **Several players** see each other at their places in the ship, leaning with it, and see each other's building, cracks and open chests.

## Design

### Riding (`ship/ride`, client `ClientRiders`)

1. **An entity aboard has a place in the ship** (`Riding`). Each tick the ship first carries it (its position, and its heading by the ship's turn), and then it moves itself. Its own velocity is relative to the ship.
2. **Collision is worked out in the ship's frame** (`ShipCollider`), with the entity's box standing along the ship's axis nearest to up. So a deck is as flat for its walkers as the ground. Walking runs along the deck; falling runs down in the world.
3. **Each side decides for what vanilla has it decide for:** a client for its own player, the server for everything else. A place in a ship is sent as such (`Aboard`, `Riders`) and never as a world position, which would be out of date on arrival.
4. **No ship entity to ride.** The overview wanted that evaluated first, because vanilla exempts passengers from its movement checks. Passengers can't walk, so it would have solved nothing. Instead the server compares a player's moves with where they were in the ship, so vanilla's checks stay on and work at any speed.
5. **A teleport that hasn't been confirmed moves along with the ship** (ADR 0001's resend case).
6. **A player who logs out aboard** is saved with their place in the ship, and comes back to it.

### Building (`Plots`, `ShipAim`, `ShipHit`, `ShipUse`)

1. **A ship's blocks are ordinary blocks in its plot,** so vanilla's own code uses, places, breaks and ticks them. World Engine only translates places: in the plot for blocks, at the ship for whoever sees, hears or stands there.
2. **Aiming** casts vanilla's ray in each ship's frame, from where that ship is *drawn* at that moment.
3. **While a player uses a ship's block they seem to be in the plot,** where and turned as they are in the ship. So furnaces face them and slabs go where they point. This lasts for one call, and nothing is told of it.
4. **Reach, and what stands in the way,** are measured in the ship's frame.
5. **The ship is built again when its shape or mass changes,** at most once a tick, and one tick less often for every 4,096 blocks. The new body takes over position, turn and spin, with the velocity of its new centre of mass. A ship with no block left is gone. One with nothing solid left falls apart into drops.
6. **A client sees its own changes at once.** They are guesses drawn over the server's copy until the server's answer, as vanilla does in the world. A guess with no answer after five seconds is dropped.
7. **Things that appear in a plot** (drops, what a dispenser shoots) appear at the ship instead, with its speed.
8. **Particles live in the plot and are drawn at the ship,** in its light. Sounds move along with it.

### Measured: building a ship's body again

| Blocks | Server thread | Whole tick (GameTests, all on one thread) |
|---|---|---|
| 1,000 | 0.4–1.5 ms | 1–3 ms |
| 9,261 | 2–5.4 ms | 6–18 ms |
| 32,767 | 3.4–12.3 ms | 18–60 ms |

In the game the rest runs on the physics thread. M2e's performance pass looks at the largest ships again.

## How it was checked

| Check | What it covers |
|---|---|
| 13 riding and 11 building GameTests (`RideGameTests`, `BuildGameTests`), 66 with the rest | The server's side: carrying, collision, boarding rules, growing and vanishing ships, drops, arrows, chests, sand |
| `ShipFrameTest`, `ShipColliderTest` | The geometry |
| `RideClientGameTest`, `BuildClientGameTest` | One real client, with keys and mouse, on a ship that flies, turns and is tilted, up to 100 m/s |
| The same two with Sodium installed (by hand) | Sodium |
| Two real clients on one ship over LAN (by hand), directly and with 100 ms of delay added each way | Each sees what the other does; the blocks of both match the server's |

What the checks in a real client found, all fixed:

- **Cracks weren't drawn on ships:** ships were drawn after them, over them. Ships now come first in the solid phase.
- **Cracks in chests weren't drawn:** the ship's block entities weren't told of them.
- **At high speed a client could place a block into its own player's body.** It looked for who stands in the way where the ship is now, while everyone aboard was still where the last tick left them. The server refused the block, but with a delay on the connection nobody could build upwards at 100 m/s.
- **New meshes waited for the next tick:** they now show in the next frame.

Everything here ran on software rendering. How smooth it looks and feels on a real graphics card is still to be judged.

## Trying it in the game

In a new world with World Type **World Engine**, in creative mode:

1. Build a deck of about 9 × 9 planks on the ground, with a *Ship Core* in it. Stand on it and use the core. The chat names the ship; you still stand on it.
2. `/worldengine ship velocity 1 5 12 0`: it lifts off with you on it. Walk, jump and sneak at its edge.
3. While it flies or lies tilted, place and break blocks, build out over its edge, and build up under yourself.
4. Put down a chest and torches; open the chest, and wait for night. Shoot an arrow into a wall, and let sand fall onto the deck.
5. Use the core again: it tells the ship's number and its block count.
6. Save and quit while aboard, and open the world again: you are where you were on the ship.
7. With a second player (Open to LAN), do all this together.

## Known limits

**For later phases**

- **A ship cut in two stays one body** until M5, and explosions don't damage ships until then.
- **Ships and those aboard don't cross planets' seams** until M2e (since then they do).
- **No liquids can be poured aboard,** and any that get there run off (M2f looks at water in ships).
- **Beds, respawn anchors, item frames, paintings and cushions** can't be used or put up aboard; the game says so.

**Blocks and building**

- Pressure plates, tripwires and other blocks that act on whoever is *in* them don't notice those aboard. Rails and hoppers that pick up drops are only roughly right.
- A block of the world can be placed into a ship; the physics then pushes the ship out.
- A ship can't be built past its plot (512 blocks wide) or 32,768 blocks.
- Particles from a ship's blocks fall along the ship's own down.

**Those aboard**

- Others' hitboxes stay along the world's axes, however they lean.
- Mobs don't find paths across a ship, and mobs without AI never board one.
- Vehicles that players steer aboard a moving ship lag behind it, and their passengers don't look round with the ship.
- Others turn about three ticks late.
- Jumping on a steeply tilted deck goes straight up in the world, so building up under oneself there is harder.

**Drawing**

- It rains inside ships, and nothing aboard casts a round shadow on a ship.
