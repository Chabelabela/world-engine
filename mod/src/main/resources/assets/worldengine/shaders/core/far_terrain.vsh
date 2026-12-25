#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

// A tile of a planet's far terrain (we_planet::quads). Its quads have two shapes, their own and the coarser tile's, and
// slide from one to the other with distance. Where the ground is, the client has worked out for the tile's lattice points
// (Ground.java); between them it is flat.

// Lattice points along a tile's edge, one every BLOCK cells.
const int LATTICE = 5;
const int BLOCK = 16;
const float HEIGHT_OFFSET = 512.0;
// Quads are a bit larger than they are, so that no light comes through where they meet: this much for each metre they are
// away, which is more than what positions on the screen are rounded by. Sides grow up and down, the rest along the ground,
// which is seen at an angle; there it is at least and at most so many cells.
const float GROW_UP = 2.0e-5;
const float GROW_ALONG = 2.0e-4;
const float GROW_LEAST = 0.02;
const float GROW_MOST = 0.15;
// How far from its edge, in cells, a side is looked up in the map of chunks: it belongs to the cell it is a side of.
const float NUDGE = 0.05;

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

void main() {
    uvec4 quad = texelFetch(FarQuads, gl_VertexIndex >> 2);
    int corner = gl_VertexIndex & 3;
    ivec2 cell = ivec2(quad.x & 63u, (quad.x >> 6) & 63u);
    vec2 along = vec2(((quad.x >> 12) & 15u) + 1u, ((quad.x >> 16) & 15u) + 1u);
    uint facing = (quad.x >> 20) & 7u;

    // Which corner of the quad this is, seen from outside and turning left.
    vec2 at;
    bool high = true;
    vec2 inwards = vec2(0.0);
    if (facing == 0u) {
        at = vec2(corner >= 2, corner == 1 || corner == 2);
    } else {
        high = corner == 1 || corner == 2;
        bool second = corner >= 2;
        if (facing <= 2u) {
            bool east = facing == 1u;
            at = vec2(east, second == east);
            inwards.x = east ? -1.0 : 1.0;
        } else {
            bool south = facing == 3u;
            at = vec2(second != south, south);
            inwards.y = south ? -1.0 : 1.0;
        }
        // A side is one cell deep.
        along = max(along * abs(inwards.yx), abs(inwards));
    }
    ivec2 block = cell / BLOCK;
    int k = block.y * LATTICE + block.x;
    // A cell's way in the level, east and south.
    vec2 east = (At[k + 1].xz - At[k].xz) / float(BLOCK);
    vec2 south = (At[k + LATTICE].xz - At[k].xz) / float(BLOCK);
    vec3 across = (At[k + LATTICE + 1].xyz - At[k].xyz) / float(BLOCK);
    float away = length(At[k].xyz + Up[k].xyz * height(quad.y));
    float grow = clamp(GROW_ALONG * away / length(across), GROW_LEAST, GROW_MOST);
    vec2 place = vec2(cell) + at * along + (at * 2.0 - 1.0) * grow * (vec2(1.0) - abs(inwards));

    vec2 between = place / float(BLOCK) - vec2(block);
    vec4 near = mix(At[k], At[k + 1], between.x);
    vec4 far = mix(At[k + LATTICE], At[k + LATTICE + 1], between.x);
    vec4 datum = mix(near, far, between.y);
    vec4 higher = mix(mix(Up[k], Up[k + 1], between.x), mix(Up[k + LATTICE], Up[k + LATTICE + 1], between.x), between.y);
    up = higher.xyz;
    float turned = datum.w;

    float top = mix(height(quad.y), height((quad.y >> 22) | ((quad.x >> 23) & 1u) << 10), turned);
    float bottom = mix(height(quad.y >> 11), height((quad.z >> 24) | ((quad.w >> 24) & 7u) << 8), turned);
    // A side that isn't there in one of its shapes shrinks to nothing on the way, and no further.
    float more = clamp(top - bottom, 0.0, GROW_UP * away);
    float above = high ? max(top, bottom) + more : bottom - more;
    vec2 inside = inwards.x * east + inwards.y * south;
    ground = datum.xz + NUDGE * inside;
    // Minecraft shades sides by the level's axes. Where it isn't flat they mean nothing: there all are alike.
    float shade = facing == 0u ? 1.0
            : mix(dot(vec2(0.6, 0.8), inside * inside) / max(dot(inside, inside), 1.0e-6), 0.7, higher.w);
    color = mix(rgb(quad.z), rgb(quad.w), turned) * shade;
    gl_Position = ProjMat * ModelViewMat * vec4(datum.xyz + up * above, 1.0);
}
