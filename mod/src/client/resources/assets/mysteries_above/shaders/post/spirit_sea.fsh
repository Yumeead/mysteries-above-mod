#version 330

// The Spirit World (Door plan, 4.1): no ground and no sky, only northern lights on every side. The same curtains as over
// the Mind World (post/spirit_sky), but they fill the whole of space instead of hanging in one slab overhead: they stand
// at places of their own, near and far, above the feet and below them, so one flies between them and through them, and
// one that hangs before an island veils it. Far beyond them all stand the seven lights, the only bearings there are.
//
// Every pixel walks its line of sight outwards in growing strides, gathering what glows. Space is cut into storeys, and
// two families of curtains share them half a storey apart, so there is no dark floor between one storey and the next. A
// curtain stands wherever a slow field crosses its middle value; it is sharp at the hem and thins out upwards.

uniform sampler2D Noise;
uniform sampler2D Depth;

in vec2 texCoord;

layout(std140) uniform SpiritSkyConfig {
    mat4 Unproject;  // from the screen to a place relative to the eye
    vec4 Eye;        // xyz where the eye is, w seconds
    vec4 Mist;       // x how the depth is kept: 0 there is none, 1 from 0 to 1, 2 from -1 to 1; y how long the eye has hung still, 0 to 1;
                     // z how far the sea has let go of one, 0 to 1: its lights go out from the farthest to the nearest
};

out vec4 fragColor;

const int STEPS = 96;
const float NEAR = 6.0;
const float FAR = 1500.0;
// Blocks to one repeat of the noise, and to one storey of curtains.
const float REPEAT = 2600.0;
const float STOREY = 340.0;
const float GAIN = 0.022;

const vec3 WAY[7] = vec3[7](
    vec3(0.10, 0.97, 0.20), vec3(0.85, 0.35, 0.40), vec3(-0.75, 0.25, 0.62), vec3(0.15, 0.10, -0.98),
    vec3(-0.80, -0.30, -0.52), vec3(0.62, -0.55, -0.56), vec3(-0.05, -0.92, 0.38));
const vec3 HUE[7] = vec3[7](
    vec3(1.00, 0.18, 0.16), vec3(1.00, 0.52, 0.12), vec3(1.00, 0.90, 0.25), vec3(0.25, 0.95, 0.40),
    vec3(0.20, 0.80, 1.00), vec3(0.28, 0.36, 1.00), vec3(0.72, 0.30, 1.00));

