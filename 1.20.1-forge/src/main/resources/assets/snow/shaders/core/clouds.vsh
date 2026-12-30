#version 150

in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform float DomeRadius;

out vec3 rayDir;

void main() {
    // Position is a camera-centered unit direction in world-aligned axes (x east, y up,
    // z south) on the cloud dome. Scale it to the dome radius here so the same static VBO
    // works at any render distance; ModelViewMat carries the camera rotation.
    gl_Position = ProjMat * ModelViewMat * vec4(Position * DomeRadius, 1.0);
    rayDir = Position;
}
