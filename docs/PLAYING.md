# Playing World Engine

How to install it, and how to fly to the moon and back. For what is planned, see the [roadmap](ROADMAP.md).

**This is an alpha.** Worlds may not carry over to later versions, and all parts are for creative mode: there are no recipes yet.

## Installing

You need:

- Minecraft Java Edition **26.3** on Windows or Linux, 64 bit. Linux needs glibc 2.17 or newer, which all current distributions but those built on musl, such as Alpine, have. On a Mac, the game starts but the mod does nothing.
- [Fabric Loader](https://fabricmc.net/use/) 0.20.1 or newer, and [Fabric API](https://modrinth.com/mod/fabric-api) for 26.3.
- `world-engine-<version>.jar`. Put it into the `mods` folder, with Fabric API. A server needs it as well as every player.

It runs next to Sodium, Iris, Distant Horizons and Voxy.

## A new world

1. **Create New World**, Game Mode *Creative*, and on the **World** tab set World Type to **World Engine**.
2. You start on the home planet. It is 21 km across: walk 65 km in one direction, and you are back.
3. Look up at night: the moon is a real place.

## To the moon and back

The flight takes 20 to 30 minutes. The rocket below comes with the mod, and a test flies it there and back.

### On the ground

1. Find level ground with nothing within 12 blocks to the east of you, and run `/function worldengine:moon_rocket`.
2. Take a **Space Suit** from the Combat tab, all four pieces, and put it on. Take a banner, too.
3. Fly up to the door, go in, and close it.
4. Use the **Ship Core**, the block in the floor in front of the seat. Now it is a ship.
5. Use the **Control Seat** to sit down. Shift gets you up again.

`/gamemode survival` makes it an adventure, now or later.

### What you see from the seat

- **Top left:** throttle, speed, height, what is left in the tanks. *Speed left* is how much faster your propellant can still make you, and all your plans live off it.
- **Bottom right:** the ball. It shows where the nose points: blue is up, brown is down. On it are the ways you fly (green), up (blue) and to the planned burn (pink).
- **Right:** the stages.

| Key | |
|---|---|
| **Space**, **Left Ctrl** | more throttle, less throttle |
| **X** | engines off |
| **W A S D**, **Z C** | turn the ship |
| **B** | hold it, move the mouse, let go: the ship turns that way and stays so. A tap ends it. |
| **V** | drop a stage; when there is none left, the parachutes |
| **G** | landing legs |
| **M** | the map |
| **.** and **,** | time goes faster, slower |
| **F5** | see the ship from outside |

All of them can be changed under Options, Controls.

### Into orbit

1. Hold **Space** until the throttle is at about 55 %. With more, the air makes the rocket very hot.
2. From about 50 m up, lean to the east with **W A S D**, slowly: 45° by 500 m, nearly flat by 1,500 m.
3. Press **M** and look at your course. When its highest point, the *apoapsis*, is above 3,000 m, press **X**. The air ends at 2,400 m.
4. Above the air, press **V**: the first stage has done its work.
5. On the map, **Plan a burn** at the apoapsis, and add *prograde* until the lowest point, the *periapsis*, is above 3,000 m, too. That takes about 110 m/s.
6. Hold **B** and choose the planned burn. The ship turns to it. The panel tells you when to start and when to stop.

You are in orbit. Nothing needs to be done to stay there.

### To the moon

1. **Plan a burn** again, a few minutes ahead, with about **86 m/s prograde**. The course now reaches far out. Move the burn with *-5* and *+5* until the map says that the course leads to the moon, then until it passes about 1,500 m above it.
2. Burn as before. Then make time go faster with **.**: it slows down by itself where something happens.
3. Halfway there, look at the map again. A tiny burn now, less than 1 m/s, saves a large one later.
4. At the moon, plan a burn at the periapsis with about **55 m/s against** your way (retrograde), until the course closes around the moon.

### Landing

1. The dark plains are the even places. Plan a burn on the other side of the moon from one, by day, that brings the periapsis down to about 250 m: some 5 m/s retrograde.
2. Press **G** for the legs. Hold **B** and choose retrograde, so that the engine points ahead.
3. When you come over the plain, below 300 m, brake until you hardly move over the ground. Keep retrograde.
4. Come down slowly: 15 m/s at 100 m, 5 m/s at 20 m, and 2 m/s at the end.
5. At about 20 m, once you no longer move over the ground, choose *Up* with **B**, at the top left. The ship keeps upright on its own now, and you only need the throttle. That helps most on a slow connection. Press **X** as the legs touch, and tap **B** when the ship stands still.

*Speed left* should now say about 400 m/s. The way home takes about 150.

### On the moon

1. Look at the suit's gauge at the bottom left: 15 minutes of air, and the cabin fills it up again.
2. **Shift**, open the door, step out. You fall as slowly as you jump.
3. Plant your flag.
4. Back up the ladder, and close the door: without it, there is no air in the cabin.

### Home

1. Take off, and lean to the east at once. There is no air: 1,700 m are enough for the apoapsis. Make it an orbit as before. **G** takes in the legs.
2. **Plan a burn** of about **24 m/s**, and move it until the course, once it has left the moon, has a periapsis at home of about **750 m**, and goes east there, as the planet turns. That is in the air, and brakes you. Much lower, or westward, and a mountain may come before you are slow enough for the parachutes. From 800 m on you may fly out of the air once more. That does no harm: you are back five minutes later, and slower.
3. On the way, look again and correct it, by less than 1 m/s.
4. Before the air begins, at about 3,400 m, choose retrograde with **B**, then press **V**. Only the cabin is left, and its heat shield goes first.
5. It gets hot outside: 2,000 K. The shield stands it. The ladder doesn't.
6. Below about 900 m press **V** once more. The parachutes open by themselves as soon as you are slow enough.
7. You come down at about 8 m/s, on land or in the sea, where the cabin floats.

## With friends

One flies, the others stand in the cabin, or build on the ship while it flies. Time goes faster only as fast as all pilots in orbit want it to.

## Building your own

The records of each phase say how the parts work, what they weigh, and how to try them:

- [Rockets and planes](superpowers/plans/2026-12-25-m5b-rockets-and-planes.md), [stages](superpowers/plans/2026-12-26-m5c-ships-that-come-apart.md), [capsules](superpowers/plans/2026-12-26-m5d-coming-home.md), [what breaks](superpowers/plans/2026-12-26-m5e-strength.md), [the cockpit](superpowers/plans/2026-12-26-m5f-the-cockpit.md)
- [Boats and submarines](superpowers/plans/2026-12-23-m2f-floating.md)
- [The moon, suits, and rooms that hold air](superpowers/plans/2026-12-26-m5g-the-moon-as-a-place.md)

In short: a *Ship Core* turns everything that is joined to it into a ship, except natural ground. Keep the heavy things low and in the middle.

## Commands

| Command | |
|---|---|
| `/worldengine where` | where you are on the planet |
| `/worldengine goto <home or moon>` | takes you there |
| `/worldengine ship list` and `ship info <id>` | the ships there are |
| `/worldengine ship orbit <id> <home or moon> <altitude>` | puts a ship into orbit, from 1,500 m up |
| `/worldengine ship remove <id>` | deletes a ship |
| `/worldengine warp <1 to 100>` | how fast time goes, while nobody flies |
| `/gamerule worldengine:ship_damage false` | nothing breaks or burns |
| `/gamerule worldengine:vacuum false` | one can breathe everywhere |

*Options, Video Settings, Far Terrain* sets how fine the planet is beyond your render distance. *Off* helps slow machines most.

## When something goes wrong

- **"World Engine core failed to load":** you are on a Mac or on a 32-bit system, or the jar was made for another system.
- **The ship doesn't move:** it stands on its engines on hard ground, or joined to a building. `/worldengine ship info <id>` tells its mass.
- **It flips over:** the mass is too high up, or in front of the wings.
- For anything else, `logs/latest.log` in the game's folder says more.
