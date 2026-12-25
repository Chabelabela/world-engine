#ifndef WORLDENGINE_FAR_GLSL
#define WORLDENGINE_FAR_GLSL

// How a planet's far terrain is lit, and where it isn't drawn. Directions are along the level's axes.
layout(std140) uniform FarPlanet {
    vec4 Sun;        // where the sun is; how much this is as in space
    vec4 Pole;       // where the planet's axis points
    vec4 Ambient;    // light where there is none; how bright the player has it
    vec4 Sky;        // how much of the sky's light the weather leaves, and how much of that there is by night
    vec4 Night;      // the colour it has by night
    vec4 Dim;        // Darkness; a boss's; how bright it is altogether
    vec4 Cover;      // where the camera is on the map of chunks, in blocks; how far out a block is; how high the camera
    uvec4 Chunks[512]; // the map: four bits for each chunk, 0 where Minecraft doesn't draw it, 14 where it may everywhere
};

#endif
