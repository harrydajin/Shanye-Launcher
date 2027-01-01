#version 100
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
varying vec2 uv;
uniform sampler2D dayImage, duskImage, nightImage;
uniform sampler2D bareDay, bareDusk, bareNight;
uniform sampler2D noiseMap;
uniform vec3 light;
uniform vec3 hearth; // local flame, lateral drift, diffuse warmth
uniform vec4 wind;
uniform float birdAlpha;
uniform float glint;

// The landscape plates contain no cirrus, valley mist, foreground pines or stars.
// Matching exposure pairs supply the detail for the independently moving layers.
vec3 ground(vec2 p) {
    vec3 c = vec3(0.);
    if (light.x > .0001) c += texture2D(bareDay, p).rgb * light.x;
    if (light.y > .0001) c += texture2D(bareDusk, p).rgb * light.y;
    if (light.z > .0001) c += texture2D(bareNight, p).rgb * light.z;
    return c;
}

vec3 foreground(vec2 p) {
    vec3 c = vec3(0.);
    if (light.x > .0001) c += texture2D(dayImage, p).rgb * light.x;
    if (light.y > .0001) c += texture2D(duskImage, p).rgb * light.y;
    if (light.z > .0001) c += texture2D(nightImage, p).rgb * light.z;
    return c;
}

float skyMask(vec2 p) {
    float ridge = .361 - .122 * smoothstep(.13, .49, p.x)
                      - .099 * smoothstep(.485, .65, p.x)
                      + .042 * smoothstep(.66, .74, p.x);
    return 1. - smoothstep(ridge - .048, ridge, p.y);
}

// Sample independent random values at texel centres. A star occupies only a
// few pixels. No night photograph or difference mask enters the sky layer.
vec3 starlight(vec2 p, vec3 c, float mask) {
    if (light.z < .001) return c;
    vec2 cell = p * vec2(152., 85.5);
    vec2 id = (floor(cell) + .5) / 256.;
    float magnitude = texture2D(noiseMap, id).g;
    if (magnitude < .835) return c;
    float strength = (magnitude - .835) / .165;
    vec2 offset = vec2(texture2D(noiseMap, id + vec2(0., .25)).g,
                       texture2D(noiseMap, id + vec2(0., .50)).g);
    vec2 delta = (fract(cell) - (.13 + .74 * offset)) * 11.;
    float r2 = dot(delta,delta);
    float radius = .51 + .37 * strength * strength;
    float core = exp(-r2 / (radius * radius));
    float shimmer = sin(offset.x * 31. + wind.w * 5.) * sin(offset.y * 43. + wind.w * 2.);
    float power = (.145 + .54 * strength * strength) * (1. + .23 * shimmer);
    vec3 tint = mix(vec3(.66, .81, 1.), vec3(1., .93, .82), offset.y * offset.y);
    return c + tint * core * power * mask * light.z;
}

// Two overlapping parcels travel in the same direction. The outgoing parcel
// fades to zero before it wraps, so there is no visible reset or reversal.
float cirrus(vec2 p, float phase) {
    vec2 q = p + vec2(.25, .021) * (.5 - phase);
    float edge = smoothstep(0., .042, q.x) * (1. - smoothstep(.955, 1., q.x));
    float value = texture2D(duskImage,q).r - texture2D(bareDusk,q).r;
    return max(0., value - .006) * edge * skyMask(q);
}

vec3 clouds(vec2 p, vec3 c, float mask) {
    vec2 q = vec2(p.x, p.y + .38 * p.x);
    // Wind shear carries the leading edge faster. A second noise volume
    // deforms independently so the body and the edge do not travel in lockstep.
    float low = texture2D(noiseMap, q * vec2(.87, 1.92) - wind.xy * vec2(3., 2.)).r;
    float high = texture2D(noiseMap, q * vec2(2.4, 3.3) - wind.zy * vec2(5., 4.)).r;
    float billow = texture2D(noiseMap, p * vec2(1.22, 1.13) - wind.zx * vec2(2., 1.)).r;
    // Only day and dusk have sunlit high cirrus. At night the moving
    // vapour below is the sole cloud layer, revealing the stars as it passes.
    float streak = 0.;
    if (light.z < .9999) {
        float t = fract(wind.x * 15.);
        vec2 displaced = p + vec2(.022 * (billow - .5), .030 * (low - .5) + .006 * (high - .5));
        streak = mix(cirrus(displaced, fract(t + .5)), cirrus(displaced, t),
                     .5 - .5 * cos(6.283185 * t));
    }
    float wisps = smoothstep(.42, .81, low * .55 + high * .19 + billow * .26);
    vec3 sun = vec3(.93, .84, .69) * light.x + vec3(1., .46, .27) * light.y;
    vec3 vapor = vec3(.97,.98,1.) * light.x + vec3(1.,.61,.49) * light.y
               + vec3(.23,.36,.56) * light.z;
    return mix(c, vapor, mask * wisps * (.31 - .195 * light.z)) + mask * sun * streak * .92;
}

