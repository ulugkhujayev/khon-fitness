#version 300 es
precision highp float;
layout(location=0) in vec3 point;
layout(location=1) in vec3 normal;
uniform mat4 camera;
uniform float side;
out vec2 uv;
out float top;
void main() {
    vec3 world = point;
    world.x *= side;
    gl_Position = camera*vec4(world,1.);
    uv = (point.xz + vec2(.590, 1.160)) / vec2(1.18, 2.320);
    top = max(0., normal.y);
}
