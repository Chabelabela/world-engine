# M2f: floating

**Status:** in progress (planned 2026-12-23).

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
| **Pump** | Fills and empties the ballast tanks, and by itself pumps out the space it stands in. |

Through a hole below the waterline, water runs in as fast as the hole's size and depth let it. Bulkheads and closed doors hold it back; hatches and open doors let it on. Water that gets in is seen, felt and weighs. Air that can't get out stays: a boat that lands upside down floats on what it caught.

**Keys, while seated** (with those of M2e): Space / Ctrl drive the propellers with the throttle, which now goes below zero for astern (it stops at zero first; press Ctrl again); A / D turn the upright rudders and W / S the flat ones; **H / N** empty and fill the ballast tanks (G, planned first, is vanilla's Quick Actions). With assist on, a submerged ship holds the depth it is left at.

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

Propellers and rudders act in the core at 60 Hz, since how they push depends on how the ship moves: a propeller's push falls to nothing at 20 m/s, and a rudder is a plate turned up to 35° into the flow. Ballast and pumps are worked by the server's tick, which tells the core each tank's mass. Depth is held by ballast alone: the server aims for the vertical speed that brings the ship back to its depth, and fills or empties the tanks as fast as the pumps allow.

### 7. Saved with the ship

The water in each inside space and the tanks' fill. After a block change the new hull takes over the old one's water, cell by cell.

## Tasks

1. **Core** (`we-physics`: `level.rs`, `hull.rs`, `water.rs`, `floating.rs`; ABI v8): the probe's code made complete, with tests for every row of the probe's table, for holes against the formula, bulkheads, doors, trapped air, conservation of water, and changes of hull. Propellers, rudders, pumps and ballast.
2. **Server:** feed water; close the sea after assembly; carry, save and load the water aboard; entities feel the ship's water. GameTests.
3. **Client:** sync, the patch over the sea, the water in the hull, camera and fog. Client GameTest with pictures: an open boat, a flooded hold, a submarine from inside.
4. **Parts:** the five blocks, throttle astern, rudders, ballast and depth hold, the panel (draught or depth, water aboard, tanks), sound and bubbles. GameTests.
5. **Exit test and record:** a boat floats level, carries its load and capsizes when overloaded on one side; a submarine dives, holds its depth and surfaces. Two players over a slow connection. With Sodium and Lithium. Twenty boats at sea against the 2 ms budget. Then this plan becomes the design record, and README, ROADMAP and the overview follow.

## Not in M2f

- Waves, and water that moves by itself: the sea is flat. Fluid dynamics is revisited after 0.1 (ROADMAP §8).
- Air under pressure: trapped air keeps its volume at any depth, and nobody runs out of air in a closed hull.
- Ships don't push the world's water aside where it is only a block or two deep, and lava doesn't carry ships.
- Hulls crushed by depth (with M3's structural breakup).