float bank(vec2 p, vec2 center, vec2 radius, float slope) {
    vec2 d = p - center;
    d.y += slope * d.x;
    d /= radius;
    return max(0., 1. - dot(d,d));
}

vec3 valleyFog(vec2 p, vec3 terrain) {
    vec2 q = vec2(p.x, p.y + .19 * p.x);
    float n = texture2D(noiseMap, q * vec2(1.95, 2.3) - wind.zy * vec2(3.,1.)).r;
    float detail = texture2D(noiseMap, q * vec2(6.1, 5.4) - wind.zy * vec2(8.,3.)).r;
    p.y += (n - .5) * .027 + (detail - .5) * .012;
    p.x += .018 * sin(wind.w + 16. * p.x);
    float depth = bank(p, vec2(.298,.512), vec2(.086,.028), .18)
                + bank(p, vec2(.449,.515), vec2(.069,.019), .22)
                + bank(p, vec2(.534,.489), vec2(.085,.020), .18)
                + bank(p, vec2(.632,.525), vec2(.094,.034), .29)
                + bank(p, vec2(.737,.455), vec2(.099,.022), .24)
                + bank(p, vec2(.842,.433), vec2(.063,.024), .15)
                + bank(p, vec2(.158,.584), vec2(.107,.021), .032) * .48;
    float opacity = smoothstep(.18, .8, n * .70 + detail * .30);
    vec3 mist = light.x * vec3(.82,.9,1.) + light.y * vec3(.89,.52,.56)
              + light.z * vec3(.36,.55,.79);
    return mix(terrain, mist, smoothstep(.0, 1.18, depth) * (.055 + .68 * opacity));
}

// The trunks are anchored to the peninsula. Sway increases quadratically
// toward each crown. Gusts propagate across the stand with delayed branch tips.
vec3 pines(vec2 p, vec3 behind, inout float nearby) {
    float base = .628;
    float scale = smoothstep(.68, .74, p.x);
    float h = clamp((base - p.y) / mix(.126,.25,scale), 0., 1.);
    float x = p.x;
    float axis = x < .691 ? .669 : x < .742 ? .718 : x < .782 ? .769 :
                 x < .818 ? .793 : x < .896 ? .868 : x < .940 ? .914 :
                 x < .974 ? .959 : .986;
    float sway = wind.w * 4. - axis * 24. + h * .55;
    float gust = sin(sway) + .44 * sin(wind.w * 7. - axis * 41. + h * 1.2);
    float twig = sin(wind.w * 11. + 207. * p.y + axis * 37.);
    vec2 drift = vec2(.00265 * gust * h * h + .00036 * h * twig,
                      (x - axis) * .049 * h * gust + .00052 * h * twig);
    // Fit the two sloped eaves and the roof ridge. Stop movement under
    // the roof without punching any hole in the tree layer.
    float roofY = max(.542 + .10 * (x - .814), max(.542 + 2.62 * (.814 - x),
                                                  .545 + 2.98 * (x - .842)));
    float roof = smoothstep(roofY - .009, roofY - .002, p.y);
    vec2 q = p - drift * (1. - roof);
    vec3 key = texture2D(dayImage, q).rgb;
    float matte = 1. - smoothstep(.006, .072, key.b - key.g);
    matte = max(matte, 1. - smoothstep(.16, .31, key.b));
    matte *= smoothstep(.64, .665, q.x) * smoothstep(.366,.385,q.y);
    matte = max(matte, roof);
    nearby = max(matte, smoothstep(.606,.625,p.y) * smoothstep(.63,.67,p.x));
    return mix(behind, foreground(q), matte);
}

