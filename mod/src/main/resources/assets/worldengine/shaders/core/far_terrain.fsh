#version 330
#extension GL_ARB_separate_shader_objects : require

#include <worldengine:far.glsl>

layout(location = 0) in vec3 color;
layout(location = 1) in vec3 up;
layout(location = 2) in vec2 ground;

layout(location = 0) out vec4 fragColor;

// Minecraft's sky light goes from day to night between these, in days from noon.
const float DUSK = 0.219583;
const float DARK = 0.2975;
// On what part of the way out chunks give way (ChunkCover).
const float GIVES_WAY = 0.2;
// How much light there is on the night side, for those in space.
const float NIGHT = 0.07;

// As core/lightmap has it for a block in the open.
vec3 lightOnGround(vec3 place) {
    float height = dot(place, Pole.xyz);
    float equator = sqrt(max(1.0 - height * height, 1.0e-8));
    float hour = acos(clamp(dot(place, Sun.xyz) / equator, -1.0, 1.0)) / 6.2831853;
    float night = clamp((hour - DUSK) / (DARK - DUSK), 0.0, 1.0);
    vec3 light = Ambient.rgb + Sky.x * mix(1.0, Sky.y, night) * mix(vec3(1.0), Night.rgb, night);
    light = mix(light, light * vec3(0.7, 0.6, 0.6), Dim.y);
    light = clamp(light - vec3(Dim.x), 0.0, 1.0);
    float most = max(max(light.r, light.g), max(light.b, 1.0e-4));
    float rest = 1.0 - most;
    vec3 bright = light * ((1.0 - rest * rest * rest * rest) / most);
    return mix(light, bright, Ambient.w);
}

float lightInSpace(vec3 place) {
    float height = dot(place, Sun.xyz);
    return mix(NIGHT, 1.0, smoothstep(-0.12, 0.22, height)) * (0.85 + 0.15 * max(height, 0.0));
}

void main() {
#ifdef COVERED
    ivec2 chunk = ivec2(floor((ground + Cover.xy) / 16.0));
    if (all(greaterThanEqual(chunk, ivec2(0))) && all(lessThan(chunk, ivec2(128)))) {
        uint share = (Chunks[chunk.y * 4 + (chunk.x >> 5)][(chunk.x >> 3) & 3] >> uint(4 * (chunk.x & 7))) & 15u;
        // On the last part of the way out they give way, each place by itself: no chunk's edge is to be seen.
        float out_ = length(vec2(length(ground) * Cover.z, Cover.w));
        float drawn = min(float(share) / 14.0, (1.0 - out_) / GIVES_WAY);
        // Where both are drawn, pixels are scattered evenly between them.
        float scatter = fract(52.9829189 * fract(dot(floor(gl_FragCoord.xy), vec2(0.06711056, 0.00583715))));
        if (scatter < drawn) {
            discard;
        }
    }
#endif
    vec3 place = normalize(up);
    vec3 light = mix(lightOnGround(place), vec3(lightInSpace(place)), Sun.w);
    fragColor = vec4(color * light * Dim.z, 1.0);
}
