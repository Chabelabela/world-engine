#ifndef WORLDENGINE_AIR_GLSL
#define WORLDENGINE_AIR_GLSL

// The air round a planet: the same as Air.java, where it is explained. Directions are along the level's axes, places
// are from the camera, lengths in metres.
layout(std140) uniform AirPlanet {
    mat4 ToLevel;    // from the screen to places
    vec4 Middle;     // of the planet; its radius
    vec4 SunAt;      // where the sun is; how much of the ground that is missing is drawn elsewhere
    vec4 Scatter;    // how much light a metre of air scatters; in how many metres it gets e times thinner
    vec4 ToSun;      // how much a metre of it takes from sunlight; as many metres for dust
    vec4 Dust;       // how much light a metre scatters; how much forwards; how high the air ends; whether to mark holes
    vec4 Weather;    // how grey the sky is; thunder; lightning; how much a boss darkens it
    vec4 Horizon;    // the colour of the haze where the ground ends if there is no far terrain; whether there is
};

const float DUST_TAKES = 1.1;
const float SUN = 30.0;
const vec3 GLOW = vec3(0.0011, 0.0014, 0.005);
const float TOP = 8.0;
const float PI = 3.14159265;

float upwards(float r, float up) {
    float y = up * sqrt(0.5 * r);
    return sqrt(2.0 * r) / (y + sqrt(y * y + 4.0 / PI));
}

float airTo(float radius, float height, float up) {
    float r = max(radius + height, 1.0e-6);
    float above = upwards(r, abs(up)) * exp(-height);
    if (up >= 0.0) {
        return above;
    }
    float lowest = sqrt(max(1.0 - up * up, 0.0)) * r;
    return 2.0 * upwards(lowest, 0.0) * exp(min(radius - lowest, 30.0)) - above;
}

// The sunlight that comes straight to a place, seen from the planet's middle, and what comes from the sky all around.
// The planet's shadow fades over so many metres to either side.
void sunlight(vec3 place, float edge, out vec3 direct, out vec3 around) {
    float radius = Middle.w;
    float r = length(place);
    float up = dot(place, SunAt.xyz) / r;
    float lowest = up < 0.0 ? r * sqrt(max(1.0 - up * up, 0.0)) - radius : 10000.0;
    float day = smoothstep(-edge, edge, lowest);
    vec3 depth = ToSun.rgb * airTo(radius / Scatter.w, (r - radius) / Scatter.w, up) * Scatter.w
            + airTo(radius / ToSun.w, (r - radius) / ToSun.w, up) * ToSun.w * Dust.x * DUST_TAKES;
    direct = exp(-depth) * day;
    around = 0.5 / (4.0 * PI) * exp(-0.25 * depth) * day;
}

// What the air from the camera to a distance in a direction adds, and what it lets through.
void lookThrough(vec3 direction, float distance, out vec3 light, out vec3 through) {
    vec3 eye = -Middle.xyz;
    float radius = Middle.w;
    float top = Dust.z;
    float along = dot(direction, eye);
    vec3 beside = eye - along * direction;
    float inside = top * top - dot(beside, beside);
    light = vec3(0.0);
    through = vec3(1.0);
    if (inside <= 0.0) {
        return;
    }
    float half_ = sqrt(inside);
    float from = max(-along - half_, 0.0);
    float to = min(-along + half_, distance);
    if (to <= from) {
        return;
    }
    bool within = dot(eye, eye) < top * top;
    float turn = dot(direction, SunAt.xyz);
    float byAir = 3.0 / (16.0 * PI) * (1.0 + turn * turn);
    float g = Dust.y;
    float byDust = 3.0 / (8.0 * PI) * (1.0 - g * g) * (1.0 + turn * turn)
            / ((2.0 + g * g) * pow(1.0 + g * g - 2.0 * g * turn, 1.5));
    float end = exp(-TOP);
    int steps = to - from < 1500.0 ? 8 : 16;
    float last = from;
    for (int i = 1; i <= steps; i++) {
        float part = float(i) / float(steps);
        float next = from + (to - from) * (within ? part * part : part);
        float step_ = next - last;
        vec3 place = eye + 0.5 * (last + next) * direction;
        last = next;
        float height = max(length(place) - radius, 0.0);
        float air = max(exp(-height / Scatter.w) - end, 0.0) / (1.0 - end) * step_;
        float dust = exp(-height / ToSun.w) * Dust.x * step_;
        vec3 direct;
        vec3 around;
        sunlight(place, max(60.0, step_), direct, around);
        vec3 scattered = Scatter.rgb * air;
        vec3 lost = max(scattered + dust * DUST_TAKES, 1.0e-9);
        vec3 kept = exp(-lost);
        light += through * (scattered * (byAir * direct + around) + dust * (byDust * direct + around))
                * (1.0 - kept) / lost;
        through *= kept;
    }
    light *= SUN * (1.0 - 0.8 * Weather.x) * (1.0 - 0.5 * Weather.y);
    vec3 grey = dot(light, vec3(0.25, 0.6, 0.15)) * vec3(0.95, 0.98, 1.08);
    light = mix(light, grey, 0.85 * Weather.x) + (1.0 - through) * GLOW;
}

// Light as the screen shows it.
vec3 display(vec3 light) {
    float most = max(max(light.r, light.g), max(light.b, 1.0e-9));
    vec3 shown = 0.8 * light * (1.0 - exp(-most)) / most + 0.2 * (1.0 - exp(-light));
    return pow(shown, vec3(1.0 / 2.2));
}

#endif
