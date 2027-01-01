#version 100
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
varying vec2 uv;
uniform sampler2D scene;
uniform sampler2D dayImage, duskImage, nightImage;
uniform sampler2D noiseMap;
uniform vec3 light;
uniform vec3 hearth;
uniform vec4 wind;

vec4 world(vec2 p) {
    // First pass records the top 66% of the view, bottom-up in GL.
    return texture2D(scene, vec2(p.x, 1. - p.y / .66));
}

vec3 scatter(vec2 p) {
    vec3 c = vec3(0.);
    if (light.x > .0001) c += texture2D(dayImage, p).rgb * light.x;
    if (light.y > .0001) c += texture2D(duskImage, p).rgb * light.y;
    if (light.z > .0001) {
        vec3 night = texture2D(nightImage, p).rgb;
        // world() already mirrors the lit windows. Match the softer, painted
        // streak beneath them without applying the exposure twice.
        if (p.x > .76 && p.x < .88) {
            float warm = smoothstep(.06,.34,night.r - night.b);
            night *= 1. + warm * (hearth.z - .5) * vec3(.72,.91,1.06);
        }
        c += night * light.z;
    }
    return c;
}

// Gradients of three travelling waves on a perspective lake plane, plus
// shorter capillary waves. Coherent normals keep the highlights in ribbons.
vec2 slopeAt(vec2 p, float depth) {
    float z = depth / (.46 + depth);
    vec2 q = vec2((p.x - .5) * (.90 - .53 * z), z);
    vec2 a = vec2(.39,1.), b = vec2(-.23,1.), d = vec2(.10,1.);
    float n = texture2D(noiseMap, q * vec2(2.1, 4.2) - wind.xz * vec2(3.,2.)).r - .5;
    vec2 slope = a * .31 * cos(dot(q, vec2(26., 94.)) - wind.w * 4. + 5. * n)
               + b * .21 * cos(dot(q, vec2(-43., 163.)) - wind.w * 6. + 7. * n)
               + d * .13 * cos(dot(q, vec2(39., 286.)) - wind.w * 8. - 4. * n);
    float cap = texture2D(noiseMap, q * vec2(.45, 2.25) - wind.yz * vec2(4.,3.)).g - .5;
    return slope + vec2(.26 * n, .64 * cap + .40 * n);
}

void main() {
    vec2 p = uv;
    float shore = .645 + .008 * smoothstep(.59, .622, p.x);
    if (p.y <= shore) {
        gl_FragColor = vec4(world(p).rgb,1.);
        return;
    }
    float depth = (p.y - shore) * 2.80;
    float weight = smoothstep(0., .096, depth);
    vec2 normal = slopeAt(p,depth) * weight;
    // A distant summit and a pine at the shore have different mirror axes.
    // Composite their reflected rays using the foreground coverage channel,
    // rather than bending the entire reflected horizon near the peninsula.
    vec2 bend = normal * vec2(.0055,.007 + .014 * depth);
    vec2 ray = vec2(p.x, 1.126 - p.y) + bend;
    vec3 environment = world(ray).rgb;
    float peninsula = 0.;
    if (p.x > .625) {
        vec4 nearRay = world(vec2(p.x, 1.273 - p.y) + bend);
        peninsula = nearRay.a;
        environment = mix(environment, nearRay.rgb, peninsula);
    }
    // Grazing angles retain more specular reflection, nearby water absorbs red.
    float glancing = pow(1. - clamp(depth,0.,1.), 3.);
    vec3 absorption = mix(vec3(.60,.71,.79),vec3(.85,.90,.94),glancing);
    vec3 mirror = environment * absorption;
    vec3 body = scatter(p + bend * vec2(.45,.28));
    float reflection = mix(.68, .74, peninsula) * smoothstep(.645,.706,p.y);
    reflection *= 1. - .35 * smoothstep(.872,1.,p.y);
    vec3 col = mix(body, mirror, weight * reflection);
    // Narrow broken glints follow the actual windows rather than a fixed sprite.
    float amber = smoothstep(.13,.46,mirror.r - mirror.b) * peninsula;
    col += mirror * (.10 + .25 * abs(normal.y)) * amber * weight;
    col *= 1. + .052 * normal.y;
    gl_FragColor = vec4(col,1.);
}
