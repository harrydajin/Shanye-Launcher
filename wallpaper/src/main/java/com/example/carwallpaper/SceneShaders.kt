package com.example.carwallpaper

/** Shanye mobile compositor. Only the shaders compiled into the signed application run. */
internal object SceneShaders {
    const val VERTEX = """
        attribute vec2 vertex;
        uniform vec4 placement;
        uniform vec4 rotation;
        uniform vec2 viewport;
        varying vec2 uv;
        void main() {
            vec2 v = vertex * placement.zw;
            vec2 rotated = vec2(dot(rotation.xy, v), dot(rotation.zw, v));
            gl_Position = vec4((placement.xy + rotated) * viewport, 0.0, 1.0);
            uv = vec2(0.5) + vertex * vec2(0.5, -0.5);
        }
    """
    const val FRAGMENT = """
        precision highp float;
        varying vec2 uv;
        uniform sampler2D imageA;
        uniform sampler2D imageB;
        uniform sampler2D surfaceMask;
        uniform sampler2D branchMask;
        uniform vec4 tint;
        uniform vec4 dynamic;
        uniform vec4 motion;
        uniform vec4 contact;
        uniform vec2 scroll;
        void main() {
            float t = dynamic.x;
            vec2 p = uv;
            if (motion.x > 0.0) {
                float weight = texture2D(surfaceMask,uv).r * motion.x;
                float angle = 85.0 * uv.y + 3.8 * t + 2.4 * sin(19.0 * uv.x - t);
                p += weight * vec2(0.0028 * cos(angle), 0.0018 * sin(angle * 1.35));
            }
            if (motion.y > 0.0) {
                float mask = texture2D(branchMask,uv).r;
                float gust = sin(uv.x * 13.0 + t * 2.0 + 3.0 * uv.y) + 0.35 * sin(t * 3.7 - uv.y * 9.0);
                p += mask * motion.y * vec2(0.0042, -0.0016) * gust;
            }
            if (motion.z > 0.0) {
                p += vec2(0.0017 * sin(uv.y * 9.0 + t), 0.001 * cos(uv.x * 11.0 + t * 1.4));
            }
            if (contact.w > 0.0) {
                vec2 diff = uv - contact.xy;
                float d = length(diff);
                float band = d - contact.z * 0.32;
                p += diff / max(d,0.001) * (0.009 * contact.w * exp(-220.0*band*band) * sin(105.0*band));
            }
            if (scroll.x != 0.0) p.x = fract(p.x + scroll.x * t);
            if (scroll.y != 0.0) p.y = fract(p.y + scroll.y * t);
            vec4 c = texture2D(imageA,p);
            if (dynamic.y > 0.0) c = mix(c, texture2D(imageB,p), dynamic.y);
            float sheen = motion.w * (0.024 * sin(t * 1.8 + p.x * 7.0) + 0.018);
            c.rgb *= tint.rgb * (1.0 + sheen + 0.09 * dynamic.z);
            c.a *= tint.a;
            if (dynamic.w > 0.5) c.rgb *= c.a;
            gl_FragColor = c;
        }
    """
}
