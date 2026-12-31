# M5g: the moon as a place

**Status:** done (2026-12-26). A design record: what was built, how it was checked, how to try it, and its limits.

**Goal:** whoever lands on the moon can get out, walk about and build there, and it feels like the moon.

**Builds on:** the [M5 overview](2026-12-25-m5-overview.md) and [M4](2026-12-25-m4-overview.md), which draws the moon from afar.

---

## How it works

- **Craters** in seven sizes, from 10 to 640 m in radius. Small ones are bowls, those of 160 and 320 m have a mountain in the middle, the largest have flat floors. What was thrown out lies around their rims. **Dark plains** fill the low ground, with hardly any large craters: the places to land.
- **New blocks:** Regolith, Dark Regolith and Moon Rock. The ground is made of them.
- **Weak gravity:** everything that falls does so with a sixth of its weight: players, mobs, items, sand. A jump goes 5 blocks high and takes 2.7 seconds. Falls hurt a sixth as much. A ship on the moon gives its crew no more weight than the moon does, unless Artificial Gravity runs.
- **Vacuum:** there is no air on the moon, in space, nor 900 m above home. The bubbles run out as they do under water, and then it hurts. What needn't breathe under water needn't here either.
- **The Space Suit** has four pieces, and holds air only with all of them on: 15 minutes, under water too. It fills up again within half a minute wherever there is air. A gauge shows what is left, and warns at 3 minutes, 1 minute and 0. It never wears out.
- **Life Support** keeps a room full of air, up to 4,096 blocks for each machine in it. Walls, windows and closed doors hold it. Fences, panes and upright slabs don't. A right-click tells how large the room is, or shows the way the air gets out with puffs. It works in houses on the moon and in cabins of ships alike.
- **The same as for damage,** a game rule turns it off: `/gamerule worldengine:vacuum false`.

## Decisions

- **Rooms are looked at once a second**, not kept up with every block that changes. An open door lets the air out within a second, and it is back a second after it is closed.
- **A hatch between two docked ships** doesn't make them one room. Each has its own.
- **Every block of ours is now "in the way"** for Minecraft's own rules: rain stops at it, water flows round it, and mobs are placed on top of it. Until now, rain fell through decks, and water could wash a plate away. A test found that on the moon, and now goes through all blocks.
- **Worlds made before M5g** keep the moon chunks they have. New ones have craters, so there may be steps between the two.

## How to try it

1. `/gamemode spectator`, then `/worldengine goto moon`. Fly up, and over to the rim of a crater.
2. Take the Space Suit from the World Engine tab, put it on, `/gamemode survival`, and jump.
3. Build a hut of any full blocks with a door, and put a Life Support inside. Take off your helmet.
4. Open the door.

## Checked

| What | Result |
|---|---|
| Craters: floor, rim, mountain; no steps at the edges of faces; the same on every platform | right |
| Falls and jumps of players, mobs, items and sand on the moon | a sixth of the weight, to 1 in a million |
| Suits: whole, without a helmet, empty, filled up again, in creative | right |
| Rooms: windows, doors, slabs, panes, too large, two machines, aboard a ship at home, in orbit and on the moon | right |
| Rain and water against every block of ours | stop at all 28 |
| A real client: a crater from above and from its rim, a plain, a jump, the suit, a hut with a window, a leak | 4.98 blocks high; looked at |
| All tests | 174 on the server, 275 unit tests, 319 in the core |

## Limits

- ~~There are no recipes yet: the suit, Life Support and all ship parts are for creative mode.~~ [They have some](2026-12-27-survival-and-a-new-look.md) since 2026-12-31.
- Life Support needs no power and no supplies.
- Minecraft's own drag still slows everything that falls, so nothing falls faster than about 80 m/s, on the moon as at home.
- Sounds are heard in a vacuum.
