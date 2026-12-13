#version 300 es
precision highp float;
in vec2 uv;
in vec3 ray;
uniform vec3 eye;
out vec4 pixel;

void main() {
    vec2 delta = (uv - vec2(.28,.54)) * vec2(.86,1.06);
    float wash = exp(-2.95*dot(delta,delta));
    vec3 wall = mix(vec3(.034,.034,.038),vec3(.176,.176,.184),wash);
    float gobo = uv.x - uv.y*.53;
    float window = (1. - smoothstep(-.32,.025,gobo)) + .23*exp(-pow(abs(gobo-.194)*10.,2.));
    wall += vec3(1.,.97,.926)*window*0.082;
    vec3 dir = normalize(ray);
    float dist = (eye.y + .013) / max(-dir.y,.0001);
    vec2 floorXZ = eye.xz + dir.xz * dist;
    float radius = length(floorXZ);
    vec2 edge = abs(floorXZ) - vec2(.546,1.116);
    float offset = length(max(edge,0.)) + min(max(edge.x,edge.y),0.) - .042;
    float contact = exp(-31.*max(0.,offset));
    vec3 floorColor = vec3(.206,.206,.213) + .026*wash - .053*floorXZ.x + .043*window;
    floorColor *= 1. - .42*contact - .118*exp(-radius*radius*.54);
    float coverage = (1. - smoothstep(.9,4.6,radius)) * smoothstep(.0,.023,eye.y) * smoothstep(.0,.012,-dir.y);
    pixel = vec4(mix(wall,floorColor,coverage),1.0);
}
