# M4d: the clouds

**Status:** done (2026-12-25). A design record: what was built, how it was checked, and its limits.

**Goal:** clouds over the whole planet, the same ones from below, from among them, from above and from orbit, in place of Minecraft's. No clouds on the moon.

**Builds on:** [M4c](2026-12-25-m4c-the-air.md).

---

## How it works

**The field.** `we_planet::clouds` says how dense the clouds' air is over every place of a planet, as a function of a seed and the time.

- 1,024 × 1,024 cells a face: 16 m wide on home, a little wider than Minecraft's clouds.
- Weather systems some kilometres across, twisted, in bands of latitude, with four layers of smaller clouds in them.
- It is worked out for a moment every 30 seconds, in the background. In between, clouds go evenly from one moment to the next: they grow, melt and change.
- On top of that they drift eastwards at 1.2 m/s, about the planet's axis.
- Every client works out the same clouds, from the seed Minecraft gives clients for biomes (it can't be worked back to the world's) and the game time. Nothing is sent.

**The layer.** Clouds have a flat lower side 260 m above the sea, and are 8, 16, 24 or 32 m thick. Home's mountains are up to 540 m high, so about 8% of it stands out of the clouds: peaks in a white sea. A ship flies through them on its way up, long before it goes to orbit. On a clear day they cover 46% of the planet. The more it rains, the thinner the air that makes a cloud: in full rain they cover more than 80%, and are dark from below.

**One pass.** `core/clouds` is drawn once per frame over the whole picture. For each pixel it follows the line of sight from cell to cell through the layer, and stops at the first cloud.

- Clouds follow the round planet. They are blocks nearby, with lit and shaded sides, and from orbit one sees the systems.
- Where a cell is smaller than a pixel or two, it takes the average over an area instead, from coarser levels of the field. So nothing flickers from afar.
- They are lit by the light the air lets through (M4c's function), so they are pink at sunset and dark at night, and haze lies before them.
- They write their depth. They are drawn after the blocks and before water, glass and particles, so all of those are right before and behind them, in both of Minecraft's ways to draw glass.
- Inside a cloud there is white all around.
- Minecraft's option for clouds still counts: *fast* makes them all 8 m thick, *off* leaves them out. Its own are not drawn in the universe level.

**No weather above the clouds.** Rain, snow, the grey sky, the dimmed light and thunder end between the clouds' lower and upper side. Above, the sky is blue and there is a white sea of clouds below. The game's rules agree: up there, rain puts out no fire and fills no cauldron, no more snow falls, and lightning doesn't strike.

## Checked

| What | How | Result |
|---|---|---|
| The field: the same everywhere, no edges between faces, changes slowly, its averages are right | Rust tests, with two moments pinned on all platforms | pass |
| Thickness, drift, which cell is where, how much is covered | unit tests | pass |
| The shader draws what the field says | client test, 16 views: up to 2,800 places in the sky each, compared with small steps through the field | at most 13 of 2,262 off, 5 or fewer in all others |
| No clouds on the moon | client test | none |
| Minecraft's other way to draw glass | client test, same view both ways | 0 pixels differ |
| Rain fills a cauldron at 100 m, none at 350 m | client test, on its server | pass |
| Through glass; *fast* | client test, pictures looked at | right |
| From orbit, and through the change to orbit | M3's client test with clouds on, pictures looked at | the same clouds before and after |

## Limits

- **How long it takes on a real GPU isn't known yet.** Most pixels take fewer than 8 steps from cell to cell. Along the layer, from within it, there may be up to 48, and 16 more for the haze. The plan had 16 in all. M4f's timers will show.
- A moment takes less than 2 s of one core of this machine, every 30 s, in the background.
- Clouds cast no shadow, on the ground or on each other.
- They let the picture behind them through a little everywhere, as Minecraft's do. A second cloud behind the first isn't drawn, except from afar.
- It rains everywhere at once, as in Minecraft, under every cloud and between them. Weather that differs from place to place is M6's.
- With clouds off, rain falls out of a grey sky from the same height.
- Mountains above the clouds keep the snow they were made with, and get no new one.
