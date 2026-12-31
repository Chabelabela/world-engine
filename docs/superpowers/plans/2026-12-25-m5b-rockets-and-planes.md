# M5b: rockets and planes in the game

**Status:** done (2026-12-25). A design record: what was built, how it was checked, how to try it, and its limits.

**Goal:** what the core learnt in M5a becomes blocks that a player builds with and flies.

**Builds on:** the [M5 overview](2026-12-25-m5-overview.md) and [M5a](2026-12-25-m5a-rocket-science.md).

---

## New blocks

| Block | What it does |
|---|---|
| Thruster (from M2e) | 1.25 MN in space, 1.0 MN at sea level. It now burns propellant: 439 kg/s at full power. |
| Vacuum Engine | 0.4 MN in space and a fifth of that at sea level, for a third as much propellant. It gets 19% more speed out of a tank. |
| Fuel Tank, Oxidizer Tank | 423 kg of methane, 1,141 kg of oxygen. One of each burn up together. They come full, and weigh 150 kg empty. |
| Endless Tank | For creative worlds: while a ship has one, nothing is used up. |
| Gas Jets | 20 kN any way but into the ship, to turn it and to push it along. |
| Wing | A square metre that lifts, 100 kg. Whoever clicks it with an empty hand turns it over. |
| Rudder (from M2f) | Works in the air too: upright it turns a plane, lying flat it lifts its nose. |
| Landing Leg | Folds out and in with **G**. The ship stands on it, and it gives way like a spring. |
| Landing Wheel | Rolls the way it was put down. Brakes: nobody in the seat, or "less throttle" held with the throttle at nothing. |
| Airframe, with stairs and slabs | A light hull, 250 kg per block. |

**Ships from before M5b have no tanks.** Their thrusters don't burn until an Endless Tank or real tanks are put aboard.

## How it works

- **The physics world knows best** what is in the tanks: it empties them. The server's copy of that is what is saved and shown. A tank that is added comes full; one that is broken is gone with what was in it.
- **All tanks feed all engines** and gas jets, evenly. In M5c, decouplers will part them.
- **The pilot's keys** go to everything that can turn the ship: reaction wheels, swivelling engines, rudders, gas jets. The arrow keys, H and N push it along with gas jets.
- **The panel** shows propellant and the speed it is still good for. Thrust/weight counts the air around the ship. For something with no engine that points down, such as a plane, it is thrust against weight.
- **Flames** are wider, longer and paler the thinner the air is, and in space there is no smoke. Gas jets show small white puffs where they push.
- **Legs and wheels are drawn as they stand**: each client looks for the ground below them. In the world, before there is a ship, a leg is folded and can't be opened.
- **In orbit the camera outside** no longer stops at the ship's own blocks.

## How to try it

A lander, from the ground up:

1. Three by three Airframe, a Thruster below its middle, the Ship Core in its middle.
2. On top of that, two rows of tanks: as many Oxidizer Tanks as Fuel Tanks.
3. A Landing Leg on each side near the corners, Gas Jets high up on all four sides, a Control Seat on top.
4. Use the Ship Core, sit down, press **G** for the legs, and hold **Space**.

A plane is about balance:

1. An engine at the tail is heavy. Put the tanks near the nose, so that the ship's mass ends up **a little ahead of the wings and of the main wheels**. Behind them, it flips over or slews round.
2. Wings of 24 blocks on each side carry 25 t at about 70 m/s.
3. At the tail: Rudders lying flat on both sides, and an upright one on a fin.
4. A wheel under the nose, two behind the ship's mass. Hold **Space** to 60%, and at 55 m/s pull with **S**.

## Checked

| What | Result |
|---|---|
| A rocket burns two pairs of tanks dry and is as fast as the rocket equation has it | within 2% |
| Tanks saved half empty, new tanks on an empty ship, fuel without oxidizer | right |
| Gas jets push along three axes, and turn and stop a ship without wheels | yes |
| A ship on four legs, legs in again, wheels that roll, don't slide sideways, and brake | yes |
| A heavy deck thrown ahead at 100 m/s, with 60 wings and without | with them it falls less than 40% as far in 2 s |
| What clients are told, over the wire and back | the same |
| Server GameTests | all 141 pass |
| A real client: the lander above stands, lifts off, pushes itself with jets in orbit, and burns there | passes |
| A real client: the plane above takes off from a runway after 144 m, climbs, and flies level at 93 m/s | passes |
| A real client: M3's rocket flown by hand into orbit and back, now through air | passes |

Older tests that threw ships about without any air now allow for it. Test orbits moved from 2 km to 3 km, as there is air up to 2.4 km and no time warp in it.

## Limits

- ~~There is no way to refill a tank yet but to break it and put a new one there. Survival recipes come after 0.1.~~ [Both are there](2026-12-27-survival-and-a-new-look.md) since 2026-12-31.
- The panel's Apoapsis doesn't count what the air still takes on the way up: 10 m of 1,290 m in the test.
- Legs and wheels only stand on the level's ground. On another ship's deck, a ship rests on its hull.
- A landing leg folds straight through whatever stands beside it.
