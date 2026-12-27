# A rocket for the moon, with its launch pad 8 blocks east of whoever runs this. It stands on level ground.
# The way there and back is in docs/PLAYING.md, and a test flies it (MissionClientGameTest).
fill ~5 ~ ~-3 ~11 ~ ~3 minecraft:stone
# The first stage: four thrusters, nine pairs of tanks, fins.
setblock ~7 ~1 ~-1 worldengine:thruster[facing=down]
setblock ~7 ~1 ~1 worldengine:thruster[facing=down]
setblock ~9 ~1 ~-1 worldengine:thruster[facing=down]
setblock ~9 ~1 ~1 worldengine:thruster[facing=down]
fill ~7 ~2 ~-1 ~9 ~2 ~1 worldengine:airframe
fill ~7 ~3 ~-1 ~9 ~3 ~1 worldengine:fuel_tank
fill ~7 ~4 ~-1 ~9 ~4 ~1 worldengine:oxidizer_tank
fill ~5 ~2 ~ ~6 ~3 ~ worldengine:wing[axis=z]
fill ~10 ~2 ~ ~11 ~3 ~ worldengine:wing[axis=z]
fill ~8 ~2 ~-3 ~8 ~3 ~-2 worldengine:wing[axis=x]
fill ~8 ~2 ~2 ~8 ~3 ~3 worldengine:wing[axis=x]
fill ~7 ~5 ~-1 ~9 ~5 ~1 worldengine:decoupler[facing=up]
# The second: an engine for space, landing legs, and a beam up its east side for the ladder; another to balance it.
fill ~7 ~6 ~-1 ~9 ~6 ~1 worldengine:airframe
setblock ~8 ~6 ~ worldengine:vacuum_engine[facing=down]
fill ~7 ~7 ~-1 ~9 ~7 ~1 worldengine:fuel_tank
fill ~7 ~8 ~-1 ~9 ~8 ~1 worldengine:oxidizer_tank
fill ~7 ~9 ~-1 ~9 ~10 ~1 worldengine:airframe
fill ~6 ~6 ~ ~6 ~10 ~ worldengine:airframe
setblock ~6 ~6 ~-1 worldengine:landing_leg[facing=west]
setblock ~6 ~6 ~1 worldengine:landing_leg[facing=west]
fill ~10 ~6 ~ ~10 ~10 ~ worldengine:airframe
setblock ~10 ~6 ~-1 worldengine:landing_leg[facing=east]
setblock ~10 ~6 ~1 worldengine:landing_leg[facing=east]
fill ~7 ~11 ~-1 ~9 ~11 ~1 worldengine:decoupler[facing=up]
setblock ~6 ~11 ~ worldengine:decoupler[facing=up]
setblock ~10 ~11 ~ worldengine:decoupler[facing=up]
# The cabin: a heat shield, a floor, walls, a roof and five parachutes.
fill ~6 ~12 ~-1 ~10 ~12 ~1 worldengine:heat_shield
fill ~7 ~12 ~-2 ~9 ~12 ~2 worldengine:heat_shield
fill ~6 ~13 ~-1 ~10 ~15 ~1 worldengine:airframe
fill ~7 ~13 ~-2 ~9 ~15 ~2 worldengine:airframe
fill ~7 ~14 ~-1 ~9 ~15 ~1 minecraft:air
fill ~7 ~16 ~-1 ~9 ~16 ~1 worldengine:airframe
fill ~7 ~16 ~-2 ~9 ~16 ~-2 worldengine:airframe_stairs[facing=south]
fill ~7 ~16 ~2 ~9 ~16 ~2 worldengine:airframe_stairs[facing=north]
fill ~6 ~16 ~-1 ~6 ~16 ~1 worldengine:airframe_stairs[facing=east]
fill ~10 ~16 ~-1 ~10 ~16 ~1 worldengine:airframe_stairs[facing=west]
setblock ~8 ~17 ~ worldengine:parachute
setblock ~7 ~17 ~-1 worldengine:parachute
setblock ~7 ~17 ~1 worldengine:parachute
setblock ~9 ~17 ~-1 worldengine:parachute
setblock ~9 ~17 ~1 worldengine:parachute
# In it: windows, the Ship Core in the floor, two reaction wheels beside the seat, air to breathe, and a door.
setblock ~8 ~15 ~-2 minecraft:glass
setblock ~6 ~15 ~ minecraft:glass
setblock ~8 ~13 ~-1 worldengine:ship_core
setblock ~7 ~13 ~ worldengine:reaction_wheel
setblock ~9 ~13 ~ worldengine:reaction_wheel
setblock ~8 ~14 ~ worldengine:control_seat[facing=north]
setblock ~7 ~14 ~1 worldengine:life_support[facing=north]
setblock ~10 ~14 ~ minecraft:waxed_copper_door[facing=east,half=lower]
setblock ~10 ~15 ~ minecraft:waxed_copper_door[facing=east,half=upper]
# A ladder from the door down past the decouplers.
fill ~11 ~6 ~ ~11 ~13 ~ minecraft:ladder[facing=east]
