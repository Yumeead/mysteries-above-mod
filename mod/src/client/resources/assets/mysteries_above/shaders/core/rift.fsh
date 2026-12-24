#version 330

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

// The corridor behind a door of the Door pathway: a flat face in the doorway, and behind it a passage
// deeper than the wall it stands in — arch after arch receding in half-block steps, each one pixel
// wide, to a glow at its end in the colour of where it leads.
//
// Interior mapping: the view ray is followed into a virtual corridor of the arch's own cross-section.
// At each frame's depth it is either still inside the arch — on that frame's one-pixel line, or past
// it — or it has left the arch, and then it struck the corridor's wall between this frame and the
// last. Everything is snapped to sixteenths of a block, so the corridor steps the way blocks do.
// No stencil, no second scene: one quad, and no depth fight with the wall it is cut into.

in vec4 vertexColor;
in vec2 local;
in vec3 position;
in vec3 into;
in float depth;
in float seconds;
flat in int end;

out vec4 fragColor;

const float PIXEL = 1.0 / 16.0;
// The arch: a block across, straight jambs to SPRING, then a half circle.
const float HALF = 0.5;
const float SPRING = 1.5;
// A frame every half block, at most this many.
const float STEP = 0.5;
const int MAX_FRAMES = 16;
// How bright a frame is at the mouth and at the end; the walls near and far, lit from the end.
const float FRAME_NEAR = 0.8;
const float FRAME_FAR = 0.3;
const float WALL_NEAR = 0.07;
const float WALL_FAR = 0.38;
// The end glows, brightest at its middle.
const float END = 1.0;
const float END_EDGE = 0.55;
// Light this bright washes towards white.
const float WHITE = 0.35;
// The frames pulse inwards, slowly: the corridor breathes.
const float PULSE = 0.15;
// Right at the eye the corridor would be a wall across the view: it thins out nearer than this.
const float NEAR_START = 0.3;
const float NEAR_END = 1.2;

vec2 snapped(vec2 p) {
    return (floor(p / PIXEL) + 0.5) * PIXEL;
}

bool inside(vec2 p) {
    p = snapped(p);
    if (p.y < 0.0) return false;
    if (p.y <= SPRING) return abs(p.x) < HALF;
    vec2 q = vec2(p.x, p.y - SPRING);
    return dot(q, q) < HALF * HALF;
}

// Away from the corridor's middle, square to its wall: the jambs face sideways, the arch outwards.
vec2 outward(vec2 p) {
    return p.y <= SPRING ? vec2(sign(p.x), 0.0) : normalize(vec2(p.x, p.y - SPRING));
}

