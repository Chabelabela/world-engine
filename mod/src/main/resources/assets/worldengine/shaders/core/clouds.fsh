#version 330
#extension GL_ARB_separate_shader_objects : require

#include <worldengine:air.glsl>

// The clouds round a planet: what Clouds.java explains. "Up" is away from the planet's middle; places are seen from it
// along the clouds' axes, distances are from the camera.
layout(std140) uniform CloudLayer {
    mat4 ToScreen;   // from places seen from the camera
    mat4 ToClouds;   // turns the level's axes into the clouds'
    vec4 Eye;        // where the camera is; how far from the planet's middle the clouds' lower side is
    vec4 Layer;      // metres in a step of thickness; how many steps; the density needed; how much of a moment is over
    vec4 Look;       // how wide a pixel is a metre away; how much of clouds is shown; how much of the veil; whether to mark
    vec4 Rain;       // how much it rains; how many metres a cell is wide
};

uniform sampler2D CloudsBefore;
uniform sampler2D CloudsAfter;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

const int CELLS = 1024;
const int MOST_STEPS = 48;
const float PER_STEP = 0.1;
const float GROWS = 0.3;
// Metres into a cell where it is looked which one it is.
const float NUDGE = 0.03;

const int TOP_SIDE = 0;
const int BOTTOM_SIDE = 1;
const int EAST_SIDE = 2;
const int SOUTH_SIDE = 3;

const vec3 OUT[6] = vec3[6](vec3(1, 0, 0), vec3(0, 0, -1), vec3(-1, 0, 0), vec3(0, 0, 1), vec3(0, 1, 0), vec3(0, -1, 0));
const vec3 EAST[6] = vec3[6](vec3(0, 0, -1), vec3(-1, 0, 0), vec3(0, 0, 1), vec3(1, 0, 0), vec3(-1, 0, 0), vec3(-1, 0, 0));
const vec3 SOUTH[6] = vec3[6](vec3(0, -1, 0), vec3(0, -1, 0), vec3(0, -1, 0), vec3(0, -1, 0), vec3(0, 0, -1), vec3(0, 0, 1));

int faceOf(vec3 place) {
    vec3 a = abs(place);
    if (a.x >= a.y && a.x >= a.z) {
        return place.x > 0.0 ? 0 : 2;
    }
    if (a.y >= a.z) {
        return place.y > 0.0 ? 4 : 5;
    }
    return place.z < 0.0 ? 1 : 3;
}

// Where on its face a place is, from 0 to 1.
vec2 onFace(vec3 place, int face) {
    vec2 tangents = vec2(dot(place, EAST[face]), dot(place, SOUTH[face])) / dot(place, OUT[face]);
    return atan(tangents) * (2.0 / PI) + 0.5;
}

float thick(float density) {
    float over = (density - Layer.z) / PER_STEP;
    if (over <= 0.0) {
        return 0.0;
    }
    return Layer.x * min(floor(over) + smoothstep(0.0, GROWS, fract(over)), Layer.y);
}

float densityAt(int face, ivec2 cell) {
    ivec2 texel = ivec2(face % 3, face / 3) * CELLS + cell;
    return mix(texelFetch(CloudsBefore, texel, 0).r, texelFetch(CloudsAfter, texel, 0).r, Layer.w);
}

// How far away the line of sight leaves a cell one way, east or south: cells end at planes through the planet's middle.
float leaves(vec3 way, vec3 outwards, vec3 along, int cell) {
    bool rises = dot(way, along) * dot(Eye.xyz, outwards) > dot(Eye.xyz, along) * dot(way, outwards);
    float end = tan((float(cell + (rises ? 1 : 0)) / float(CELLS / 2) - 1.0) * (PI / 4.0));
    vec3 plane = along - end * outwards;
    float towards = dot(way, plane);
    return abs(towards) < 1.0e-9 ? 1.0e9 : -dot(Eye.xyz, plane) / towards;
}