float hash(vec2 p) {
    vec3 q = fract(p.xyx * vec3(0.1031, 0.1030, 0.0973));
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

// Hem, body, crown.
vec3 ramp(vec3 hem, vec3 body, vec3 crown, float h) {
    return mix(mix(hem, body, smoothstep(0.04, 0.32, h)), crown, smoothstep(0.32, 0.85, h));
}

// The first family runs from the north's own green to gold, the second from rose to cyan.
vec3 tint(int family, float h, float region) {
    vec3 one = family == 0 ? ramp(vec3(0.10, 0.80, 0.42), vec3(0.06, 0.52, 0.72), vec3(0.20, 0.16, 0.62), h)
                           : ramp(vec3(1.00, 0.66, 0.20), vec3(0.90, 0.24, 0.36), vec3(0.40, 0.10, 0.52), h);
    vec3 two = family == 0 ? ramp(vec3(0.95, 0.22, 0.50), vec3(0.55, 0.14, 0.72), vec3(0.14, 0.14, 0.60), h)
                           : ramp(vec3(0.12, 0.78, 0.88), vec3(0.12, 0.36, 0.92), vec3(0.42, 0.14, 0.74), h);
    return mix(one, two, smoothstep(0.38, 0.62, region));
}

vec3 curtains(vec3 dir, float until) {
    float reach = FAR * pow(0.03, Mist.z);
    float time = Eye.w;
    float level = sqrt(max(1.0 - dir.y * dir.y, 0.0));
    float growth = log(FAR / NEAR) / float(STEPS);
    // Where within a stride each pixel starts, so the strides do not show as shelves.
    float jitter = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    vec3 sum = vec3(0.0);
    for (int i = 0; i < STEPS; i++) {
        float dist = NEAR * exp(growth * (float(i) + jitter));
        if (dist > until || dist > reach) break;
        float stride = dist * growth;
        vec3 at = Eye.xyz + dir * dist;
        // Close by it is only air, far off the lights sink into one another and away.
        float seen = stride * exp(-dist / 620.0) * smoothstep(4.0, 40.0, dist) * (Mist.z > 0.0 ? 1.0 - smoothstep(0.4 * reach, reach, dist) : 1.0);
        for (int family = 0; family < 2; family++) {
            vec2 p = at.xz / REPEAT;
            if (family == 1) p = vec2(p.y + 0.61, -p.x - 0.37);
            vec2 bend = texture(Noise, p * 0.7 + vec2(time * 0.0016, -time * 0.0011)).gr - 0.5;
            float lift = (at.y + bend.x * 170.0) / STOREY + 0.5 * float(family);
            float storey = floor(lift), h = lift - storey;
            vec2 q = p + bend * vec2(0.10, 0.14) + vec2(-time * 0.0011, time * 0.0006) + storey * vec2(0.237, 0.411);
            float field = texture(Noise, q * vec2(0.5, 1.25)).r;
            // A stride longer than a curtain is thick would step over it: far off they are taken broader.
            float width = 0.075 + stride * level / REPEAT * 6.0;
            float fold = abs(field - 0.5) / width;
            float curtain = (0.80 * exp(-fold * fold * 1.6) + 0.20 * exp(-fold * 0.8)) * min(1.0, 0.075 / width * 1.5);
            if (curtain < 0.004) continue;
            float ray = texture(Noise, q * 2.4 + bend * 0.25 + vec2(time * 0.0034, -time * 0.0022)).b;
            ray = mix(ray, 0.45, smoothstep(0.008, 0.030, stride / REPEAT));
            ray *= ray * ray * ray;
            float rise = smoothstep(0.0, 0.055 + 1.2 * stride / STOREY, h) * exp(-h / (0.26 + 0.30 * ray)) * (1.0 - smoothstep(0.70, 1.0, h));
            vec2 where = texture(Noise, p * 0.40 + storey * vec2(0.17, 0.29) + vec2(time * 0.0004, 0.30)).rg;
            float gather = mix(0.12, 1.0, smoothstep(0.12, 0.60, where.r));
            sum += tint(family, h, where.g) * curtain * rise * gather * (0.55 + 1.60 * ray) * seen;
        }
    }
    return sum * GAIN;
}

// Not a post but a curtain of its own, too far to come any nearer: it wavers, and rays run up beside it. To one who
// stops it turns its broad side: it opens out and brightens.
vec3 bearings(vec3 dir) {
    vec3 sum = vec3(0.0);
    float turned = smoothstep(0.0, 1.0, Mist.y);
    for (int i = 0; i < 7; i++) {
        vec3 w = normalize(WAY[i]);
        float on = dot(dir, w);
        if (on < 0.2) continue;
        vec3 side = normalize(cross(w, abs(w.y) > 0.8 ? vec3(0.0, 0.0, 1.0) : vec3(0.0, 1.0, 0.0)));
        float x = dot(dir, side), y = dot(dir, cross(side, w));
        float n = float(i);
        x += (texture(Noise, vec2(y * 0.13 + n * 0.17, n * 0.31 + Eye.w * 0.002)).g - 0.5) * 0.10;
        float rays = texture(Noise, vec2(x * 0.9 + n * 0.2, y * 0.03 + Eye.w * 0.004 + n * 0.1)).b;
        float reach = (1.0 - smoothstep(0.10, 0.75, abs(y))) * smoothstep(0.2, 0.5, on);
        float core = x / (0.018 + 0.016 * turned);
        sum += HUE[i] * reach * (exp(-core * core) * (0.60 + 0.15 * turned) + exp(-abs(x) * (15.0 - 6.5 * turned)) * (0.35 + (0.50 + 0.30 * turned) * rays));
    }
    return sum;
}

// Bright folds run towards white, as light does, rather than clipping to a flat colour.
vec3 soften(vec3 glow) {
    return glow / (1.0 + 0.55 * max(glow.r, max(glow.g, glow.b)));
}

void main() {
    vec2 screen = texCoord * 2.0 - 1.0;
    vec4 far = Unproject * vec4(screen, 1.0, 1.0);
    vec3 dir = normalize(far.xyz / far.w);
    if (Mist.x > 0.5) {
        float depth = texelFetch(Depth, ivec2(gl_FragCoord.xy), 0).r;
        if (depth > 0.0) {
            // Something stands here: only the light between it and the eye lies over it.
            vec4 hit = Unproject * vec4(screen, Mist.x > 1.5 ? depth * 2.0 - 1.0 : depth, 1.0);
            fragColor = vec4(soften(curtains(dir, length(hit.xyz / hit.w))), 0.0);
            return;
        }
    }
    vec3 deep = mix(vec3(0.030, 0.022, 0.085), vec3(0.016, 0.030, 0.075), dir.y * 0.5 + 0.5);
    deep *= 1.0 - 0.6 * Mist.z;
    vec3 sea = deep + soften(curtains(dir, FAR) + bearings(dir) * (1.0 - smoothstep(0.0, 0.55, Mist.z)));
    // The night is a few shades of one colour: without this they show as bands.
    sea += (hash(gl_FragCoord.xy) - 0.5) / 255.0;
    // The picture for a shader pack: a pack sinks the dim end of what shines into black, so it is lifted beforehand.
    if (Mist.x < 0.5) sea = pow(max(sea, 0.0), vec3(0.62));
    fragColor = vec4(sea, 1.0);
}
