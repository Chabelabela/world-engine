# M5d: coming home

**Status:** done (2026-12-26). A design record: what was built, how it was checked, how to try it, and its limits.

**Goal:** coming back from orbit is hot. A heat shield, a parachute and the sea bring a capsule home. Without them, it burns.

**Builds on:** the [M5 overview](2026-12-25-m5-overview.md), [M5a](2026-12-25-m5a-rocket-science.md) and [M5c](2026-12-26-m5c-ships-that-come-apart.md).

---

## New blocks

| Block | What it does |
|---|---|
| Heat Shield | Stands 3,000 K. Light: 600 kg. |
| Parachute | 1,000 m² of canopy: one lets 10 t down at 7 m/s, or 40 t at 14 m/s. The pilot opens all of them with **V** once there is no stage left to drop, or a redstone signal opens one. A click with an empty hand packs it again. |

## How it works

- **Heat.** Air that a ship stops gets hot, and warms the skin that faces it: the denser the air and the more squarely the skin meets it, the more. What the air slides along gets a tenth of that, and what is turned away hardly any. Hot skin glows its heat away again.
- **Speed counts 8.5 times over** for heat, because orbits around planets this small are slow: 310 m/s here is as hot as 2,600 m/s on Earth.
- **Every block stands so much heat**: wood 620 K, glass 1,000 K, Airframe 1,100 K, iron 1,500 K, bricks 1,900 K, Heat Shield 3,000 K. A data pack can change that: `data/worldengine/ships/block_heat.json`.
- **What gets hotter than that wears through**, block by block, and is gone, as long as the air is that hot, too (since M5h). If a ship falls apart that way, its pieces are ships of their own, as in M5c.
- **Whoever stands out in the wind burns**, too, if the ship is faster than about 160 m/s in thick air. A block in front of them, up to 32 blocks away, keeps it off.
- **Parachutes wait.** Once wanted, they open as soon as the ship is slower than 250 m/s in air thick enough to fill them. They open only so far at first that they brake with 15 g at most. Since M5e each also pulls with 1.5 MN at most, so a heavy ship needs several.
- **What one sees and hears:** hot skin glows from dark red to yellow. The air before the ship glows, and trails stream off its edges. Canopies fill, sway, stand clear of each other, and fall once the ship has landed. The camera outside steps back to show them. A roar grows with the heat.
- **The panel** shows the hottest skin, in amber from 80% of what the worst-placed block stands and in red above 100%, and what the parachutes are doing.
- **A game rule** turns all this damage off: `/gamerule worldengine:ship_damage false`.

## How to try it

1. A capsule, five blocks wide: a layer of Heat Shield at the bottom, the Ship Core in a floor of Airframe above it, two rows of walls with windows, a roof, and three Parachutes on top. A Control Seat inside.
2. Put it on top of a rocket, with a layer of Decouplers under the Heat Shield.
3. In orbit, point the engine the way you fly and burn until the periapsis is about 900 m. Then drop the stage with **V**.
4. The capsule's flat bottom must go first. It keeps itself that way once the air is thick enough.
5. Below about 700 m press **V** again. The parachutes open by themselves when it is slow enough.

## Checked

| What | Result |
|---|---|
| Stopped air, skin that heats and cools, and what is shaded by the ship | as worked out by hand |
| The headless flight to the moon and back (M5a) with its capsule's blocks and their limits | nothing burns |
| Wood at 300 m/s burns; the same deck behind a Heat Shield doesn't | right |
| Whoever stands in the wind is hurt; whoever has a wall in front isn't | right |
| Parachutes wait while the ship is too fast, open, and let it down as fast as worked out | within 25% |
| A signal opens a parachute, an empty hand packs it | right |
| The largest ships burn in steps, up to 10 ticks apart, as each step takes the physics 22 ms | done |
| Server GameTests | all 154 pass |
| A real client: a 40 t capsule from low orbit to the sea | 1,490 K, nothing lost. Parachutes open at 564 m, 25 m/s at 508 m, down at 8.5 m/s, and it floats |
| The same capsule with wood in place of its shield | burns through |
| Two players in one ship, home from orbit on a dedicated server | done in [M5h](2026-12-27-m5h-the-ultimate-test.md#way-two-two-players-on-a-server) |

## Limits

- Wood and wool burn in level flight near the sea above about 100 m/s if it lasts. A fast plane needs Airframe or metal on its nose and on the front edge of its wings.
- Skin has one temperature for a patch of up to four by four blocks, and heat doesn't spread inside the ship.
- Parachutes can't be cut loose. Since M5e one can tear off, if the block it is on is weaker than wood.
- Canopies are drawn, but nothing can stand on them, and they pass through what is above the ship.
