#version 330

// The Visionary's lens (client/render/MindLens). The whole frame, redrawn for one player, every knob live.
// Focus stays in colour with an oily iridescence; outside it the world greys. Rings breathe out of the
// focus at the heart's rate; a displaced echo of the frame lies over it; the edges darken; the view can
// curl towards the focus like a spiral.

uniform sampler2D InSampler;

in vec2 texCoord;

layout(std140) uniform MindLensConfig {
    vec4 Focus;   // xy focus (uv), z radius (share of height), w grey outside
    vec4 Pulse;   // x seconds, y heart Hz, z ripple, w vignette
    vec4 Echo;    // xy echo offset (uv), z echo alpha, w iridescence
    vec4 Tint;    // rgb tint, w spiral (radians of twist at a band's crest)
};

out vec4 fragColor;

const vec3 Luma = vec3(0.3, 0.59, 0.11);

vec3 hue(float h) {
    return clamp(abs(mod(h * 6.0 + vec3(0.0, 4.0, 2.0), 6.0) - 3.0) - 1.0, 0.0, 1.0);
}

void main() {
    vec2 size = vec2(textureSize(InSampler, 0));
    float aspect = size.x / size.y;
    vec2 d = texCoord - Focus.xy;
    d.x *= aspect;
    float r = length(d);

    // Spiral: bands of the view turned round the focus, one way and the other, drifting in towards it.
    // A twist that only grew with distance would turn the whole frame like a tilted camera.
    vec2 uv = texCoord;
    if (Tint.w > 0.0) {
        float a = Tint.w * sin(r * 14.0 + Pulse.x * 1.5) * smoothstep(0.0, 0.3, r);
        vec2 q = vec2(d.x * cos(a) - d.y * sin(a), d.x * sin(a) + d.y * cos(a));
        q.x /= aspect;
        uv = Focus.xy + q;
    }

    // Breathing rings: a heartbeat is two knocks, so the phase runs twice per beat.
    float beat = fract(Pulse.x * Pulse.y);
    float knock = exp(-beat * 9.0) + 0.6 * exp(-max(beat - 0.18, 0.0) * 9.0) * step(0.18, beat);
    float ring = sin((r - Pulse.x * 0.25) * 60.0) * 0.5 + 0.5;
    float wobble = Pulse.z * knock * ring * 0.004 / (0.15 + r);
    uv += normalize(d + 1e-5) * wobble;

    vec3 color = texture(InSampler, uv).rgb;
    if (Echo.z > 0.0) color = mix(color, texture(InSampler, uv + Echo.xy).rgb, Echo.z);

    // Inside the focus: an oil-film shimmer; outside: grey, with a soft edge.
    // No focus at all (radius 0) is all periphery: smoothstep with equal edges is undefined.
    float inside = Focus.z > 0.0 ? 1.0 - smoothstep(Focus.z * 0.8, Focus.z * 1.25, r) : 0.0;
    vec3 film = hue(r * 3.0 - Pulse.x * 0.2 + dot(color, Luma));
    vec3 focus = mix(color, color * (0.7 + 0.6 * film), Echo.w * 0.35);
    vec3 grey = vec3(dot(color, Luma)) * vec3(0.92, 0.95, 1.0);
    color = mix(mix(color, grey, Focus.w), focus, inside);

    color *= Tint.rgb;
    float vignette = smoothstep(0.35, 0.95, length((texCoord - 0.5) * vec2(aspect, 1.0)));
    color *= 1.0 - Pulse.w * vignette * (0.75 + 0.25 * knock);

    fragColor = vec4(color, 1.0);
}
