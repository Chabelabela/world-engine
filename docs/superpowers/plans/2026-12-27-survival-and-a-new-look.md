# Survival and a new look

**Status:** done on 2026-12-31. A design record: how the parts are made in survival, how tanks are filled, how the pictures are drawn, what was checked, and the limits.

**Goal:** before the first test on a real machine, everything can be made in survival, and everything looks good.

**Builds on:** [M5](2026-12-27-m5h-the-ultimate-test.md). The core is as it was: this is all in the mod.

---

## What the home planet has

The recipes must need only what one finds before one can fly. Measured in 2,012 chunks of a generated world, ore blocks per chunk: coal 231, iron 156, copper 101, redstone 42, gold 30, lapis 29, diamond 29. There are amethyst, sand and kelp. There is hardly any sugar cane, clay, lava or obsidian. So nothing needs paper, bricks, obsidian, or anything from the Nether.

## Recipes

There are 34. [PLAYING.md](../../PLAYING.md#recipes) has them all. What they follow:

- **Iron is the price of size.** The moon rocket takes about 320 iron, 40 copper, 30 redstone, 25 coal, 20 lapis and 20 wool. That is an evening of mining, not a week.
- **The key parts ask for one odd thing**: a compass in the Ship Core, a blast furnace in the Thruster, a Thruster in the Vacuum Engine, diamonds and amethyst in Artificial Gravity.
- **The recipe book leads the way.** Redstone or a compass shows the Ship Core, and a Ship Core shows the rest.
- **The Endless Tank has none.** It is for creative worlds.

## Tanks and canisters

A tank from the crafting table is empty. In creative, and in `/function worldengine:moon_rocket`, tanks are full.

| | |
|---|---|
| Canister | holds a quarter of a tank, and comes back empty |
| Fuel | a canister, and coal or charcoal |
| Oxygen | seven canisters, a bucket of water and redstone; on the moon four canisters, four regolith and redstone |
| Gauge | the tank's block state `level`, 0 to 8; it is lit, and one sees it on the item and as its bar |

- **The core stays the one that knows** what is in a ship's tanks. The server sets the gauges by it, once a tick, where they change. A gauge doesn't change what a ship is made of, so its body isn't made again for it.
- **To fill a tank aboard,** the mod tells the core about the tanks twice: first without that tank, then with it and its new amount. The core keeps the amount of every tank it already has, so it would ignore the new one otherwise.
- **A tank that is broken keeps its level** in the item, rounded down to an eighth.
- **An oxygen canister in the hand** fills the tank of the suit one wears.

All things of the mod are now in a creative tab of their own, no longer among Minecraft's.

## The pictures

`mod/art/draw.py` draws all 94: blocks, items, the suit, the canopy of the parachute and the icon. All art is the mod's own. `python3 mod/art/draw.py` writes them, and with `--check` it only says whether they are as it draws them. It needs Pillow and NumPy.

- **One set of colours.** 17 ramps of six to nine steps: white and steel for what flies, orange for fuel and warnings, blue for oxygen, cyan for what is switched on, violet for hot metal, brass, copper and gold for what turns, conducts and insulates.
- **Light from the top left,** edges and rivets on all casings, and panels that join up on large walls.
- **What works, glows**, also at night: the Ship Core, gauges, Life Support, Artificial Gravity and the seat's screen. Some of it moves.
- **Models:** the seat has cushions, belts, a headrest, a stick and a screen; the propeller has a hub and painted tips; the wheel has a strut.
- **The moon** has three pictures for each of its grounds, plain, with pebbles and with a small crater, each turned four ways. Their mean colour is the same, and the far ground takes its colour from them, so the horizon fits by itself.
- **Parts of ships have only one picture each.** Minecraft chooses between several by where a block is, and a ship's blocks are elsewhere once it flies: the pattern would jump at launch.

## How it was checked

| What | Result |
|---|---|
| Each recipe, laid out in the game: gives what it should, and no two are the same | right |
| Everything can be reached from what one finds on the home planet | right |
| The recipe book unlocks as described | right |
| Tanks: made empty, filled and emptied by canister, broken and placed again | right |
| A ship flies on what was filled in, and its gauges go down | right |
| An oxygen canister fills the suit | right |
| Each model and picture that is named is there, and none is left over (`AssetsTest`) | right |
| Seen in a real client: all blocks by day and night, the suit, the tab, the crafting table | looked at |
| The moon rocket, stages, cockpit, moon and way home, in CI | the pictures of the client tests, looked at |

On the way, the test of the whole mission turned out to be unlucky at times. It looked for a landing place up to an orbit and a minute ahead, but the map takes a burn at most an orbit ahead. It now looks no farther than the map does.

## How to try it

1. A new *World Engine* world in survival, or `/gamemode survival` in one.
2. Pick up redstone: the recipe book shows the Ship Core. Make it, and the book shows all else.
3. Make a Fuel Tank and an Oxidizer Tank. Both say *Holds 0%*.
4. Make canisters, fill them, and use them on the tanks. The bands fill up.

## Limits

- **Tanks take only canisters.** There are no pipes, and nothing fills a ship by itself.
- **Fuel can't be made on the moon,** only oxygen. Bring enough for the way home.
- **No progression.** Whoever has the iron can build the moon rocket at once. Research, factories and the like come after 0.1.
- **How it looks on a real graphics card,** and with resource packs, hasn't been seen. Textures are 16 pixels wide, as Minecraft's are.