float hash(vec2 p) {
    vec3 q = fract(p.xyx * vec3(0.1031, 0.1030, 0.0973));
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

float noise(vec2 p) {
    vec2 i = floor(p), f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
}

// Square stars, a pixel or a small cross, twinkling out of step. [q] is where one looks, so they stay as far as stars do.
float stars(vec2 q) {
    vec2 cell = floor(q * 90.0);
    float h = hash(cell);
    float one = h > 0.93 ? 0.35 + 0.65 * (0.5 + 0.5 * sin(seconds * (1.0 + 3.0 * hash(cell + 7.0)) + h * 400.0)) : 0.0;
    vec2 home = floor(cell / 11.0);
    vec2 heart = home * 11.0 + 2.0 + floor(vec2(hash(home + 3.0), hash(home + 5.0)) * 7.0);
    vec2 off = abs(cell - heart);
    float beat = 0.7 + 0.3 * sin(seconds * 1.7 + hash(home) * 30.0);
    if (hash(home + 11.0) > 0.45) one = max(one, off.x + off.y < 0.5 ? 1.0 : (off.x + off.y < 1.5 ? 0.45 * beat : 0.0));
    return one;
}

// The Spirit World as it looks from the door (post/spirit_sea, in small): curtains of two families lying over one another.
vec3 sea(vec2 q) {
    float time = seconds * 0.12;
    vec2 warp = vec2(noise(q * 1.6 + time), noise(q * 1.6 + 9.0 - time)) - 0.5;
    vec3 sum = vec3(0.035, 0.026, 0.10);
    for (int i = 0; i < 2; i++) {
        vec2 p = (i == 0 ? q : vec2(-q.x * 0.8 + 3.7, q.y + 1.9)) + warp * 0.9;
        float field = noise(vec2(p.x * 2.6 + time, p.y * 0.9 - time * 0.6)) * 0.65 + noise(vec2(p.x * 5.4, p.y * 1.7 + time)) * 0.35;
        float fold = abs(field - 0.5) / 0.10;
        float ray = 0.55 + 0.45 * noise(vec2(p.x * 16.0, p.y * 1.2 + time * 2.0));
        float curtain = (0.8 * exp(-fold * fold) + 0.3 * exp(-fold * 0.7)) * ray;
        float h = clamp(0.5 + p.y * 0.55, 0.0, 1.0);
        vec3 hue = i == 0 ? mix(vec3(0.10, 0.85, 0.55), vec3(0.30, 0.25, 0.95), h) : mix(vec3(1.00, 0.55, 0.25), vec3(0.85, 0.20, 0.65), h);
        sum += hue * curtain;
    }
    return sum / (1.0 + 0.45 * max(sum.r, max(sum.g, sum.b)));
}

void main() {
    vec3 f = normalize(into);
    vec3 across = normalize(cross(f, vec3(0.0, 1.0, 0.0)));
    vec3 ray = normalize(position);
    vec3 d = vec3(dot(ray, across), ray.y, dot(ray, f));
    vec2 mouth = local;
    // From behind, a door in the air opens the other way: the same corridor, mirrored.
    if (d.z < 0.0) {
        d.z = -d.z;
        d.x = -d.x;
        mouth.x = -mouth.x;
    }
    d.z = max(d.z, 1e-3);

    int frames = min(int(depth / STEP), MAX_FRAMES);
    float light = -1.0;
    // How much of what stands at the end falls on this place, and whether it is one of the frames.
    float lit = 1.0;
    bool frame = false;
    for (int k = 1; k <= MAX_FRAMES; k++) {
        if (k > frames) break;
        float w = float(k) * STEP;
        float t = w / max(depth, STEP);
        vec2 p = mouth + d.xy * (w / d.z);
        if (!inside(p)) {
            light = mix(WALL_NEAR, WALL_FAR, t);
            lit = t;
            break;
        }
        if (!inside(p + outward(p) * PIXEL)) {
            light = mix(FRAME_NEAR, FRAME_FAR, t) * (1.0 - PULSE + PULSE * sin(seconds * 2.0 - w * 1.5));
            frame = true;
            break;
        }
    }
    bool open = light < 0.0;
    if (open) {
        vec2 p = mouth + d.xy * (depth / d.z);
        if (inside(p)) {
            vec2 centre = vec2(0.0, SPRING * 0.6);
            light = mix(END, END_EDGE, clamp(distance(snapped(p), centre) / (SPRING * 0.8), 0.0, 1.0));
        } else {
            light = WALL_FAR;
        }
    }

    vec3 color = mix(vertexColor.rgb, vec3(1.0), WHITE * light) * light;
    vec2 gaze = d.xy / d.z;
    if (end == 1 && !frame) {
        // The walls go out into the dark: nothing but the frames and the stars is left between here and there.
        vec3 dark = vec3(0.006, 0.010, 0.024) + vertexColor.rgb * 0.05 * (open ? 0.0 : 1.0 - lit);
        color = dark + mix(vertexColor.rgb, vec3(1.0), 0.75) * stars(gaze) * (open ? 1.0 : 0.35 + 0.5 * lit);
    } else if (end == 2) {
        // Through so small a window the curtains are drawn finer than in the sky, or there would be one blot of light.
        if (open) color = sea(gaze * 2.6);
        else color = color * 0.55 + sea(gaze) * light * (frame ? 0.9 : 0.6);
    }
    float eye = length(position);
    float fog = total_fog_value(eye, fog_cylindrical_distance(position), FogEnvironmentalStart, FogEnvironmentalEnd,
        FogRenderDistanceStart, FogRenderDistanceEnd);
    color = mix(color, FogColor.rgb, fog * FogColor.a);
    float alpha = vertexColor.a * smoothstep(NEAR_START, NEAR_END, eye);
    // Premultiplied: the corridor is another place, so where it stands it hides what is behind it.
    fragColor = vec4(color * alpha, alpha) * ColorModulator;
}