vec3 lodge(vec2 p, vec3 c) {
    vec2 d = (p - vec2(.815,.592)) * vec2(1.777,1.);
    float shape = max(abs(d.x) - .58 * min(.061, p.y - .541), p.y - .612);
    float house = 1. - smoothstep(.001,.006,shape);
    vec3 lamp = foreground(p);
    vec3 window = lamp;
    float dusk = 0.;
    if (light.y > 0.) {
        float t = wind.w;
        float flicker = .85 + .112 * sin(3.*t) + .044 * sin(8.*t + 1.3) + .026 * sin(13.*t);
        float room = .065 * sin(t * 5. + 2.) * smoothstep(0.,.008,d.x);
        window *= mix(1., flicker + room, smoothstep(.13,.63,lamp.r - lamp.b) * light.y);
        dusk = light.y * .56 * flicker;
    }
    if (light.z > 0.) {
        // One low, broad light behind the glass. Let the wood and the
        // upper panes hold their colour as the fire rises from amber to gold.
        vec2 center = vec2(.816 + hearth.y, .603 - .004 * hearth.x);
        vec2 q = (p - center) / mix(vec2(.024,.019), vec2(.027,.026), hearth.x);
        float falloff = (.42 + .58 * smoothstep(.56,.598,p.y)) / (1. + dot(q,q));
        float glass = smoothstep(.33,.76,lamp.r) * smoothstep(.06,.24,lamp.r - lamp.b);
        vec3 fire = mix(vec3(-.345,-.486,-.58), vec3(.24,.366,.54), hearth.x);
        window *= 1. + light.z * glass * (vec3(-.12,-.16,-.20) + falloff * fire);
    }
    c = mix(c, window, house);
    float halo = 1. - smoothstep(.01,.076,length(d));
    float lawn = bank(p, vec2(.815,.615),vec2(.059,.014),.06);
    float glow = dusk + light.z * (.58 + .56 * hearth.z);
    float spill = dusk + light.z * (.36 + 1.04 * hearth.z);
    return c + vec3(1.,.49,.145) * (halo * halo * .112 * glow + lawn * .18 * spill);
}

void main() {
    if (glint > 0.) {
        vec2 d = abs(uv - .5);
        float core = exp(-dot(d,d) * 136.);
        float rays = exp(-min(d.x,d.y) * 39.) * max(0., 1. - length(d) * 2.);
        gl_FragColor = vec4(vec3(.71,.84,1.) * glint * (core + .41 * rays), 0.);
        return;
    }
    if (birdAlpha >= 0.) {
        float alpha = texture2D(dayImage,uv).a;
        // The dark body has a cool moonlit leading edge at night.
        float rim = max(alpha - texture2D(dayImage,uv + vec2(0.,.007)).a, 0.);
        vec3 ink = mix(vec3(.038,.074,.123), vec3(.005,.012,.025), light.z);
        gl_FragColor = vec4(ink + light.z * rim * vec3(.35,.51,.68), alpha * birdAlpha);
        return;
    }
    vec2 p = uv;
    vec3 c = ground(p);
    float nearby = 0.;
    if (p.y < .37) {
        float sky = skyMask(p);
        if (sky > 0.) c = clouds(p, starlight(p, c, sky), sky);
    }
    if (p.y > .36 && p.y < .61) c = valleyFog(p,c);
    if (p.x > .63 && p.y > .36) {
        c = pines(p,c,nearby);
        if (p.x > .75 && p.x < .89 && p.y > .505) c = lodge(p,c);
        c = mix(c, foreground(p), smoothstep(.607,.625,p.y));
        // The painted light on the grass extends past the foreground seam.
        if (light.z > 0. && p.y > .61 && p.y < .64) {
            float grass = bank(p, vec2(.805,.627), vec2(.085,.013),.042);
            c *= 1. + light.z * grass * smoothstep(.07,.31,c.r - c.b) * (hearth.z - .5) * .66;
        }
    }
    gl_FragColor = vec4(c,nearby);
}
