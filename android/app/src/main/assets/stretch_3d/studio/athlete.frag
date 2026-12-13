#version 300 es
precision highp float;

uniform sampler2D surface;
uniform sampler2D muscle;
in vec3 reflection;
in vec3 color;
in vec4 uv;
in float highlight;
out vec4 pixel;

vec3 tone(vec3 c) {
    vec3 linear = max(c-.002,vec3(0.));
    vec3 scaled = linear*1.14;
    vec3 film = (scaled*(1.51*scaled+.68))/(scaled*(1.30*scaled+.93)+.72);
    return pow(max(film,vec3(0.)),vec3(1./2.2));
}

void main() {
    vec3 dye = texture(surface,uv.xy).rgb;
    vec3 shaded = pow(dye,vec3(2.2))*color+reflection;
    float mask = texture(muscle,uv.zw).r;
    vec3 hot = vec3(1.09,.238,.021) + smoothstep(.54,.9,mask)*vec3(.58,.36,.055);
    float brightness = clamp(.45+.40*dot(color,vec3(.22,.68,.1)),.42,1.38);
    shaded = mix(shaded,brightness*hot+reflection,.74*highlight*smoothstep(.055,.92,mask));
    pixel = vec4(tone(shaded),1.);
}
