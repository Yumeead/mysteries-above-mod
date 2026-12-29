#version 330

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:globals.glsl>
#moj_import <minecraft:chunksection.glsl>
#moj_import <minecraft:projection.glsl>
#moj_import <minecraft:sample_lightmap.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV2;

uniform sampler2D Sampler2;

out float sphericalVertexDistance;
out float cylindricalVertexDistance;
out vec4 vertexColor;
out vec2 texCoord0;

// Vanilla's, but for this: what grows is marked in the alpha of its corners (Swaying), and gives way to the wind.
// A mark below 255 is how high above its root a corner is, a quarter of a block each; the last of them is a leaf of a tree.
const int LEAF = 9;

vec3 sway(vec3 at, int mark) {
    float along = dot(at.xz, Wind.xy) - Wind.w;
    float across = dot(at.xz, vec2(-Wind.y, Wind.x)) + WindDrift.x;
    float clock = WindDrift.y;
    // The gusts run over the field as fronts, never straight and never two alike.
    float front = 0.5 + 0.5 * sin(along * 0.40 + 1.4 * sin(across * 0.13) + 0.7 * sin(across * 0.31 + along * 0.12));
    front = front * front * (3.0 - 2.0 * front);
    float shiver = sin(along * 2.1 + across * 1.7 + clock * 0.75);
    if (mark == LEAF) {
        float push = Wind.z * (0.06 + 0.20 * front + 0.035 * shiver);
        return vec3(Wind.x * push, -0.25 * push + 0.012 * Wind.z * sin(across * 2.7 - clock * 0.6), Wind.y * push);
    }
    float high = float(mark) * 0.25;
    float lean = Wind.z * (0.20 + 0.52 * front + 0.05 * shiver * (0.4 + front));
    return vec3(Wind.x * lean * high, -0.45 * lean * lean * high, Wind.y * lean * high);
}

void main() {
    vec3 pos = Position + (ChunkPosition - CameraBlockPos) + CameraOffset;
    vec4 color = Color;
    int mark = 255 - int(Color.a * 255.0 + 0.5);
    if (mark > 0 && mark <= LEAF) {
        color.a = 1.0;
        if (Wind.z > 0.0) pos += sway(pos, mark);
    }
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);

    sphericalVertexDistance = fog_spherical_distance(pos);
    cylindricalVertexDistance = fog_cylindrical_distance(pos);
    vertexColor = color * sample_lightmap(Sampler2, UV2);
    texCoord0 = UV0;
}
