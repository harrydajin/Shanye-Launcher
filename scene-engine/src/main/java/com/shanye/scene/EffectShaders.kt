package com.shanye.scene

/** Original ES shaders. No shader source or executable instructions from a package enter the driver. */
internal object EffectShaders {
    const val VERTEX = """
        attribute vec2 vertex;
        varying vec2 uv;
        void main() {
            gl_Position = vec4(vertex,0.0,1.0);
            uv = vertex * 0.5 + 0.5;
        }
    """
    val FRAGMENT = """
        precision highp float;
        varying vec2 uv;
        uniform sampler2D source;
        uniform sampler2D auxiliary;
        uniform sampler2D region;
        uniform int op;
        uniform int stage;
        uniform int masked;
        uniform vec4 a;
        uniform vec4 b;
        uniform vec4 c;
        uniform vec4 frame;  // seconds, blend weight, inverse target width and height
        uniform vec4 inputPt;
        uniform vec4 trail[${RippleTrail.CAPACITY}];
        uniform float aspect;
        uniform vec2 tilt;
        uniform vec4 regionUV;
        uniform vec4 auxUV;
        uniform float amount;
        uniform vec4 weather;
        uniform vec4 shape;
        uniform vec4 skyTop;
        uniform vec4 skyBottom;
        const float TAU = 6.2831853;
        ${SceneEffect.Kind.values().joinToString("\n") { "const int ${it.name} = ${it.ordinal};" }}

        vec2 axis(float angle) { return vec2(cos(angle),sin(angle)); }
        vec2 tile(vec2 p, vec4 box) {
            return clamp(p*box.xy,box.zw,box.xy-box.zw);
        }
        vec4 sampleAt(vec2 p) { return texture2D(source,tile(p,regionUV)); }

        float hashCell(vec2 x) {
            vec3 p = fract(x.xyx * vec3(.1271,.1739,.0897));
            p += dot(p,p.yzx+29.37);
            return fract((p.x+p.y)*p.z);
        }
        float noise(vec2 x) {
            vec2 p = floor(x);
            vec2 f = smoothstep(vec2(0.0),vec2(1.0),fract(x));
            float s = mix(hashCell(p),hashCell(p+vec2(1,0)),f.x);
            float r = mix(hashCell(p+vec2(0,1)),hashCell(p+vec2(1)),f.x);
            return mix(s,r,f.y);
        }

        // Two independently flexing axes. The trunk moves slowly, while finer
        // branches respond to gusts with a spatially varying delay.
        vec2 foliageOffset(float seconds) {
            vec2 along = axis(a.z);
            vec2 across = vec2(-along.y,along.x);
            float ratio = clamp(aspect*b.y,.08,12.);
            vec2 extent = along/ratio + across*ratio;
            float spread = .5;
            if (b.x > 0. && a.w != 0.) {
                vec2 cell = uv * (b.x*256.);
                float canopy = noise(cell + vec2(7.3,19.1));
                float tips = noise(cell*3.07 + vec2(17.,4.));
                spread = .76*canopy+.24*tips;
            }
            float lag = a.w*(dot(uv,vec2(10.,5.)*along.x+vec2(5.,-10.)*along.y)
                              + TAU*spread);
            vec2 beat = vec2(1.,-.5) * (seconds*a.y);
            vec2 phase = vec2(lag,lag+.4);
            vec2 fast = sin(beat + phase);
            vec2 branch = sin(phase - beat*vec2(.16,.084));
            vec2 trunk = sin(phase*.9 + beat*vec2(.009,.003));
            if (b.z != 1.) {
                vec2 power = vec2(b.z);
                fast = sign(fast)*pow(abs(fast),power);
                branch = sign(branch)*pow(abs(branch),power);
                trunk = sign(trunk)*pow(abs(trunk),power);
            }
            return (.005*a.x*abs(a.x)) * extent * (.84*fast+branch+trunk);
        }

        // The wave travels across the crest. Refracted features shift along the
        // tangent, not in the direction in which the phase advances.
        vec2 swell(vec4 wave, float perspective, float exponent, float seconds) {
            vec2 tangent = axis(wave.w);
            vec2 travel = vec2(-tangent.y,tangent.x);
            float depth = abs(dot(uv-.5,travel))*perspective;
            float phase = seconds*wave.y + dot(uv,travel)*(wave.z+depth);
            float height = sin(phase);
            if (exponent != 1.) height = sign(height)*pow(abs(height),exponent);
            return tangent * height * (wave.x*wave.x + depth);
        }

        // Use two scales of the supplied normal field. Current carries both in the
        // same direction while short waves move relative to the long ones.
        vec2 waterOffset(float seconds) {
            vec2 tiling = vec2(aspect,a.w)*a.z;
            vec2 travel = axis(b.x+TAU*.25)*b.y;
            vec2 slow = uv*tiling + fract((travel+a.y)*tiling*seconds);
            vec2 fine = uv*tiling*(4./3.) + fract((travel-a.y)*tiling*seconds);
            vec2 slope;
            float vertical;
            if (frame.y > .5) {
                vec3 primary = 2.*texture2D(auxiliary,slow).rgb-1.;
                vec2 detail = 2.*texture2D(auxiliary,fine).rg-1.;
                slope = primary.xy+detail;
                vertical = primary.z;
            } else {
                // Missing maps still get a continuous tiled field at the authored speed.
                vec2 p = TAU*slow;
                vec2 q = TAU*fine;
                slope = .35*sin(5.*p+sin(3.*q.yx))+.24*cos(7.*q+sin(4.*p.yx));
                vertical = 1.;
            }
            float length2 = dot(slope,slope)+vertical*vertical;
            // Foreshortening squeezes the ripple rows. Avoid displacing a distant
            // reflection by several rows as the surface approaches the horizon.
            slope.y *= mix(1.,inversesqrt(max(1.,a.w)),.65);
            return slope * (a.x*a.x*inversesqrt(max(.0001,length2)));
        }

        vec4 sampleWater(vec2 offset, float weight) {
            vec2 center = uv + offset*weight;
            // Integrate the footprint of fine water detail. Dry pixels and calm
            // surfaces keep the original sample. Never blur the whole backdrop.
            float density = max(a.w,a.z);
            float coverage = smoothstep(1.,3.,density)*smoothstep(.0,.04,abs(a.x))*weight;
            if (coverage < .01) return sampleAt(center);
            vec2 radius = frame.zw * vec2(.32,.41) * coverage;
            vec2 crossRadius = vec2(radius.x,-radius.y);
            return .25*(sampleAt(center-radius)+sampleAt(center+radius)
                       +sampleAt(center-crossRadius)+sampleAt(center+crossRadius));
        }

        vec2 warp(vec2 p, vec4 top, vec4 bottom) {
            return mix(mix(top.xy,top.zw,p.x),mix(bottom.xy,bottom.zw,p.x),p.y);
        }

        // Symmetric separable Gaussian using bilinear pairs.
        vec4 blur(vec2 stepUV) {
            vec4 v = sampleAt(uv) * 0.227027;
            v += (sampleAt(uv + 1.384615 * stepUV) + sampleAt(uv - 1.384615 * stepUV)) * 0.316216;
            v += (sampleAt(uv + 3.230769 * stepUV) + sampleAt(uv - 3.230769 * stepUV)) * 0.070270;
            return v;
        }
        vec4 scatter(vec2 origin, float spread) {
            vec2 delta = (origin - uv) * (spread / 10.0);
            vec4 sum = vec4(0.0);
            for (int i=0; i<10; ++i) sum += sampleAt(uv + float(i) * delta);
            return sum * 0.1;
        }
        void main() {
            float t = frame.x;
            vec2 p = uv;
            vec4 base = sampleAt(uv);
            float mask = 1.0;
            if (masked > 0) {
                vec2 channels = texture2D(region,uv).rg;
                mask = masked == 2 ? channels.g : channels.r;
                // The force input is an obstacle map (white blocks disturbances).
                if (op == TOUCH) mask = 1.0-mask;
            }
            // Most foliage and water masks cover only a small region of the canvas.
            // An RG flow map encodes direction, and lighting has its own extraction/combine rules.
            if (mask == 0.0 && op != FLOW && op != RAYS && op != BLOOM && op != DEPTH) {
                gl_FragColor = base;
                return;
            }
            vec4 result = base;
            if (op == MIX) {
                result = mix(base,texture2D(auxiliary,tile(uv,auxUV)),frame.y);
            } else if (op == RIPPLE) {
                vec2 offset = waterOffset(t);
                if (c.x != 0.) offset += swell(c,0.,1.,t);
                result = sampleWater(offset*amount,mask);
            } else if (op == GRADING) {
                // The basic brightness/contrast pass pivots about middle grey. The extended
                // controls apply a gentler gain before vibrance and display gamma.
                float contrast = c.w > .5 ? 1.0+.56*a.y : exp2(2.22*a.y);
                vec3 rgb = (base.rgb-.5)*contrast+.5+a.x*mix(.55,.67,c.w)+b.y;
                float lum = dot(rgb,vec3(.2126,.7152,.0722));
                float chroma = max(rgb.r,max(rgb.g,rgb.b))-min(rgb.r,min(rgb.g,rgb.b));
                float vibrance = b.z * (.38-.23*clamp(chroma,0.0,1.0));
                rgb = mix(vec3(lum),rgb,1.0+a.z+vibrance);
                vec3 strength = clamp(c.rgb,0.0,1.0)*mask*b.x;
                result.rgb = mix(base.rgb,pow(max(rgb,vec3(0.0)),vec3(1.0/a.w)),strength);
            } else if (op == CLOUDS) {
                // Keep distant stratus streaks aligned with the horizon. Advect the field
                // in projected coordinates and evolve the smaller octaves independently.
                vec2 projected = warp(uv,skyTop,skyBottom) + weather.xy + weather.zw*t;
                vec2 q = projected*c.xy*vec2(6.5,21.0)+vec2(shape.w,-shape.w);
                float fog = 0.0;
                float weight = 1.0;
                float total = 0.0;
                for (int k=0;k<8;k++) {
                    if (float(k) >= shape.z) break;
                    float drift = t*c.z*(3.0+float(k)*1.8);
                    fog += weight*noise(q+vec2(.38*drift,drift));
                    total += weight;
                    q = mat2(.96,.28,-.28,.96)*q*shape.y+vec2(5.7,13.6);
                    weight *= shape.x;
                }
                fog /= max(total,1.0);
                float edge = 1.0-smoothstep(.48,.79,uv.y)*c.w;
                // Apply the authored exponent to the field before shifting the threshold.
                float depth = clamp(1.0-c.w,0.0,1.0);
                float field = pow(clamp(.5+(fog-.5)*exp(-6.0*depth),0.0,1.0),amount);
                // In a foreshortened sky distant layers overlap near the vanishing line.
                float haze = smoothstep(.22,.61,uv.y);
                float density = smoothstep(.21,.89,field+.68*a.w+.14+depth*1.08
                    + haze*max(0.0,-a.w)*mix(.18,.09,smoothstep(0.0,.14,depth)));
                float alpha = edge*b.w*density;
                vec3 color = mix(a.rgb,b.rgb,fog);
                result.a = alpha + base.a*(1.0-alpha);
                result.rgb = mix(base.rgb,color,alpha/max(result.a,.001));
            } else if (op == WAVES) {
                result = sampleAt(uv + (mask*amount)*swell(a,b.x,b.y,t));
            } else if (op == FLOW) {
                // A neutral RG field is (128,128). Crossfade wrapped phases to avoid a reset jump.
                vec2 flow = (texture2D(region,uv).rg*255.0-128.0)/127.0;
                // A phase texture staggers resets across the flow field. Interpolate a pair
                // of half-cycles with zero derivative at each reset to avoid a visible pulse.
                float phase = frame.y > .5 ? texture2D(auxiliary,uv).r : uv.y+.3*uv.x;
                float f = fract(.25 + t*a.y + a.z*phase);
                vec2 displacement = flow*a.x*.035;
                float weight = smoothstep(0.0,1.0,abs(2.0*f-1.0));
                result = mix(sampleAt(uv-displacement*(f-.5)),
                    sampleAt(uv-displacement*(fract(f+.5)-.5)),weight);
            } else if (op == FOLIAGE) {
                result = sampleAt(uv + mask*foliageOffset(t));
            } else if (op == SHAKE) {
                vec2 delta = sin(t*a.y*vec2(1.0,1.37)+uv.yx*5.0+a.z);
                result = sampleAt(uv + mask*a.x*.016*delta);
            } else if (op == DEPTH) {
                // Some flares have a flat plane and no mouse sensitivity. Use touch as tilt on head units.
                float sensitivity = masked == 0 && a.w == 0.0 ? 1.0 : a.w;
                vec2 camera = tilt + (inputPt.xy-.5)*inputPt.w*sensitivity;
                result = sampleAt(uv + (mask-a.z)*a.xy*camera*.035);
            } else if (op == SCROLL) {
                p = (uv + t*a.xy)*a.zw;
                if (a.x != 0.0 || a.z != 1.0) p.x = fract(p.x);
                if (a.y != 0.0 || a.w != 1.0) p.y = fract(p.y);
                result = mix(base,sampleAt(p),mask);
            } else if (op == TOUCH) {
                vec2 metric = vec2(aspect,1.0);
                vec2 slope = vec2(0.0);
                for (int i=0; i<${RippleTrail.CAPACITY}; ++i) {
                    vec4 point = trail[i];
                    if (point.w <= 0.0) continue;
                    // A tap on dry ground must not send a wave through the masked water nearby.
                    float wet = masked == 0 ? 1.0 : 1.0-texture2D(region,point.xy).r;
                    vec2 delta = (uv-point.xy)*metric;
                    float d = length(delta);
                    float front = d-point.z*abs(a.y);
                    float wavelength = max(.02,abs(a.z));
                    float phase = front*26.0/wavelength;
                    float envelope = exp(-.018*phase*phase - max(0.0,a.w)*point.z);
                    slope += delta/max(.001,d) * (wet*point.w*envelope*sin(phase));
                }
                result = sampleAt(uv + clamp(slope,vec2(-1.6),vec2(1.6))*(.046*a.x*mask)/metric);
            } else if (op == REFLECT) {
                // Mirror in physical canvas units, then apply the four corners authored
                // for the reflected image. A tilted horizon must preserve angles on wide screens.
                vec2 metric = vec2(aspect,1.0);
                vec2 n = vec2(-sin(a.z),cos(a.z));
                float d = dot((uv-.5)*metric,n)+a.y*.5;
                vec2 reflected = uv-2.0*d*n/metric;
                result = mix(base,sampleAt(warp(reflected,b,c)),amount*mask);
            } else if (op == BLUR) {
                vec2 stepUV = stage==0 ? vec2(a.x,0.0) : vec2(0.0,a.y);
                result = mix(base,blur(stepUV*frame.zw),mask);
            } else if (op == RADIAL) {
                result = mix(base,scatter(a.xy,.025*a.z),mask);
            } else if (op == RAYS || op == BLOOM) {
                if (stage==0) {
                    float light = dot(base.rgb,vec3(.213,.715,.072));
                    float spark = smoothstep(a.x-.04,a.x+.14,light);
                    float veil = 1.0;
                    if (a.w > 0.0) {
                        // Anchor soft shafts in angular space so they converge on the light,
                        // rather than crawling diagonally across the source artwork.
                        vec2 ray = (uv-b.xy)*vec2(aspect,1.0);
                        vec2 dir = ray/max(.0001,length(ray));
                        if (weather.w > .5) dir = vec2(dot(uv,axis(weather.z+TAU*.25)),0.0);
                        float speed = t*b.z;
                        float streak = noise(dir*(16.0*b.w)+vec2(speed,2.3*speed));
                        float width = .12+.50*weather.y;
                        veil -= a.w*(.09+.58*smoothstep(.5-width,.5+width,streak));
                    }
                    // Transparent pixels may contain arbitrary RGB from the packed texture.
                    result = vec4(base.rgb*(base.a*spark*veil*mask),1.0);
                } else if (stage==1) {
                    vec2 toLight = weather.w > .5 ? axis(weather.z)/vec2(aspect,1.0) : b.xy-uv;
                    vec2 delta = toLight*(a.y/16.0);
                    vec3 sum = vec3(0.0);
                    for (int i=0;i<16;i++) {
                        float k = float(i);
                        sum += sampleAt(uv+delta*k).rgb*(1.0-.04*k);
                    }
                    result = vec4(sum/11.2,1.0);
                } else if (stage==2 || stage==3) {
                    vec2 stepUV = stage==2 ? vec2(frame.z,0.0) : vec2(0.0,frame.w);
                    result = blur(stepUV*(stage==2 ? c.w : weather.x));
                } else {
                    vec3 halo = texture2D(auxiliary,tile(uv,auxUV)).rgb*c.rgb*a.z;
                    halo = clamp(halo*.38,0.0,1.0);
                    float coverage = max(halo.r,max(halo.g,halo.b));
                    result.a = base.a+(1.0-base.a)*coverage;
                    // Combine as premultiplied light, then return to the scene's straight alpha.
                    vec3 src = base.rgb*base.a;
                    result.rgb = (src+(1.0-src)*halo)/max(.0001,result.a);
                }
            } else if (op == VIGNETTE) {
                float shade = smoothstep(a.z,a.w,length(uv-.5)*a.y*.36);
                result.rgb = mix(base.rgb,b.rgb,mask*shade*a.x);
            } else if (op == PERSPECTIVE) {
                vec2 q = warp(uv,a,b);
                result = mix(base,sampleAt(q),mask);
            } else if (op == PULSE) {
                float pulse = pow(.5+.5*sin(t*a.y+a.z),a.w);
                float level = mix(mix(b.w,c.w,pulse),weather.y,weather.x);
                vec3 tint = mix(b.rgb,c.rgb,clamp(level,0.0,1.0));
                result.rgb *= max(vec3(0.0),mix(vec3(1.0),tint,a.x*mask));
            } else if (op == TINT) {
                float gray = dot(base.rgb,vec3(.2126,.7152,.0722));
                vec3 toned = gray * pow(clamp(a.yzw,vec3(0.0),vec3(1.0)),vec3(1.7));
                result.rgb = mix(base.rgb,toned,mask*(1.0-pow(1.0-amount,4.0)));
            } else if (op == OPACITY) {
                result.a *= mix(1.0,amount,mask);
            } else if (op == SWING) {
                float sway = a.x * sin(t*a.y+a.z) * (uv.y-a.w);
                result = sampleAt(uv + vec2(sway*mask,0.0));
            } else if (op == TWIRL) {
                vec2 offset = (uv-b.xy)*vec2(b.z,1.0);
                float theta = mask*a.x*sin(t*a.y+a.z)*(1.0-smoothstep(0.0,a.w,length(offset)));
                vec2 turn = axis(theta);
                result = sampleAt(b.xy + mat2(turn,vec2(-turn.y,turn.x))*offset/vec2(b.z,1.0));
            }
            gl_FragColor = result;
        }
    """
}
