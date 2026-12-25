#version 330
#extension GL_ARB_separate_shader_objects : require

#include <worldengine:air.glsl>

// The picture so far, of all that is far: stars, sun, planets, their ground.
uniform sampler2D Behind;
uniform sampler2D BehindDepth;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    float depth = texelFetch(BehindDepth, pixel, 0).r;
    bool empty = depth == 0.0;
    if (Dust.w > 0.0 && empty) {
        fragColor = vec4(1.0, 0.0, 1.0, 1.0);
        return;
    }
    // Nothing is as far as this, but everything is nearer than infinitely far.
    vec4 there = ToLevel * vec4(texCoord * 2.0 - 1.0, depth, 1.0);
    vec3 direction = normalize(there.xyz);
    float distance = empty ? 1.0e9 : length(there.xyz) / there.w;
    vec3 behind = texelFetch(Behind, pixel, 0).rgb;

    // The planet itself is in the way, even where its ground isn't drawn. That is a bit lower between its corners, the
    // more so the coarser it is; there the sky goes on.
    float along = dot(direction, Middle.xyz);
    vec3 beside = Middle.xyz - along * direction;
    float body = Middle.w - 4.0 - 0.002 * max(along, 0.0);
    float under = body * body - dot(beside, beside);
    float hit = under > 0.0 ? along - sqrt(under) : -1.0;
    bool missing = empty && hit > 0.0;
    if (missing) {
        distance = hit;
        if (Horizon.w > 0.0) {
            vec3 up = normalize(direction * hit - Middle.xyz);
            behind = vec3(0.30, 0.36, 0.24) * mix(0.1, 1.0, smoothstep(-0.12, 0.22, dot(up, SunAt.xyz)));
        }
    }

    vec3 light;
    vec3 through;
    lookThrough(direction, distance, light, through);
    if (through == vec3(1.0) && !missing) {
        discard;
    }
    vec3 color;
    if (empty && !missing || length(direction * distance - Middle.xyz) > Dust.z) {
        // Out in space: what the air adds is the sky, also before the moon.
        color = display(light);
        color = mix(color, vec3(0.8, 0.8, 1.0), 0.22 * Weather.z * (1.0 - through.g));
        // Eyes that are used to a bright sky see no stars in it. The sun has no part in this.
        if (empty && dot(direction, SunAt.xyz) < 0.9) {
            behind *= 1.0 - smoothstep(0.06, 0.35, dot(color, vec3(0.25, 0.6, 0.15)));
        }
    } else {
        // The colour of endless air like that before the ground, as much of it as there is: as fog in the game.
        vec3 thickness = max(1.0 - through, 1.0e-6);
        color = display(light / thickness) * thickness;
    }
    color *= mix(vec3(1.0), vec3(0.7, 0.6, 0.6), Weather.w);
    color += behind * through;
    if (missing) {
        color = mix(Horizon.rgb, color, SunAt.w);
    }
    // Half a step of noise, against bands in the night sky.
    float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) - 0.5;
    fragColor = vec4(color + noise / 255.0, 1.0);
}
