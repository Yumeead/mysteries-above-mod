#version 330

// The vessels at the edges of the sight (Dread): they grow, sway like weed in slow water, and with every beat of the heart
// a swell of blood runs along them from the root to the tip. The texture is a map of them (tools/hud/dread.py), and the
// vertex colour is no colour: red, how far they have grown; green, where the swell is; blue, the moment of the sway, which
// comes round to where it began; alpha, how strongly all of it shows.

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
};

uniform sampler2D Sampler0;

in vec2 texCoord0;
in vec4 vertexColor;

out vec4 fragColor;

const vec2 GRID = vec2(160.0, 90.0);
const float REACH = 16.0;
const float WIDEST = 6.0;
const float TAU = 6.2831853;

void main() {
    vec2 at = texCoord0 * GRID;
    float turn = vertexColor.b * TAU;

    // Rooted at the edge, the freer the further from it.
    vec2 inside = min(at, GRID - at);
    float loose = smoothstep(1.0, 20.0, min(inside.x, inside.y));
    vec2 sway = vec2(
        sin(at.y * 0.17 + at.x * 0.04 + turn) + 0.45 * sin(at.y * 0.33 - at.x * 0.06 - 2.0 * turn),
        sin(at.x * 0.15 - at.y * 0.05 + turn + 1.7) + 0.45 * sin(at.x * 0.29 + at.y * 0.07 - 2.0 * turn)
    );
    vec4 vessel = texture(Sampler0, texCoord0 + sway * loose * 0.9 / GRID);

    float since = vertexColor.r - vessel.r;
    float shown = smoothstep(-0.01, 0.05, since) * vertexColor.a;
    if (vessel.g <= 0.0 || shown <= 0.0) {
        discard;
    }

    float away = (vessel.r - (vertexColor.g * 1.8 - 0.2)) * 6.0;
    float swell = exp(-away * away);
    // The growing end is thin, whatever it will be later.
    float radius = vessel.b * WIDEST * min(1.0, 0.25 + since * 7.0) * (1.0 + 0.38 * swell);
    float off = (1.0 - vessel.g) * REACH;
    float root = vessel.a;

    float line = clamp(radius + 0.5 - off, 0.0, min(1.0, radius * 1.6)) * (0.56 + 0.44 * root);
    float light = clamp(1.0 - off / (radius + 0.3), 0.0, 1.0) * root;
    float seep = clamp(1.0 - off / (radius * 3.0 + 3.0), 0.0, 1.0);
    seep *= seep * (0.34 + 0.08 * swell) * root;

    float alpha = max(line * 0.92, seep);
    float core = line / max(alpha, 0.001);
    vec3 blood = vec3(0.24, 0.012, 0.03) + core * (vec3(0.2, 0.022, 0.022) + light * vec3(0.11, 0.045, 0.04) + swell * vec3(0.17, 0.018, 0.018));
    fragColor = vec4(blood, alpha * shown) * ColorModulator;
}
