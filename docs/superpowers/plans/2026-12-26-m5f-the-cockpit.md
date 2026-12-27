# M5f: the cockpit

**Status:** done (2026-12-26). A design record: what was built, how it was checked, how to try it, and its limits.

**Goal:** a pilot can fly to the moon and back by what is on their screen, without steering by hand all the way.

**Builds on:** the [M5 overview](2026-12-25-m5-overview.md) and the phases before it. The core could hold directions since M5a.

---

## How it works

- **The ball**, at the lower right, shows how the ship is turned: blue is the sky, brown the ground, white the horizon. What the nose points at is in its middle. Marks show the way the ship goes, back, sideways and outwards, and the planned burn. Below it are heading and pitch.
- **The nose** is where the engines that burn push the ship. Without engines it is where the pilot looks from their seat, on a ship with wings, and else up.
- **The ring** opens while **B** is held. The mouse points at one of eight directions, and letting go chooses it: prograde, retrograde, normal, antinormal, radial out and in, up, and the planned burn. A tap on B lets go of the direction, another takes it up again.
- **The ship holds it by itself**, with wheels, engines, jets and fins, as long as assist is on. Whoever turns the ship by hand goes before that, and when they let go it turns back. Over the ground, prograde is the way over the ground. In orbit it is the way through space. Slower than 3 m/s there is no such way, and the ship keeps the attitude it has (since M5h).
- **Stages** are listed with what each has left, the speed it can still give and how long it burns. The figures are worked out from the mass of every block and how the rocket will come apart, for a vacuum.
- **A burn is planned on the map:** one button makes it, or a click on the ship's course. Buttons and the wheel change its time and its speed along, sideways and outwards. The map shows the course after it in pink. The panel counts down to when to begin, so that half of the burn is done at its time, and says when it is done.
- **The keys that matter** in a ship are listed on the left for 15 seconds after sitting down.

## Decisions

- **The direction is kept by the server** and saved with the ship. It stays when the pilot gets up, and each piece of a ship that comes apart goes its own way.
- **The planned burn is the client's.** It is gone after leaving the world. The server only hears of the direction.
- **Engines aren't cut by themselves** at the end of a burn. A light touch on the throttle near the end does it.
- **Assist turns a ship no faster than a pilot can**, 1 rad/s. Without that limit, three wheels turned a slim rocket so fast that it tore in two.

## How to try it

1. Sit down in a rocket on the pad, and look at the ball and the stages.
2. In orbit, hold **B**, move the mouse to the right and let go. Watch the ball.
3. Press **M**, then **Plan a burn**. Give it 20 m/s prograde, and look at the pink course.
4. Go back, choose the planned burn on the ring, and burn when the panel says so.

## Checked

| What | Result |
|---|---|
| Every direction, one after the other, in orbit and over the ground, in the core and on a real server | within 1.5° in orbit, within 8° in a fall near the ground, where the way turns all the time |
| A ship at rest in space that is told to turn | it wakes up and turns; it didn't at first |
| Turned by hand, let go, saved and loaded, assist off | as above |
| What the stages say, against the rocket equation, with boosters, a cover and half-empty tanks | the same to 1 m/s |
| What the stages say, against burning them empty in orbit and dropping them | within 3 % |
| Planned burns against the core's orbits | the same to 1 mm/s |
| A real client: ball and stages on the pad, the ring with key and mouse, a burn planned with the map's buttons and flown | flown to 28,437 m instead of the planned 28,684 m. At first it went 2,300 m too far: a pilot was told their speed only every 7 ticks, as their place was hardly off. Now they are told as soon as the speed is off by 0.3 m/s |
| All tests | 163 on the server, 274 unit tests, the core's, and all 23 in real clients |

## Limits

- Stage figures are for a vacuum. At sea level a thruster gives a fifth less.
- Only one burn can be planned at a time, and not beyond the next sphere of influence.
- The ball moves up when subtitles are on.
