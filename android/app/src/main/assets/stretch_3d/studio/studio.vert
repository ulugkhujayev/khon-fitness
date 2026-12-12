#version 300 es
precision highp float;
uniform mat4 camera;
uniform vec3 eye;
out vec2 uv;
out vec3 ray;
void main() {
    uv = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
    gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
    vec4 samplePoint = inverse(camera) * gl_Position;
    ray = samplePoint.xyz / samplePoint.w - eye;
}
