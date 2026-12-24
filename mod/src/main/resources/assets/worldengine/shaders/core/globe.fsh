#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec3 up;

layout(location = 0) out vec4 fragColor;

// How much light there is on the night side, for those in space.
const float NIGHT = 0.07;

void main() {
    // ModelOffset is where the sun is. Dusk is as wide as on the ground.
    float height = dot(normalize(up), ModelOffset);
    float light = mix(NIGHT * ColorModulator.a, 1.0, smoothstep(-0.12, 0.22, height)) * (0.85 + 0.15 * max(height, 0.0));
    // Colours are multiplied by the opacity already: with none, the globe only adds its light to the sky's.
    fragColor = vec4(texture(Sampler0, texCoord0).rgb * light * ColorModulator.rgb, ColorModulator.a);
}
