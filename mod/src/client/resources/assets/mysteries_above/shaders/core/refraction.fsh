#version 330

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

// Bent air: the frame behind the disc, read a little off from where this pixel stands.
//
// A lens swells the scene from its centre, as a drop of water does, with a hairline of light at its
// edge; a wave pushes the scene outwards in a ring that runs from the centre to the edge. Where the
// disc thins out it lets the real frame through, so it has no edge of its own. A haze wavers all over, with pale
// veins wandering through it; its clock is a loop, so every speed below is a whole number of turns.

// The frame's colour, copied after the solid entities were drawn.
uniform sampler2D Sampler0;

in vec4 vertexColor;
in vec2 local;
in vec2 shape;
in vec3 position;

out vec4 fragColor;

// How much a lens magnifies at its heart: it reads the scene this much of its radius nearer its centre.
const float SWELL = 0.45;
// How far a wave pushes the scene outwards, as a share of the disc's radius, and how thick its ring is.
const float PUSH = 0.07;
const float WAVE_WIDTH = 0.16;
// How bright the rim catches the light.
const float RIM = 0.55;
// How far a haze throws the scene about, how many cells its veins are drawn in, and how bright they are.
const float WAVER = 0.055;
const vec2 CELLS = vec2(24.0, 13.0);
const float VEIN = 0.62;
// Right at the eye a disc would fill the view: it is gone nearer than this.
const float NEAR_START = 0.5;
const float NEAR_END = 1.5;

// The mouth of a door: how far the bending reaches from its edge, and how hard it drags the scene in, in blocks.
const float REACH = 0.25;
const float DRAG = 0.085;
const float ARCH_HALF = 0.5;
const float ARCH_SPRING = 1.5;
const float HOLE = 3.0 / 16.0;

// The scene round an opening is drawn into it: here [local] is in blocks on the opening's own plane. An arch (3) or a
// round hole (4). The way out from the edge is turned into pixels by the plane's own slope on the screen.
void mouth() {
    vec2 q = shape.x < 3.5 ? vec2(local.x, max(local.y - ARCH_SPRING, 0.0)) : local;
    float edge = length(q) - (shape.x < 3.5 ? ARCH_HALF : HOLE);
    float reach = shape.x < 3.5 ? REACH : REACH * 0.6;
    // The round is cut along the pixels: its own corners belong to the wall, and the air bends over them too.
    bool within = shape.x < 3.5 ? edge <= 0.0 : length(floor(local * 16.0) + 0.5) < 3.0;
    if (within || edge >= reach || (shape.x < 3.5 && local.y < 0.0)) discard;
    edge = max(edge, 0.0);
    vec2 out_ = normalize(q);
    float t = shape.y * 6.2831853;
    float k = edge / reach;
    float pull = (1.0 - k) * (1.0 - k);
    // Folds of air running in towards the edge, never quite round: broken up along it.
    float along = atan(q.y, q.x) * 3.0 + local.y * 2.0;
    float fold = sin(k * 9.0 + t * 4.0 + 0.8 * sin(along + t));
    vec2 shift = out_ * DRAG * (reach / REACH) * pull * (1.0 + 0.35 * fold);
    mat2 slope = mat2(dFdx(local), dFdy(local));
    vec2 offset = abs(determinant(slope)) > 1e-12 ? inverse(slope) * shift : vec2(0.0);
    float strength = vertexColor.a * smoothstep(0.12, 0.45, length(position));
    ivec2 size = textureSize(Sampler0, 0);
    ivec2 at = clamp(ivec2(gl_FragCoord.xy + offset * strength), ivec2(0), size - 1);
    vec3 scene = texelFetch(Sampler0, at, 0).rgb;
    // On an even wall or an open sky the bending itself cannot be seen: the folds catch a little light.
    float catches = pow(0.5 + 0.5 * fold, 6.0) * pull * 0.34;
    fragColor = vec4(mix(scene, vertexColor.rgb, catches), smoothstep(1.0, 0.7, k) * strength) * ColorModulator;
}

