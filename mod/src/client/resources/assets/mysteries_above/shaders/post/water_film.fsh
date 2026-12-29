#version 330

// The world through a film of water over the face (client/render/FilmLens). The water runs down before the eyes in folds that
// bend what is behind them; towards the edges it is thicker, darker and carries foam. It closes from below and opens the same way.

uniform sampler2D InSampler;

in vec2 texCoord;

layout(std140) uniform WaterFilmConfig {
    vec4 Knobs;   // x seconds, y how far it has closed, z motion
};

out vec4 fragColor;

// In whole numbers: a sine of a great time is not the same from both sides of a cell, and the water had seams there.
float hash(vec2 p) {
    ivec2 i = ivec2(p);
    uint h = uint(i.x) * 374761393u + uint(i.y) * 668265263u;
    h = (h ^ (h >> 13)) * 1274126177u;
    return float((h ^ (h >> 16)) & 0xFFFFu) / 65535.0;
}

float noise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
}

// How thick the water is at a place: folds drawn out downwards, running at two speeds.
float depth(vec2 p, float t) {
    return 0.62 * noise(vec2(p.x * 5.0 + 0.5 * sin(p.y * 3.0 + t * 0.7), p.y * 1.9 + t * 0.55)) + 0.38 * noise(vec2(p.x * 12.0, p.y * 4.5 + t * 1.15));
}

void main() {
    vec2 size = vec2(textureSize(InSampler, 0));
    float aspect = size.x / size.y;
    vec2 p = vec2(texCoord.x * aspect, texCoord.y);
    float t = Knobs.x * Knobs.z;

    // The rim of it climbs from the chin to the brow, ragged.
    float rim = Knobs.y * 1.35 - 0.1 + 0.07 * (noise(vec2(p.x * 6.0, t)) - 0.5);
    float in_ = smoothstep(rim + 0.03, rim - 0.03, texCoord.y);

    vec2 e = vec2(0.012, 0.0);
    float d = depth(p, t);
    vec2 slope = vec2(depth(p + e.xy, t) - d, depth(p + e.yx, t) - d) / e.x;
    // Where the folds are steep the world would come apart in shreds.
    slope /= max(1.0, length(slope) / 1.6);
    vec2 off = texCoord - 0.5;
    float edge = smoothstep(0.12, 0.55, length(off * vec2(1.0, 0.95)));
    vec2 bend = -slope * mix(0.0026, 0.0075, edge) * in_;

    // Out of focus, the more the nearer the edge.
    float blur = mix(2.2, 11.0, edge) * in_ * size.y / 1080.0;
    vec3 colour = vec3(0.0);
    for (int i = 0; i < 9; i++) {
        float a = float(i) * 2.39996;
        float r = sqrt(float(i) / 9.0) * blur;
        colour += texture(InSampler, clamp(texCoord + bend + vec2(cos(a), sin(a)) * r / size, 0.001, 0.999)).rgb;
    }
    colour /= 9.0;

    vec3 cold = colour * vec3(0.66, 0.93, 0.97) + vec3(0.0, 0.022, 0.03);
    cold = mix(cold, vec3(0.105, 0.33, 0.40) * (0.45 + 0.9 * dot(colour, vec3(0.3, 0.59, 0.11))), 0.62 * edge);
    // Light lies along the folds, on the pixel grid as all the mod's water does.
    vec2 grid = floor(texCoord * vec2(aspect, 1.0) * 150.0) / 150.0;
    float crest = depth(grid, t);
    float shine = smoothstep(0.66, 0.80, crest) * (0.08 + 0.16 * edge);
    float foam = step(0.74, noise(grid * 42.0 + vec2(0.0, t * 1.7)) * 0.5 + 0.5 * crest) * smoothstep(0.55, 1.0, edge) * 0.4;
    cold = mix(cold, vec3(0.80, 0.94, 0.95), clamp(shine + foam, 0.0, 0.8));
    // And the rim itself, as it climbs over the eyes.
    float lip = smoothstep(0.05, 0.0, abs(texCoord.y - rim)) * step(Knobs.y, 0.999) * 0.6;
    fragColor = vec4(mix(mix(texture(InSampler, texCoord).rgb, cold, in_), vec3(0.85, 0.96, 0.97), lip), 1.0);
}