// The first cloud between two distances, through a layer that has all of them: how far it is, how thick, which side of
// it is seen. Of a cloud that the camera is in, nothing is seen here. "aside" and "along" are those of the way to the
// planet's middle.
bool march(vec3 way, float along, float aside2, float from, float to, int side, out float at, out float tall,
        out int seen) {
    float t = from;
    bool within = from == 0.0;
    at = 0.0;
    tall = 0.0;
    seen = side;
    for (int i = 0; i < MOST_STEPS; i++) {
        vec3 place = Eye.xyz + (t + NUDGE) * way;
        int face = faceOf(place);
        ivec2 cell = clamp(ivec2(floor(onFace(place, face) * float(CELLS))), 0, CELLS - 1);
        float byEast = leaves(way, OUT[face], EAST[face], cell.x);
        float bySouth = leaves(way, OUT[face], SOUTH[face], cell.y);
        // Rounding may put the end before the start.
        byEast = byEast <= t ? (byEast > t - 1.0 ? t + NUDGE : 1.0e9) : byEast;
        bySouth = bySouth <= t ? (bySouth > t - 1.0 ? t + NUDGE : 1.0e9) : bySouth;
        float next = min(min(byEast, bySouth), to);
        tall = thick(densityAt(face, cell));
        if (tall > 0.0) {
            // Where the line of sight goes in through this height and out again. That is the same for all cells as high:
            // told by the place itself, there would be sides to see here and there where two of them meet.
            float top = Eye.w + tall;
            float half2 = top * top - aside2;
            float half1 = sqrt(max(half2, 0.0));
            float down = -along - half1;
            if (half2 > 0.0 && down < t && t < -along + half1) {
                if (!within) {
                    at = t;
                    seen = side;
                    return true;
                }
            } else {
                within = false;
                if (half2 > 0.0 && down >= t && down < next) {
                    at = down;
                    seen = TOP_SIDE;
                    return true;
                }
            }
        } else {
            within = false;
        }
        if (next >= to) {
            return false;
        }
        side = byEast < bySouth ? EAST_SIDE : SOUTH_SIDE;
        t = next;
    }
    return false;
}

// How little can be seen through a cloud so many steps thick. A new one is hardly there yet.
float covers(float steps) {
    return steps < 1.0 ? 0.86 * steps : mix(0.86, 0.97, (steps - 1.0) / 3.0);
}

// How the clouds at a place look, seen from the planet's middle along the level's axes, on a side lit so much.
vec3 cloudColor(vec3 place, float lit, float under) {
    vec3 direct;
    vec3 around;
    sunlight(place, 60.0, direct, around);
    // To eyes that are used to daylight, that is white.
    vec3 light = SUN * (0.07 * direct + 0.6 * around) * vec3(1.0, 1.12, 1.24) + vec3(0.004, 0.005, 0.009);
    vec3 color = display(light) * lit;
    // Rain clouds are dark from below.
    color *= 1.0 - under * Rain.x * (0.45 + 0.25 * Weather.y);
    color = mix(color, vec3(0.8, 0.8, 1.0), 0.3 * Weather.z);
    return color;
}

// Seen through the air before it.
vec3 hazy(vec3 color, vec3 way, float distance) {
    vec3 light;
    vec3 through;
    lookThrough(way, distance, light, through);
    vec3 thickness = max(1.0 - through, 1.0e-6);
    vec3 haze = display(light / thickness) * thickness * mix(vec3(1.0), vec3(0.7, 0.6, 0.6), Weather.w);
    return haze + color * through;
}

float depthAt(vec3 way, float distance) {
    vec4 there = ToScreen * vec4(way * distance, 1.0);
    return there.z / there.w;
}

// Clouds so far away that a pixel has many of them: how much of it they cover, and what they look like on average.
vec4 distant(vec3 way, vec3 inClouds, float along, float aside2, float from, float to, out float at) {
    float middle = Eye.w + 1.5 * Layer.x;
    float half2 = middle * middle - aside2;
    at = half2 <= 0.0 ? -along : from < -along ? -along - sqrt(half2) : -along + sqrt(half2);
    at = clamp(at, from, to);
    vec3 place = Eye.xyz + at * inClouds;
    float slant = max(abs(dot(place, inClouds)) / length(place), 0.03);
    float wide = at * Look.x / sqrt(slant) / Rain.y;
    float level = clamp(log2(max(wide, 1.0)), 0.0, 7.0);
    int face = faceOf(place);
    float edge = 0.5 * exp2(ceil(level)) / float(CELLS);
    vec2 on = (clamp(onFace(place, face), edge, 1.0 - edge) + vec2(face % 3, face / 3)) / vec2(3.0, 2.0);
    float density = mix(textureLod(CloudsBefore, on, level).r, textureLod(CloudsAfter, on, level).r, Layer.w);
    // How much of an area is covered whose mean this is: measured.
    float spread = 0.03 * pow(max(level, 0.7), 1.22);
    float cover = smoothstep(Layer.z - spread, Layer.z + spread, density);
    // Seen from the side, there is more than one of them in the way.
    float ways = 1.0 + min(1.5 * Layer.x / slant, to - from) / (4.0 * Rain.y);
    cover = 1.0 - pow(1.0 - cover, ways);
    float tall = clamp((density - Layer.z) / PER_STEP, 1.0, Layer.y);
    bool above = dot(place, inClouds) < 0.0;
    vec3 color = above ? cloudColor(way * at - Middle.xyz, 0.97, 0.0) : cloudColor(way * at - Middle.xyz, 0.75, 1.0);
    return vec4(color, cover * covers(tall));
}

