#version 330

// Vanilla's, with the wind of the one who looks added at its end (GlobalsMixin writes it, Breeze says what).
layout(std140) uniform Globals {
    ivec3 CameraBlockPos;
    vec3 CameraOffset;
    vec2 ScreenSize;
    float GlintAlpha;
    float GameTime;
    int MenuBlurRadius;
    int UseRgss;
    // Its heading (x, z), how hard it blows, how far it has run past the eye.
    vec4 Wind;
    // How far the eye has gone across it, and its clock in ticks.
    vec4 WindDrift;
};
