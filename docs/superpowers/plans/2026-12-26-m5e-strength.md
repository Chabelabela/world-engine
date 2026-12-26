# M5e: strength

**Status:** done (2026-12-26). A design record: what was built, how it was checked, how to try it, and its limits.

**Goal:** ships break where they are weakest: in crashes, when they are pulled at too hard, and in deep water.

**Builds on:** the [M5 overview](2026-12-25-m5-overview.md), [M5c](2026-12-26-m5c-ships-that-come-apart.md) and [M5d](2026-12-26-m5d-coming-home.md).

---

## How it works

- **Every block holds so much**, in MPa: glass 4, planks 3, logs 5, Airframe and stone 8, Hull Plating 12, copper 25, iron 40, netherite 80. Thin blocks hold less, by how much of the block they fill. A data pack can change that: `data/worldengine/ships/block_strength.json`.
- **The ship is cut in thought**, by every flat cut that parts it along the grid. For each, the core works out what goes through it: the push of engines, wings, legs and parachutes, the weight and the spin of all that hangs on it, pulling, bending, shearing and twisting. If that is more than its blocks hold together, it tears there, and the piece is a ship of its own.
- **Crashes crush.** A ship gives way by 0.2 m, so a knock pushes as hard as it takes to stop it over that way. If the blocks that touch can't bear that, they are crushed, layer by layer, and use up the energy of the knock. What is left of the ship goes on with what is left of its speed. Below 6 m/s nothing is crushed.
- **Deep water presses.** A wall holds the more the stronger and thicker it is and the shorter its span. If one gives in, water comes in through the hole and takes some of the load off the others.
- **Those aboard are thrown about** as if they had fallen from where one gets as fast. A seat halves that.
- **The panel** shows the strain on the weakest joint from 50 %, in amber from 80 %. The ship creaks from 60 %.
- **Parachutes** pull with 1.5 MN each at most, which a block of planks holds from any side.
- **The same game rule** as for heat turns it off: `/gamerule worldengine:ship_damage false`.
- **The next four plots are kept loaded**, so that a ship that breaks doesn't hold up the server while a place is made for its pieces.

## How strong is strong enough

| Ship | What it takes |
|---|---|
| Any of the ships tried | a landing at 5 m/s breaks nothing |
| A rocket of 270 blocks, tail first | loses 27 blocks at 8 m/s, almost all at 70 m/s |
| A plane with wooden wings, flat | loses both wings at 17 m/s |
| A closed box, 6 blocks wide, walls one block thick | wood gives in 12 m down, Airframe 45 m, iron 223 m |
| Someone who stands | a jolt of 8 m/s does no harm, 20 m/s kills |

## How to try it

1. Fly a plane, and pull up hard when it is fast. Watch **Strain** on the panel.
2. Land one too hard.
3. Take a wooden submarine down, then one of iron.

## Checked

| What | Result |
|---|---|
| Pull, bending, shear and twist in beams, frames and rings | as worked out by hand |
| Landings, crashes, a ship that hits another, and pieces that fall together, in the core | 13 tests |
| A crash at 18 m/s crushes the floor, hurts whoever stands, and half as much whoever sits; one at 4 m/s does nothing | right |
| Two lumps of iron on a beam, spun up | the panel tells, then it tears, and both fly on |
| Boxes 40 m down | wood gives in and fills, iron stays dry |
| With the game rule off, a crash at 30 m/s | breaks nothing, hurts nobody |
| All server GameTests | 159 of 159 pass |
| A real client: a plane flown into the ground at 31 m/s, seen from beside it | both wings tear off and slide on, the hull loses its nose |
| A real client: the pilot of another that comes down at 14 m/s | sits there with 13 of 20 half hearts, and a third of the plane gone |
| Cost: 20 ships of 1,260 blocks in flight; one of 29,824 blocks | 0.3 ms a tick; 0.05 ms |
| Cost: a ship breaks into three | 5 to 23 ms, once (about 300 ms for each piece before plots were kept ready) |

## Limits

- Only flat cuts along the grid are looked at. A corner that hangs on by one edge may hold more than it should.
- The ground doesn't break, and rubbing along it wears nothing away.
- Water that is hit hard strains only the walls, not the rest of the ship.
- A ship at rest isn't looked at again until something moves it.
- A long thin rocket needs its weight in line: iron on one side of a single block's joint tears off under thrust.