void main() {
    vec3 way = normalize((ToLevel * vec4(texCoord * 2.0 - 1.0, 0.0, 1.0)).xyz);
#ifdef VEIL
    gl_FragDepth = depthAt(way, 8.0);
    fragColor = vec4(cloudColor(-Middle.xyz, 0.88, 0.6), 0.85 * Look.z * Look.y);
#else
    vec3 inClouds = mat3(ToClouds) * way;
    float along = dot(inClouds, Eye.xyz);
    vec3 aside = Eye.xyz - along * inClouds;
    float aside2 = dot(aside, aside);
    float highest = Eye.w + Layer.x * Layer.y;
    float outer2 = highest * highest - aside2;
    if (outer2 <= 0.0) {
        discard;
    }
    float outer = sqrt(outer2);
    float to = -along + outer;
    if (to <= 0.0) {
        discard;
    }
    float from = max(-along - outer, 0.0);
    // Below the clouds there are none: the way through them may have two parts.
    float from2 = 1.0;
    float to2 = 0.0;
    int side = TOP_SIDE;
    float inner2 = Eye.w * Eye.w - aside2;
    if (inner2 > 0.0) {
        float inner = sqrt(inner2);
        float ground2 = (Middle.w - 4.0) * (Middle.w - 4.0) - aside2;
        bool ground = ground2 > 0.0 && -along - sqrt(ground2) > 0.0;
        if (-along - inner > from) {
            if (!ground) {
                from2 = -along + inner;
                to2 = to;
            }
            to = -along - inner;
        } else if (-along + inner > from) {
            if (ground) {
                discard;
            }
            from = -along + inner;
            side = BOTTOM_SIDE;
        }
    }

    // Up to where a cell is about a pixel wide, one by one; beyond that, on average.
    float whole = 0.5 * Rain.y / Look.x;
    float single = 1.0 - smoothstep(whole, 2.0 * whole, from);
    float at = 0.0;
    float tall = 0.0;
    int seen = TOP_SIDE;
    vec4 near = vec4(0.0);
    bool hit = false;
    if (single > 0.0) {
        hit = march(inClouds, along, aside2, from, to, side, at, tall, seen);
        if (!hit && from2 < to2) {
            hit = march(inClouds, along, aside2, from2, to2, BOTTOM_SIDE, at, tall, seen);
        }
        if (hit) {
            float lit = seen == TOP_SIDE ? 1.0 : seen == BOTTOM_SIDE ? 0.74 : seen == EAST_SIDE ? 0.9 : 0.83;
            float thickness = tall / Layer.x;
            if (seen == BOTTOM_SIDE) {
                lit -= 0.03 * max(thickness - 1.0, 0.0);
            }
            float under = seen == TOP_SIDE ? 0.0 : seen == BOTTOM_SIDE ? 1.0 : 0.5;
            near = vec4(cloudColor(way * at - Middle.xyz, lit, under), covers(thickness));
        }
    }
    vec4 color = near;
    float distance = at;
    if (single < 1.0) {
        float farAt;
        vec4 far = distant(way, inClouds, along, aside2, from, to, farAt);
        if (from2 < to2) {
            float beyond;
            vec4 second = distant(way, inClouds, along, aside2, from2, to2, beyond);
            float alpha = far.a + second.a * (1.0 - far.a);
            far = vec4((far.rgb * far.a + second.rgb * second.a * (1.0 - far.a)) / max(alpha, 1.0e-6), alpha);
        }
        float alpha = mix(far.a, near.a, single);
        color = vec4(mix(far.rgb * far.a, near.rgb * near.a, single) / max(alpha, 1.0e-6), alpha);
        distance = hit && single > 0.5 ? at : farAt;
    }
    if (color.a <= 0.004) {
        discard;
    }
    gl_FragDepth = depthAt(way, distance);
    fragColor = Look.w > 0.0 ? vec4(0.0, 1.0, 0.0, 1.0)
            : vec4(hazy(color.rgb, way, distance), color.a * Look.y);
#endif
}
