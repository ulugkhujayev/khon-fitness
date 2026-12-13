#version 300 es
precision highp float;

uniform sampler2D shade;
uniform vec2 tile;
uniform float side;
in vec2 uv;
in float top;
out vec4 pixel;

float shadow(float key) {
    vec2 first = vec2(mod(key,8.), floor(key/8.));
    vec3 cover = texture(shade,(first+clamp(uv,.005,.995))/vec2(8.,4.)).rgb;
    float keyShadow = side>0.0?cover.g:cover.b;
    return 1. - (1. - cover.r*.58) * (1. - keyShadow*.30);
}

void main() {
    float frame = floor(tile.x*.5);
    float occlusion = mix(shadow(frame),shadow(frame+1.),(tile.x+tile.y)*.5-frame);
    vec2 edge = min(uv,1.-uv)*vec2(1.18,2.320);
    float border = min(edge.x,edge.y);
    float edgeRoll = 1.0 - smoothstep(.0,.009,border);
    float stripe = 1.0 - smoothstep(.0004,.0015,abs(border-.018));
    float ribs = .008 * sin(uv.y*2560.) * (1.-smoothstep(.0003,.0025,fwidth(uv.y)));
    vec3 mat = mix(vec3(.106,.106,.114),vec3(.265,.265,.276),.51+.39*side*(1.-2.*uv.x));
    mat += ribs + vec3(.36,.20,.02)*stripe - .031*edgeRoll;
    mat *= (.54+.46*top)*(1.-occlusion);
    pixel = vec4(mat,1.);
}