// A sickle of air cutting towards +y: the edge is an arc, and behind it the scene is dragged back, less and less.
void blade() {
    vec2 centre = vec2(0.0, -0.75);
    vec2 q = local - centre;
    float r = length(q);
    float horn = 1.0 - smoothstep(0.35, 1.0, abs(local.x));
    float behind = 1.55 - r;
    float deep = 0.62 * horn + 0.02;
    if (behind < 0.0 || behind > deep || horn <= 0.0) discard;
    float k = behind / deep;
    float t = shape.y * 6.2831853;
    float fold = sin(k * 11.0 - t * 5.0 + 1.4 * sin(local.x * 6.0 + t));
    vec2 shift = -q / r * 0.17 * horn * (1.0 - k) * (1.0 + 0.4 * fold);
    mat2 slope = mat2(dFdx(local), dFdy(local));
    vec2 offset = abs(determinant(slope)) > 1e-12 ? inverse(slope) * shift : vec2(0.0);
    float strength = vertexColor.a * smoothstep(NEAR_START, NEAR_END, length(position));
    ivec2 size = textureSize(Sampler0, 0);
    ivec2 at = clamp(ivec2(gl_FragCoord.xy + offset * strength), ivec2(0), size - 1);
    vec3 scene = texelFetch(Sampler0, at, 0).rgb;
    // The edge itself is pressed so hard that it shines; the folds behind it catch a little.
    float edge = smoothstep(0.09, 0.0, behind) * horn;
    float catches = pow(0.5 + 0.5 * fold, 5.0) * (1.0 - k) * 0.3 * horn;
    fragColor = vec4(mix(scene, vertexColor.rgb, clamp(edge * 0.85 + catches, 0.0, 1.0)), smoothstep(1.0, 0.55, k) * strength) * ColorModulator;
}

// A wall of air running outwards in a ring: [local.x] is the angle round it, so that it closes, and [local.y] how high up it is.
// Its crest is ragged and pressed hard; under it the scene is dragged down, less and less, and it has no foot.
void gust() {
    float t = shape.y * 6.2831853;
    float x = local.x;
    float crest = 0.82 + 0.07 * sin(x * 3.0 + t) + 0.05 * sin(x * 8.0 - t * 2.0) + 0.03 * sin(x * 19.0 + t * 3.0);
    float behind = crest - local.y;
    if (behind < 0.0) discard;
    float k = behind / crest;
    float fold = sin(k * 12.0 - t * 4.0 + 1.6 * sin(x * 6.0 + t) + 0.7 * sin(x * 13.0 - t));
    vec2 shift = vec2(0.012 * fold, -0.16 * (1.0 + 0.4 * fold)) * (1.0 - k);
    mat2 slope = mat2(dFdx(local), dFdy(local));
    vec2 offset = abs(determinant(slope)) > 1e-12 ? inverse(slope) * shift : vec2(0.0);
    float strength = vertexColor.a * smoothstep(NEAR_START, NEAR_END, length(position));
    ivec2 size = textureSize(Sampler0, 0);
    ivec2 at = clamp(ivec2(gl_FragCoord.xy + clamp(offset, -40.0, 40.0) * strength), ivec2(0), size - 1);
    vec3 scene = texelFetch(Sampler0, at, 0).rgb;
    // The light it catches is broken all along it: a whole line would be a hoop.
    float broken = 0.35 + 0.65 * smoothstep(-0.3, 0.7, sin(x * 7.0 + t * 2.0) + 0.6 * sin(x * 17.0 - t));
    float edge = smoothstep(0.07, 0.0, behind) * broken;
    float catches = pow(0.5 + 0.5 * fold, 5.0) * (1.0 - k) * 0.42 * broken;
    fragColor = vec4(mix(scene, vertexColor.rgb, clamp(edge * 0.6 + catches, 0.0, 1.0)), smoothstep(1.0, 0.45, k) * strength) * ColorModulator;
}

// One side of a flying blade: [local.x] runs from horn to horn, [local.y] from the cutting edge back. The scene is dragged
// after it, strands of pressed air run back over it on the pixel grid, and behind it is torn, each strand at a length of its own.
const vec2 GRAIN = vec2(17.0, 14.0);

float dice(float n) { return fract(sin(n * 91.345) * 47453.5453); }

