#version 330

// The Sky of Spirituality over the Mind World (client/render/SpiritSky): night, a few stars, and northern lights.
//
// The lights are a volume, not a picture: curtains hang in a slab of air high over the viewer, and every pixel of
// open sky walks its line of sight up through that slab, gathering what glows. A curtain stands wherever a slow field
// crosses its middle value, so it winds and folds and never ends in an edge; it is sharp at the hem and thins out
// upwards, green to teal to blue to violet; finer noise along it makes the rays. Looking up along the curtains the
// rays draw together, as they do over one's head in the north.

uniform sampler2D Noise;

in vec2 texCoord;

layout(std140) uniform SpiritSkyConfig {
    mat4 Unproject;  // from the screen to a direction from the eye
    vec4 Eye;        // xyz where the eye is, w seconds
    vec4 Mist;       // rgb what the world fades into at the horizon
};

out vec4 fragColor;

const int STEPS = 48;
// The slab, in blocks above the eye at the height of the dream layer.
const float HEM = 170.0;
const float DEPTH = 560.0;
// Blocks to one repeat of the noise.
const float REPEAT = 3000.0;

const vec3 ZENITH = vec3(0.010, 0.012, 0.030);
const vec3 NIGHT = vec3(0.022, 0.032, 0.066);

const vec3 GREEN = vec3(0.11, 0.74, 0.40);
const vec3 TEAL = vec3(0.09, 0.68, 0.58);
const vec3 BLUE = vec3(0.07, 0.36, 0.60);
const vec3 VIOLET = vec3(0.14, 0.16, 0.44);

float hash(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.x + p.y) * p.z);
}

// Stars as the game has them: small squares, each on its own face of a cube round the eye.
float stars(vec3 dir) {
    vec3 a = abs(dir);
    float m = max(a.x, max(a.y, a.z));
    vec2 face = m == a.x ? dir.yz / a.x : m == a.y ? dir.xz / a.y : dir.xy / a.z;
    float side = m == a.x ? sign(dir.x) : m == a.y ? 2.0 * sign(dir.y) : 3.0 * sign(dir.z);
    vec2 cell = floor(face * 46.0);
    float pick = hash(vec3(cell, side * 7.0));
    if (pick < 0.955) return 0.0;
    vec2 at = fract(face * 46.0) - vec2(hash(vec3(cell, side * 7.0 + 1.0)), hash(vec3(cell, side * 7.0 + 2.0))) * 0.8 - 0.1;
    float size = 0.03 + 0.05 * hash(vec3(cell, side * 7.0 + 3.0));
    float twinkle = 0.75 + 0.25 * sin(Eye.w * 1.7 + pick * 900.0);
    return step(max(abs(at.x), abs(at.y)), size) * twinkle * (0.35 + 0.65 * hash(vec3(cell, side * 7.0 + 4.0)));
}

vec3 tint(float h) {
    vec3 c = mix(GREEN, TEAL, smoothstep(0.02, 0.18, h));
    c = mix(c, BLUE, smoothstep(0.16, 0.48, h));
    return mix(c, VIOLET, smoothstep(0.50, 0.95, h));
}

vec3 lights(vec3 dir) {
    if (dir.y < 0.02) return vec3(0.0);
    // Rising towards the slab brings it nearer, though never within reach.
    float hem = HEM - clamp((Eye.y - 130.0) * 0.6, -40.0, 60.0);
    vec2 slope = dir.xz / dir.y;
    float time = Eye.w;
    // Where within a step each pixel starts, so the steps do not show as shelves.
    float jitter = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    // A low line of sight crosses the slab in long strides: the curtains are taken broader there, or it steps over them.
    float stride = length(slope) * DEPTH / float(STEPS) / REPEAT;

    vec3 sum = vec3(0.0);
    for (int i = 0; i < STEPS; i++) {
        float h = (float(i) + jitter) / float(STEPS);
        h *= h;  // finer at the hem, where the edge is
        vec2 p = (Eye.xz + slope * (hem + DEPTH * h)) / REPEAT;
        vec2 bend = texture(Noise, p * 0.7 + vec2(time * 0.0016, -time * 0.0011)).gr - 0.5;
        vec2 q = p + bend * vec2(0.10, 0.14) + vec2(-time * 0.0011, time * 0.0006);
        // Drawn out one way, as real lights lie along one latitude: long arcs across the sky, not curls of every kind.
        float field = texture(Noise, q * vec2(0.4, 1.0)).r;
        float width = 0.13 + stride * 3.6;
        float fold = abs(field - 0.5) / width;
        float curtain = (0.82 * exp(-fold * fold * 1.6) + 0.18 * exp(-fold * 0.8)) * min(1.0, 0.13 / width * 1.6);
        // Where the curtains are thick and where the sky is left dark.
        float gather = mix(0.35, 1.0, smoothstep(0.10, 0.62, texture(Noise, p * 0.45 + vec2(time * 0.0006, 0.31)).g));
        // Rays: some of the curtain reaches far higher than the rest, and they wander along it.
        float ray = texture(Noise, q * 2.2 + bend * 0.25 + vec2(time * 0.0034, -time * 0.0022)).b;
        // Far off the rays are finer than a stride: there the glow is even, or they would stand like a row of posts.
        ray = mix(ray, 0.45, smoothstep(0.008, 0.030, stride));
        ray *= ray * ray * ray;  // few stand out, the rest is one soft band
        float reach = 0.30 + 0.22 * ray;
        float rise = smoothstep(0.0, 0.050, h) * exp(-h / reach);
        float step_ = 2.0 * sqrt(h) / float(STEPS);
        sum += tint(h) * curtain * gather * rise * (0.80 + 0.55 * ray) * step_;
    }
    // The longer the line through the glow the brighter, but the horizon's mist swallows the last of it.
    float through = min(sqrt(1.0 + dot(slope, slope)), 3.2);
    return sum * through * smoothstep(0.05, 0.22, dir.y);
}

void main() {
    vec4 far = Unproject * vec4(texCoord * 2.0 - 1.0, 1.0, 1.0);
    vec3 dir = normalize(far.xyz / far.w);
    float up = max(dir.y, 0.0);
    vec3 sky = mix(NIGHT, ZENITH, smoothstep(0.05, 0.75, up));
    vec3 glow = lights(dir) * 3.2;
    sky += stars(dir) * vec3(0.80, 0.88, 1.0) * smoothstep(0.03, 0.30, up) * (1.0 - min(0.75, dot(glow, vec3(0.5))));
    // Bright folds run towards white-green, as light does, rather than clipping to a flat colour.
    sky += glow / (1.0 + 0.45 * max(glow.r, max(glow.g, glow.b)));
    sky = mix(Mist.rgb, sky, smoothstep(-0.02, 0.10, dir.y));
    // The night is a few shades of one colour: without this they show as bands.
    sky += (hash(vec3(gl_FragCoord.xy, 1.0)) - 0.5) / 255.0;
    fragColor = vec4(sky, 1.0);
}
