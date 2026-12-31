package com.shanye.scene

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
        uniform vec4 tint;
        uniform vec4 dynamic;
        uniform vec4 tileUV;
        uniform vec4 pixelStep;
        vec4 at(vec2 p) {
            return texture2D(imageA,clamp(p*tileUV.xy,tileUV.zw,tileUV.xy-tileUV.zw),dynamic.z);
        }
        vec4 sourceAt(vec2 p) {
            vec4 s = at(p);
            if (dynamic.x > 0.) s = mix(s, texture2D(imageB,clamp(p,0.,1.)),dynamic.x);
            return s;
        }
        void main() {
            vec2 p = uv;
            vec4 c = sourceAt(p);
            if (dynamic.w > 0. && c.a > .98) {
                // Recover luminance lost to interpolation in layered landscapes. Work in
                // output pixels, not texels, so a 4K layer and its mobile export agree.
                vec4 a=sourceAt(p+pixelStep.xy), b=sourceAt(p-pixelStep.xy);
                vec4 d=sourceAt(p+pixelStep.zw), e=sourceAt(p-pixelStep.zw);
                float solid=smoothstep(.88,1.,min(min(a.a,b.a),min(d.a,e.a)));
                vec3 residual=c.rgb-.25*(a.rgb+b.rgb+d.rgb+e.rgb);
                float detail=dot(residual,vec3(.24,.68,.08));
                float gain=dynamic.w*smoothstep(.001,.005,abs(detail));
                c.rgb=clamp(c.rgb+solid*clamp(detail*gain,-.060,.060),0.,1.);
            }
            c.rgb *= tint.rgb;
            c.a *= tint.a;
            if (dynamic.y > 0.5) c.rgb *= c.a;
            gl_FragColor = c;
        }
    """
}
