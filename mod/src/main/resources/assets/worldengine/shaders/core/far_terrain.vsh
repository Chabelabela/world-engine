#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:globals.glsl>
#include <minecraft:projection.glsl>

// A tile of a planet's far terrain (we_planet::quads). Its quads have two shapes, their own and the coarser tile's, and
// slide from one to the other with distance. Where the ground is, the client has worked out for the tile's lattice points
// (Ground.java); between them it is flat.

// Lattice points along a tile's edge, one every BLOCK cells.
const int LATTICE = 5;
const int BLOCK = 16;
const float HEIGHT_OFFSET = 512.0;
// Quads are drawn this many pixels larger all round, so that no light comes through where they meet: GPUs round where
// corners are to 1/256 of a pixel.
const float GROW = 1.0 / 64.0;
// How far from its edge, in cells, a side is looked up in the map of chunks: it belongs to the cell it is a side of.
const float NUDGE = 0.05;
// By what part of its way it is moved towards the camera where chunks are drawn too.
const float NEARER = 0.003;

layout(std140) uniform FarTile {
    vec4 At[25]; // where the lattice points are from the camera, at height 0; how far their shape has turned
    vec4 Up[25]; // what is a metre higher there; how round the ground is, 0 to 1
};

uniform usamplerBuffer FarQuads;

layout(location = 0) out vec3 color;
layout(location = 1) out vec3 up;
layout(location = 2) out vec2 ground;

float height(uint packed) {
    return float(packed & 0x7FFu) - HEIGHT_OFFSET;
}

vec3 rgb(uint packed) {
    return vec3((packed >> 16) & 0xFFu, (packed >> 8) & 0xFFu, packed & 0xFFu) / 255.0;
}

// The quad's four words, unpacked.
uvec4 quad;
ivec2 cell;
vec2 along;
uint facing;
// From where it can be seen (we_planet::Seen).
uint seen;
// Which way a side's cell is from it.
vec2 inwards;
// The lattice point before the block it is in.
int k;

// Where a corner of the quad is, seen from outside and turning left. Also gives the level's part of where that is, and
// how round it is there.
vec4 corner(int which, out vec4 datum, out vec4 higher) {
    vec2 at;
    bool high = true;
    bool second = which >= 2;
    if (facing == 0u) {
        at = vec2(second, which == 1 || which == 2);
    } else if (facing == 5u) {
        at = vec2(which == 1 || which == 2, second);
    } else {
        high = which == 1 || which == 2;
        at = facing <= 2u ? vec2(facing == 1u, second == (facing == 1u)) : vec2(second != (facing == 3u), facing == 3u);
    }
    vec2 between = (vec2(cell % BLOCK) + at * along) / float(BLOCK);
    datum = mix(mix(At[k], At[k + 1], between.x), mix(At[k + LATTICE], At[k + LATTICE + 1], between.x), between.y);
    higher = mix(mix(Up[k], Up[k + 1], between.x), mix(Up[k + LATTICE], Up[k + LATTICE + 1], between.x), between.y);
    float turned = datum.w;
    float top = mix(height(quad.y), height((quad.y >> 22) | ((quad.x >> 23) & 1u) << 10), turned);
    float bottom = mix(height(quad.y >> 11), height((quad.z >> 24) | ((quad.w >> 24) & 7u) << 8), turned);
    // A side that isn't there in one of its shapes shrinks to nothing on the way, and no further.
    float above = high ? max(top, bottom) : bottom;
    if (seen == 3u && !(high && top - bottom < 1.5)) {
        // Between the first block of water and what is under it: where Minecraft's water ends.
        above += 8.0 / 9.0;
    }
    return ProjMat * ModelViewMat * vec4(datum.xyz + higher.xyz * above, 1.0);
}

// A corner's way out from the edge between it and the one before or after it, on the screen.
vec2 outwards(vec2 edge) {
    return vec2(edge.y, -edge.x) / max(length(edge), 1.0e-9);
}

void main() {
    quad = texelFetch(FarQuads, gl_VertexIndex >> 2);
    int which = gl_VertexIndex & 3;
    cell = ivec2(quad.x & 63u, (quad.x >> 6) & 63u);
    along = vec2(((quad.x >> 12) & 15u) + 1u, ((quad.x >> 16) & 15u) + 1u);
    facing = (quad.x >> 20) & 7u;
    // Under the ground, where only chunks that end let one look.
    seen = (quad.x >> 24) & 3u;
    bool under = seen >= 2u;
    inwards = facing == 1u ? vec2(-1.0, 0.0) : facing == 2u ? vec2(1.0, 0.0) : facing == 3u ? vec2(0.0, -1.0)
            : facing == 4u ? vec2(0.0, 1.0) : vec2(0.0);
    if (inwards != vec2(0.0)) {
        // A side is one cell deep.
        along = max(along * abs(inwards.yx), abs(inwards));
    }
    ivec2 block = cell / BLOCK;
    k = block.y * LATTICE + block.x;

    vec4 datum;
    vec4 higher;
    vec4 ignored;
    vec4 before = corner((which + 3) & 3, ignored, ignored);
    vec4 after = corner((which + 1) & 3, ignored, ignored);
    vec4 here = corner(which, datum, higher);
    if (min(here.w, min(before.w, after.w)) > 0.01) {
        vec2 pixels = 0.5 * ScreenSize;
        vec2 to = (here.xy / here.w - before.xy / before.w) * pixels;
        vec2 on = (after.xy / after.w - here.xy / here.w) * pixels;
        // Some are seen from behind, and turn right.
        float turn = sign(to.x * on.y - to.y * on.x);
        here.xy += turn * GROW * (outwards(to) + outwards(on)) / pixels * here.w;
    }
#ifdef COVERED
    // As if it were nearer: before a chunk that it is about to take over from, or has just made way for.
    here.z += under ? 0.0 : NEARER * ProjMat[3][2];
#endif
    gl_Position = here;

    // A cell's way in the level, east and south.
    vec2 east = (At[k + 1].xz - At[k].xz) / float(BLOCK);
    vec2 south = (At[k + LATTICE].xz - At[k].xz) / float(BLOCK);
    vec2 inside = inwards.x * east + inwards.y * south;
    up = higher.xyz;
    ground = datum.xz + NUDGE * inside;
    // Minecraft shades sides by the level's axes. Where it isn't flat they mean nothing: there all are alike.
    float shade = facing == 0u ? 1.0 : facing == 5u ? 0.5
            : mix(dot(vec2(0.6, 0.8), inside * inside) / max(dot(inside, inside), 1.0e-6), 0.7, higher.w);
    color = mix(rgb(quad.z), rgb(quad.w), datum.w) * (under ? 1.0 : shade);
}
