# M2f: floating

**Status:** done (planned 2026-12-23, built 2026-12-24). The design is as built; how it was checked, what it costs, and the known limits are below.

**Goal:** ships meet water as real ones do. A boat floats at the draught its weight asks for, leans under a load, swamps and capsizes when it is overloaded on one side. A hull keeps the sea out, unless it has a hole. A submarine dives, holds its depth and surfaces. This ends M2.

**Builds on:** M2a (the physics core), M2b (terrain fed to it), M2c (drawing), M2d (people aboard), M2e (seat and controls).

---

## What the player gets

| Part | What it does |
|---|---|
| **Any hull** | Floats by the water it displaces. Wood floats by itself; metal and stone only as part of a hull that keeps enough water out. Closed or open at the top, it is dry inside: the sea is neither drawn nor felt there. |
| **Hull Plating** | A light steel box (800 kg/m³) to build hulls from. A solid iron block weighs ten times as much, and an iron hull one block thick would have to be about 45 blocks across to float. |
| **Propeller** | Pushes with up to 200 kN, only under water, and less the faster the ship already goes. |
| **Rudder** | Turns the ship by the water that flows past it, so only while it moves. Upright it steers; lying flat it makes the ship dive and climb. |
| **Ballast Tank** | Takes up to 900 kg of water aboard. |
| **Pump** | Fills and empties the ballast tanks, and by itself pumps out the hold next to it. |

Through a hole below the waterline, water runs in as fast as the hole's size and depth let it. Bulkheads and closed doors hold it back; hatches and open doors let it on. Water that gets in is seen, felt and weighs. Air that can't get out stays: a boat that lands upside down floats on what it caught.

**Keys, while seated**, besides those of [M2e](2026-12-23-m2e-flight.md):

| Key | Does |
|---|---|
| Space / Ctrl | Propellers ahead / astern: with propellers, the throttle goes below zero. It stops at zero first; let go of the key and press it again to go on |
| A / D | Turn the upright rudders left / right |
| W / S | Turn the flat rudders to dive / climb |
| H / N | Empty / fill the ballast tanks: rise / dive |

With assist on, a ship that was made to dive holds the depth it is left at, until its tanks are empty again. The panel shows, in the water, the draught or the depth, the water aboard, how full the tanks are, and the buoyancy: what would still lift the ship if it were wholly under water. A submarine dives once that is below nothing.

## What the probe found

The overview asked for a probe before the design: buoyancy, drag and flooding in the real core, on boats, logs, hulls with holes and submarines.

| Question | Found |
|---|---|
| Does a ship rest at Archimedes' draught? | Yes, within 1 cm: rafts of planks and wool, boats of planks and of hull plating. |
| Does it gain energy? | It did. Rapier splits a step into four, so in one step a body moves only 5/8 as far as a spring's force needs to stay stable, and a ship rocked harder and harder. **Reading the water's forces half a step ahead cures it**: every boat came to rest and went to sleep. |
| Is a roll right? | A plank boat 5 wide rolls once in 7.7 s; worked out by hand from its mass and shape, 7.5 s. |
| Does shape matter? | A single log floats on its edge, at 45°, as real square logs do. A boat with stones on one side leans; with 8 blocks of stone it rests at 26°, with 12 it swamps, with 16 it is upside down. |
| Do light ships and hard impacts stay sane? | Yes: wool (100 kg/m³) rests, and a boat that hits the sea at 100 m/s stops in a second. Drag must be solved for, not added up, or it would throw such ships back out. |
| What does it cost? | Per step, 4 µs for a 117-block boat, 85 µs for 4,254 blocks and 270 µs for 13,974; a ship at rest sleeps and costs nothing. Working out a hull after a block change takes 1 ms for 800 blocks and 28 ms for 13,974, on the physics thread. |

## Design

### 1. A hull is boxes of air with openings between them

When a ship first meets water, and after each block change, the core splits the ship's box into its **solids**, the **spaces** between them, the **openings** those join by, and the outer **skin**:

- A space is a box of air at most 8 blocks long, so it is convex. At any tilt, water that comes in through one opening reaches the next once it stands as high as that one's lowest point, and the level within one space is one plane. That alone gives gunwales, half bulkheads, hatches and doors, whatever way the ship lies; there is no search for "compartments" and no special case for open boats.
- Blocks that fill part of their cell count as their collision boxes do. A glass pane or a closed door divides its cell in two, so it holds water back; an open door, a fence or a ladder doesn't.
- Air that looks out along four or more of the six directions belongs to the outside, which leaves out most of the box around a ship.
- A space is **inside** if water upright comes to it only over a sill. (Openings that are small for their space, such as holes and doors, don't count here: a hull with a hole is still a hull.)

### 2. Water runs through openings at every step

Each space holds an amount of water; how high it stands follows from the space's tilt. Through each opening runs `0.6 · area under water · √(2 g · difference in height)`, never past the point where both sides are level. Where water comes in below the highest point air could leave by, it stops: trapped air holds it back. (Air isn't compressed; see *not in M2f*.)

