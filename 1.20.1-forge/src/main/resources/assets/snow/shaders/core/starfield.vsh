#version 150

in vec3 Position;
in vec2 UV0;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 UpDir;

out vec2 texCoord0;
out vec4 vertexColor;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    texCoord0 = UV0;

    // Star horizon extinction identical to AtmosphereSky.starHorizonExtinction:
    // smoothstep(0.02, 0.30, sin(elevation)) applied to the additive color (not alpha)
    // so the Milky Way fades smoothly into the horizon haze without a hard cutoff line.
    float up = dot(normalize(Position), UpDir);
    float extinction = smoothstep(0.02, 0.30, up);
    vertexColor = vec4(extinction, extinction, extinction, 1.0);
}
