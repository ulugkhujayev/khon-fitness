#version 300 es
precision highp float;

layout(location=0) in vec3 start;
layout(location=1) in vec3 finish;
layout(location=2) in vec3 previous;
layout(location=3) in vec3 following;
layout(location=4) in vec3 normal0;
layout(location=5) in vec3 normal1;
layout(location=6) in vec3 change0;
layout(location=7) in vec3 change1;
layout(location=8) in vec2 albedoUV;
layout(location=9) in vec2 muscleUV;
layout(location=10) in vec4 pigment;
layout(location=11) in vec3 attachment;
layout(location=12) in vec3 attachmentNormal;
uniform mat4 skull;

uniform mat4 camera;
uniform mat4 model;
uniform float fraction;
uniform float expression;
uniform float side;

uniform vec3 eye;
uniform highp sampler2D visibility;
uniform int keyframe;
uniform int highlightMode;
out float highlight;
out vec3 reflection;
out vec3 color;
out vec4 uv;

vec3 tangent(vec3 a, vec3 b) {
    return (sign(a) + sign(b)) * min(abs(a+b)*.25, min(abs(a),abs(b)));
}

void main() {
    float t = fraction;
    vec3 delta = finish - start;
    vec3 m0 = tangent(start - previous, delta);
    vec3 m1 = tangent(delta, following - finish);
    vec3 point = start + delta*t*t*(3.0-2.0*t) + t*(1.0-t)*((1.0-t)*m0-t*m1);
    point += mix(change0, change1, t)*expression*smoothstep(.006,.096,point.y);
    vec3 world = (model * vec4(point,1.0)).xyz;
    vec3 normal = mat3(model)*mix(normal0, normal1, t);
    if (any(notEqual(attachment,vec3(0.)))) {
        world = (skull * vec4(attachment,1.)).xyz;
        normal = mat3(skull)*attachmentNormal;
    }
    world.x *= side;
    normal.x *= side;
    gl_Position = camera*vec4(world,1.0);
    vec3 n = normalize(normal);
    vec3 v = normalize(eye-world);
    float cycle = float(keyframe) + t;
    ivec2 texel = ivec2(gl_VertexID % 1024, keyframe/2 + 32*(gl_VertexID/1024));
    float lightMix = .5 * (float(keyframe % 2) + t);
    vec3 shadow = mix(texelFetch(visibility,texel,0).rgb,texelFetch(visibility,texel+ivec2(0,1),0).rgb,lightMix);
    float ambient = (1.0-.94*shadow.r)*(.31+.69*smoothstep(.0,.044,world.y));
    float direct = 1.0-.96*(side>0.0?shadow.g:shadow.b);
    vec3 light = normalize(vec3(-.60,.96,.76));
    float sunlight = dot(n,light);
    float diffuse = pow(max(0.,(sunlight+.18)/1.18),1.48);
    vec3 sky = mix(vec3(.137,.106,.099),vec3(.427,.478,.589),.5+.5*n.y);
    float bounce = max(0.,dot(n,vec3(.69,-.02,.71)));
    vec3 fill = vec3(.167,.195,.230)*bounce;
    vec3 softbox = vec3(1.65,1.53,1.44)*diffuse*direct;
    vec3 incident = (sky+fill)*ambient + softbox;
    float edge = 1.0-clamp(dot(v,n),0.,1.);
    float fresnel = edge * edge;
    float rim = max(0.,dot(n,vec3(.60,.39,-.70)));
    rim *= rim * (.042+.958*fresnel);
    reflection = ambient*rim*vec3(.09,.117,.148);
    float specular = pow(max(0.,dot(normalize(v+light),n)),27.);
    reflection += direct*vec3(.012,.011,.010)*specular;
    float back = max(0.,dot(n,normalize(vec3(-.62,.57,-.56))));
    vec3 edgeLight = vec3(.86,.906,.967) * back * back;
    incident += edgeLight * ambient * (0.21+.99*fresnel);
    reflection += edgeLight * ambient * (.008+.051*fresnel);
    color = pigment.rgb*incident;
    highlight = highlightMode==0 ? 0. : 1.;
    if (highlightMode==2) {
        float right=smoothstep(6.,24.,30.-abs(30.-cycle));
        highlight = muscleUV.x<.25 ? 1.-right : right;
    }
    uv = vec4(albedoUV, muscleUV);
}