### 3. Forces

At every step, half a step ahead of the ship:

- **Buoyancy and weight:** each solid and each space displaces the water around it, and the water in a space weighs, where it is. Exact at every tilt: how much of a tilted box is below a level surface has a closed form. Water that runs to the low side makes a flooded ship as unstable as it should be.
- **Drag:** each patch of skin under water is pushed back by ½ρv² where it moves into the water, less where it moves away from it, and a little along it. Its slope is smoothed over the blocks around it, so a bow that narrows in steps cuts through water as a slope would. A small part that is linear in speed stands for the waves a rocking ship makes; without it ships would never come to rest.
- **Water that moves along:** a hull has to push water aside to speed up, and flood water and ballast must be carried. Their mass goes into the same 6 × 6 system as the drag, which is solved, so neither can overshoot.

A ship whose speed and acceleration are both next to nothing may sleep; the core wakes it when the water or a block near it changes.

### 4. The world's water

Terrain sections already go to the core; now each brings how full of water its blocks are, in ninths, as vanilla draws them (a still surface is 8/9 up its block). Falling water counts as none. For each ship, the core reads how high the water stands in each column under it; at sea that is one number. Sections are fed upwards until the water ends, since a submarine must know how deep it is.

When a ship is assembled in the water, the blocks it was made of leave a hole in the sea, and so does its dry inside. The sea closes there at once. The spaces inside start with the water that stood in them: a hull built in the sea and never pumped out starts flooded.

### 5. Inside a hull

The server sends the clients near a ship its inside spaces (when its hull changes) and how high water stands in each (as it changes). Server and client then answer the same questions the same way:

- **Entities:** vanilla works out what fluid an entity is in at one place (`EntityFluidInteraction.update`). Whoever is in a ship's inside space gets that space's water instead of the world's: none in a dry hull; in a flooded one they swim, and stay aboard.
- **The view:** the same for the camera's fluid. In a dry space below the surface, distant things keep the sea's fog, so that windows look out into the sea.
- **The sea's surface:** vanilla's own boats hide the water in them with a patch that only fills the depth buffer (its *water mask* phase). The part of the sea's surface that lies in a ship's inside spaces is worked out each frame and drawn as such a patch. It needs no change to shaders or terrain meshes, so it should work with Sodium as it does in vanilla.
- **Water in the hull** is drawn as a surface at its level, clipped to its space.

### 6. Parts

Propellers and rudders act in the core at 60 Hz, since how they push depends on how the ship moves: a propeller's push falls to nothing at 20 m/s, and a rudder is a plate turned up to 35° into the flow. Ballast and pumps are worked by the server's tick, which tells the core each tank's mass. Depth is held by ballast alone: the server aims for the vertical speed that brings the ship back to its depth, and fills or empties the tanks. Pumps are slow, so it plans with their rate: it takes on no more speed than they can take away again.

### 7. Saved with the ship

The water in each inside space and the tanks' fill. After a block change the new hull takes over the old one's water, cell by cell.

## How it was checked

| Check | What it covers |
|---|---|
| 24 floating tests in `we-physics` | Every row of the probe's table; holes against the formula, bulkheads, doors, trapped air, conservation of water, changes of hull, the parts |
| 8 floating and 7 parts GameTests, 103 with the rest | The server's side: the sea closes, water aboard is carried and saved, entities feel the ship's water, the parts worked by a pilot, what clients are told, and the two ships below under *Trying it* |
| `FloatClientGameTest`, `SailClientGameTest` | One real client, with pictures: an open boat, a hole in it, a submarine from inside; both driven by the keyboard |
| All eight client tests with **Sodium 0.9.4 and Lithium 0.26.6** together, and the GameTests with Lithium (by hand) | Other mods |
| Two real clients in one submarine over LAN, either of them with 80–140 ms of uneven delay each way (by hand) | The exit test, below |

**The exit test:**

| Criterion | Result |
|---|---|
| A boat floats level | A 70 t plank boat rests level, 1.56 m deep: as deep as it weighs, within 2 cm |
| It carries its load | 52.5 t of stone spread over its floor: still level and dry, 2.73 m deep |
| It capsizes when overloaded on one side | Four of those stones on one side make it lean, all 21 of them turn it over |
| A submarine dives, holds its depth and surfaces | By its tanks alone, with depth held within 10 cm, and it floats afterwards as it did before |
| The same with two players | One dives, steers and surfaces while the other walks and jumps in the hold, then both walk. Nobody leaves the ship or gets wet for a single tick, and both clients agree on where each stands |