void slash() {
    float t = shape.y;
    vec2 cell = floor(local * GRAIN);
    float k = (cell.y + 0.5) / GRAIN.y;
    float horn = 1.0 - local.x * local.x;
    float strand = dice(cell.x + 3.0);
    float torn = 0.42 + 0.58 * dice(cell.x + 40.0);
    if (k > torn) discard;
    float worn = k / torn;
    mat2 slope = mat2(dFdx(local), dFdy(local));
    vec2 offset = abs(determinant(slope)) > 1e-12 ? inverse(slope) * vec2(0.0, -0.30 * (1.0 - k)) : vec2(0.0);
    float strength = vertexColor.a * smoothstep(NEAR_START, NEAR_END, length(position));
    ivec2 size = textureSize(Sampler0, 0);
    ivec2 at = clamp(ivec2(gl_FragCoord.xy + clamp(offset, -36.0, 36.0) * strength), ivec2(0), size - 1);
    vec3 scene = texelFetch(Sampler0, at, 0).rgb;
    // Dashes of light run back along the strands; the nearer the edge, the denser the air.
    float dash = step(0.45, fract(strand * 5.0 + k * (0.8 + strand) - t * 4.0)) * step(0.3, strand);
    float dense = (1.0 - worn) * (1.0 - worn);
    vec3 deep = vertexColor.rgb * vec3(0.46, 0.68, 0.74);
    vec3 color = mix(scene, deep, 0.16 + 0.30 * dense);
    color = mix(color, vertexColor.rgb, clamp(0.62 * dense + 0.42 * dash * (1.0 - worn), 0.0, 1.0));
    fragColor = vec4(color, (1.0 - 0.75 * worn) * smoothstep(0.0, 0.22, horn) * strength) * ColorModulator;
}

void main() {
    if (shape.x > 6.5) {
        slash();
        return;
    }
    if (shape.x > 5.5) {
        gust();
        return;
    }
    if (shape.x > 4.5) {
        blade();
        return;
    }
    if (shape.x > 2.5) {
        mouth();
        return;
    }
    float r = length(local);
    if (r >= 1.0) discard;

    // Pixels across one unit of the disc: the disc's radius on screen.
    vec2 step = fwidth(local);
    float pixels = 1.0 / max(max(step.x, step.y), 1e-5);
    vec2 dir = r > 1e-4 ? local / r : vec2(0.0);

    vec2 offset;
    float rim = 0.0;
    float body;
    float veins = 0.0;
    if (shape.x < 0.5) {
        // The scene is read nearer the centre the nearer the centre this pixel is: it swells.
        offset = -local * SWELL * (1.0 - r * r) * pixels;
        rim = smoothstep(0.80, 0.93, r) * (1.0 - smoothstep(0.93, 1.0, r));
        body = 1.0 - smoothstep(0.86, 1.0, r);
    } else if (shape.x > 1.5) {
        // Ripples climbing through the patch, broken up as they go: no crossing lines, or they read as letters.
        float t = shape.y * 6.2831853;
        vec2 p = (floor(local * CELLS) + 0.5) / CELLS;
        float ripple = p.y * 9.0 - t * 4.0 + 1.6 * sin(p.x * 3.4 + t * 2.0) + 0.9 * sin(p.x * 7.0 - p.y * 2.0 - t * 3.0);
        float broken = 0.5 + 0.5 * sin(p.x * 6.0 + p.y * 3.0 + t * 3.0);
        offset = vec2(sin(ripple), cos(ripple) * 0.5) * WAVER * pixels;
        // It lies in tongues that lap outwards and draw back, thickest in the middle, with no outline anywhere.
        float angle = atan(p.y, p.x);
        float lap = 0.16 * sin(angle * 3.0 + t * 2.0) + 0.10 * sin(angle * 5.0 - t * 3.0);
        float gather = 0.55 + 0.45 * sin(p.x * 4.0 - t * 2.0 + 1.3 * sin(p.y * 3.0 + t));
        body = (1.0 - smoothstep(0.10, 0.96, length(p) + lap)) * (0.45 + 0.55 * gather);
        body *= 1.0 - smoothstep(0.85, 1.0, r);
        veins = pow(0.5 + 0.5 * sin(ripple), 5.0) * (0.15 + 0.85 * broken) * VEIN;
    } else {
        // A ring of air thrown outwards: the scene is pushed out across it, and its crest catches light.
        float d = (r - shape.y) / WAVE_WIDTH;
        float band = exp(-d * d);
        offset = -dir * band * PUSH * pixels;
        rim = exp(-d * d * 6.0) * 0.3;
        body = band * (1.0 - smoothstep(0.9, 1.0, r));
    }

    float near = smoothstep(NEAR_START, NEAR_END, length(position));
    float strength = vertexColor.a * near;
    ivec2 size = textureSize(Sampler0, 0);
    ivec2 at = clamp(ivec2(gl_FragCoord.xy + offset * strength), ivec2(0), size - 1);
    vec3 scene = texelFetch(Sampler0, at, 0).rgb;
    vec3 color = mix(scene + vertexColor.rgb * rim * RIM, vertexColor.rgb, veins);
    fragColor = vec4(color, body * strength) * ColorModulator;
}
