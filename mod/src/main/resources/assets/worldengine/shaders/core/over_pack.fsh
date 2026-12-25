#version 330
#extension GL_ARB_separate_shader_objects : require

// The planet, put where a shaderpack drew nothing solid: what OverPack.java explains.
layout(std140) uniform Over {
    vec4 Share;  // how much of the pack's sky gives way; how many metres away its ground begins to, and has done
    vec4 Lens;   // of the projection: how wide, how high, and the two that make depth of distance
};
uniform sampler2D Planet;
uniform sampler2D PlanetDepth;
uniform sampler2D PackDepth;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    float share = Share.x;
    float solid = texelFetch(PackDepth, pixel, 0).r;
    if (solid > 0.0) {
        // Far away the pack's fog is before the ground. That is as far away in both pictures; what stands on it isn't.
        float slant = length(vec3((texCoord * 2.0 - 1.0) / Lens.xy, 1.0));
        float distance = slant * Lens.w / (solid + Lens.z);
        float ground = slant * Lens.w / max(texelFetch(PlanetDepth, pixel, 0).r + Lens.z, 1.0e-9);
        share *= smoothstep(Share.y, Share.z, distance)
                * (1.0 - smoothstep(0.5, 1.5, abs(ground - distance) - 0.002 * distance));
        if (share <= 0.0) {
            discard;
        }
    }
    fragColor = vec4(texelFetch(Planet, pixel, 0).rgb, share);
}