What the checks in real clients found, all fixed:

- **A strip of sea was left inside a boat** when the eyes were just above the waterline. Vanilla draws water 1 mm lower than it is, and the camera's near edge cut the hiding patch off before the sea.
- **A floating submarine took on water by itself:** when it bobbed under for a moment, assist began to hold it there. Now only a ship that was made to dive is held.
- **From inside a dry hull** the sea's fog hid the hull's own far end.

## What it costs

In the universe on 4 cores that also drew the picture in software; boats of 117 planks with a propeller:

| Per server tick, mean | All ships together |
|---|---|
| 20 boats at rest (budget: 2 ms) | 0.24 ms |
| The same with 100 pigs aboard | 0.7 ms |
| 20 boats under way with 100 pigs aboard | 1.3 ms |
| 20 boats with holes, filling up | 1.4 ms |

Physics takes 2–3 ms a tick for 20 moving boats, on its own thread. Asking whether an entity is in a hull and how deep in its water costs less than 1 µs.

## Trying it in the game

In a new world with World Type **World Engine**, in creative mode. Build where the sea is deep enough, with the floor in its top layer of water, so that the hull is dry inside. All that touches becomes part of the ship, except natural ground.

**A boat**, of *Hull Plating*:

1. A hull 5 wide, 11 long and 4 high, open at the top, its bow pointing the way you look. A *Pump* in the floor, in the middle and just behind the bow, balances the stern and pumps out what water gets in.
2. On the outside of the stern, two *Propellers* in the lowest row, with their blades pointing back, and between them two plates, one above the other, with a *Rudder* behind each.
3. A *Control Seat* inside that looks at the bow, and a *Ship Core* in place of one block of the floor. Use the core, then the seat.
4. Space goes ahead, Ctrl slows down and goes astern, A and D steer.

**A submarine:**

1. A closed box 5 wide, 5 high and 7 long. In its floor, 5 *iron blocks* in a cross. In the bow, a window of glass 3 wide and 2 high.
2. Inside, 15 *Ballast Tanks* on the floor, on them a *Control Seat* that looks out of the window, and 3 *Pumps* at the back.
3. At the stern, a *Propeller* in the middle, and a *Rudder* on each side wall. Use the rudders with an empty hand until they lie flat.
4. A *Ship Core* in place of one block of a wall (not of the iron). Use the core, then the seat.
5. Hold N until it is under water and let go: it holds its depth. H brings it up again.

For a submarine of your own, watch *Buoyancy* on the panel: with empty tanks it must be above nothing, but less than the tanks take (0.9 t each). Iron in the keel makes it heavier and keeps it upright.

## Not in M2f

- Waves, and water that moves by itself: the sea is flat. Fluid dynamics is revisited after 0.1 (ROADMAP §8).
- Air under pressure: trapped air keeps its volume at any depth, and nobody runs out of air in a closed hull.
- Ships don't push the world's water aside where it is only a block or two deep, and lava doesn't carry ships.
- Hulls crushed by depth (with M3's structural breakup).

**Known limits:**

- Without *Improved Transparency*, a glass block of a hull below the waterline may be missing when it is seen from above through the open top.
- Sea plants and the like go on through a ship's hull: only water is kept out.
- A submarine with little of it above the water bobs for up to a minute after it comes up.
- The blocks have no recipes yet.

**Not checked:** how it looks and feels on a real graphics card, the sounds by ear, and a network between two machines.

**Checked afterwards: a real dedicated server** (2026-12-24, after the owner accepted Minecraft's EULA). The built jar on a Fabric 26.3 server, with two players over a link 80 to 140 ms slow each way:

- They sit, dive, steer, come up, get up and walk about in the submarine: both are aboard on every tick, never in the water, and nobody is kicked for flying.
- One leaves and comes back: in the same place aboard. The server stops and starts again with both aboard: both come back where they were.
- That turned up three faults, all fixed:
  1. A client could crash when its server closed: its ships' meshes were thrown away on the network's thread while they were being drawn.
  2. Whoever sat in a seat when the server stopped, or quit a single-player world sitting, came back a tenth of a block inside the floor and fell through it. They now come back beside the seat, as those who only leave a server do. (Since [M3](2026-12-24-m3e-exit-test.md#added-after-the-test), both come back in the seat.)
  3. Fast ships could fall through the ground. See decision 7 of the [M2 overview](2026-11-24-m2-overview.md).
- For its first second or two a server closes every connection, as vanilla's does. It takes longer with ships: it loads each one, and the ground around it, before anything moves.
