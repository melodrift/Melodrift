// Studio reflection lighting and seam/strip deformation adapted from nOS setup / fundotinc/joyride.
// Copyright 2026 Fun Limited Liability Company.
// SPDX-License-Identifier: Apache-2.0
// Melodrift modifications: matte ballistic headphones pouch & silver zipper teeth, multi-material
// 3D wired headphones with dynamic 3D cable whip, and 3D faceted silver compass star shader.
package app.aether.ui.onboarding

internal object Unpack3DShaders {
    const val VERTEX = """
        #version 300 es
        precision highp float;
        layout(location=0) in vec3 point;
        layout(location=1) in vec3 normal;
        layout(location=2) in vec2 pattern;

        uniform vec3 screen;      // width, height, focal distance
        uniform vec4 object;      // center x, y in px, model radius, depth offset z
        uniform mat3 rotation;
        uniform vec4 tear;        // tip along seam (-1..1), facing side, detached strip, opening mouth
        uniform vec3 body;        // squash, taper, bend
        uniform vec3 cableWhip;   // dynamic 3D lag/sway applied by pattern.y^2 on flexible cable
        uniform vec4 morph;       // hpConverge, starReach, starRing, starSheen
        uniform float floorY;     // floor screen Y px (<= 0 disables cable clamp)
        uniform highp int part;   // 0=pouch, 1=strip, 2=headphones, 3=star

        out vec3 N, V, local;
        out vec2 uv;

        vec3 bendPouch(vec3 p, vec2 st, float side) {
            float x = st.x * tear.y;
            float freeAmt = max(0.0, tear.x - x);
            float loose = smoothstep(0.0, 0.13, freeAmt);
            if (part == 1) {
                float arc = min(freeAmt * 2.4, 3.8);
                float lift = 0.20 * (1.0 - cos(arc)) + 0.13 * freeAmt;
                float flutter = tear.z * (6.0 - x * 2.0);
                float ribbon = p.y - 0.88;
                p.y += lift + tear.z * (2.45 + 0.72 * x) + ribbon * (cos(flutter) - 1.0);
                p.x += tear.y * (0.10 * freeAmt + 1.7 * tear.z);
                p.z += tear.y * (0.21 * sin(arc) + 0.18 * freeAmt + 0.48 * tear.z + ribbon * sin(flutter));
            } else {
                float lip = loose * smoothstep(0.32, 0.78, st.y) * (1.0 - pow(min(1.0, abs(x)), 4.0));
                p.y -= lip * (0.032 + 0.085 * side * tear.y);
                p.z += side * lip * (0.085 + 0.30 * tear.w);
                p.x *= 1.0 - 0.095 * lip * tear.w;
            }
            return p;
        }

        void squashBody(inout vec3 p, inout vec3 n) {
            float width = max(0.35, 1.0 + body.y * p.y);
            float spread = inversesqrt(max(0.25, body.x));
            float vertical = body.x / (width * width);
            vec2 slope = spread * body.y * p.xz + vec2(body.z * (0.85 + p.y), 0.0);
            p.xz *= width * spread;
            p.x += body.z * p.y * (0.85 + 0.5 * p.y);
            p.y *= body.x / width;
            n.xz /= width * spread;
            n.y = (n.y - dot(n.xz, slope)) / max(0.25, vertical);
        }

        void main() {
            vec3 p = point;
            vec3 n = normal;

            if (part < 2 && tear.x > -1.0) {
                float s = n.z < 0.0 ? -1.0 : 1.0;
                float safeNz = abs(n.z) < 0.08 ? s * 0.08 : n.z;
                vec3 dx = vec3(0.0025, 0.0, -0.0025 * n.x / safeNz);
                vec3 dy = vec3(0.0, 0.0025, -0.0025 * n.y / safeNz);
                p = bendPouch(point, pattern, s);
                vec3 a = bendPouch(point + dx, pattern + dx.xy, s) - p;
                vec3 b = bendPouch(point + dy, pattern + dy.xy, s) - p;
                vec3 cn = cross(a, b) * s;
                if (dot(cn, cn) > 1e-10) n = cn;
            }

            if (part == 2) {
                if (pattern.y > 0.005) {
                    float w = pattern.y * pattern.y;
                    p += cableWhip * w;
                }
                if (morph.x > 0.001) {
                    float c = morph.x;
                    float swirl = c * 1.45 * (0.4 + 0.6 * length(p.xy));
                    float cs = cos(swirl);
                    float sn = sin(swirl);
                    p.xz = mat2(cs, -sn, sn, cs) * p.xz;
                    n.xz = mat2(cs, -sn, sn, cs) * n.xz;
                    p *= mix(1.0, 0.16, c * c);
                }
            }

            if (part == 3) {
                if (pattern.y > 0.5) {
                    float reach = max(0.001, morph.y);
                    p *= reach;
                } else {
                    float ringScale = mix(0.76, 1.0, morph.z);
                    p *= ringScale;
                }
            }

            local = p;
            p = rotation * p;
            n = rotation * n;

            if (part == 2) {
                squashBody(p, n);
            }

            vec3 camera = p * object.z;
            camera.z += object.w;
            if (part == 2 && pattern.y > 0.005 && floorY > 0.0 && morph.x < 0.05) {
                float screenY = object.y - camera.y;
                if (screenY > floorY - 3.0) {
                    camera.y = object.y - (floorY - 3.0);
                }
            }

            V = vec3(0.0, 0.0, screen.z) - camera;
            N = normalize(n);
            uv = pattern;
            vec2 center = vec2(1.0, -1.0) * (2.0 * object.xy / screen.xy - 1.0);
            float w = max(0.1, 1.0 - camera.z / screen.z);
            gl_Position = vec4(center * w + camera.xy * 2.0 / screen.xy, -camera.z * 2.0 / screen.z, w);
        }
    """

    const val FRAGMENT = """
        #version 300 es
        precision highp float;
        in vec3 N, V, local;
        in vec2 uv;

        uniform highp int part;
        uniform float illumination;
        uniform sampler2D printMap;
        uniform mat3 rotation;
        uniform vec3 stamp;
        uniform vec4 tear;
        uniform vec4 morph;
        uniform float starAlpha;
        uniform float hpAlpha;

        out vec4 color;

        float band(float x, float width, float feather) {
            return 1.0 - smoothstep(width, width + feather, abs(x));
        }

        // Studio cyclorama reflection map: white sweep, dark flags, crisp strip softboxes.
        float studio(vec3 r) {
            float wall = 0.19 + 0.46 * smoothstep(-0.75, 0.77, r.y) + 0.12 * r.z;
            wall += 0.22 * band(r.x + 0.35 * r.y + 0.42, 0.16, 0.36);
            wall -= 0.24 * band(r.y - 0.29 * r.x + 0.38, 0.077, 0.21);
            wall -= 0.30 * band(r.x + 0.21 * r.y - 0.50, 0.06, 0.22);
            wall += 0.64 * band(r.x + 0.26 * r.y + 0.66, 0.036, 0.14);
            wall += 0.52 * band(r.x - 0.13 * r.y - 0.76, 0.028, 0.075);
            wall += 0.54 * band(r.y + 0.25 * r.x - 0.68, 0.04, 0.18);
            wall += 0.32 * band(r.y - 0.16 * r.x + 0.84, 0.008, 0.06);
            wall += 0.34 * band(r.y + 0.48 * r.x - 0.22, 0.024, 0.13) * smoothstep(0.15, 0.85, r.z);
            return max(0.08, wall);
        }

        vec3 satinMedallion(vec3 shell, vec3 n, float grain) {
            vec2 st = (uv - stamp.xy) * vec2(1.0, -1.0) / stamp.z + 0.5;
            if (dot(n, rotation[2]) <= 0.0 || any(greaterThan(abs(st - 0.5), vec2(0.5)))) return shell;
            float mark = texture(printMap, st).a;
            float diff = max(0.0, dot(n, normalize(vec3(-0.48, 0.76, 0.58))));
            vec3 brushed = vec3(0.72, 0.75, 0.80) + 0.24 * diff + 0.04 * grain;
            return mix(shell, brushed, 0.78 * mark);
        }

        vec3 headphonesPouch(vec3 n, vec3 v) {
            float facing = dot(n, v);
            // Dark acoustic suede interior lining revealed when unzipped in 3D.
            if (facing < 0.0) {
                float wallLight = 0.025 + 0.065 * abs(n.y) + 0.03 * max(0.0, uv.y);
                return vec3(wallLight * 0.92, wallLight * 0.96, wallLight * 1.12);
            }

            vec2 edge = 1.0 - abs(uv);
            float seam = min(edge.x / 0.075, min(edge.y / 0.088, (1.0 - uv.y) / 0.255));
            float seal = 1.0 - smoothstep(0.88, 1.06, seam);
            float phase = (edge.y < 0.25 && uv.y > 0.0 ? edge.y : min(edge.x, edge.y)) * 340.0;
            float ribs = sin(phase) * (1.0 - smoothstep(1.1, 3.2, fwidth(phase)));
            float welt = band(seam - 0.86, 0.022, 0.048);
            float stitchDash = step(0.42, fract((abs(uv.x) > abs(uv.y) ? uv.y : uv.x) * 18.0));

            vec3 r = reflect(-v, n);
            float refl = studio(r);
            vec3 key = normalize(vec3(-0.42, 0.70, 0.65));
            float diff = max(0.0, dot(n, key));
            float spec = pow(max(0.0001, dot(n, normalize(key + v))), 18.0);
            float fresnel = pow(max(0.0001, 1.0 - clamp(facing, 0.0, 1.0)), 2.4);

            // Micro-pebbled ballistic weave tooth.
            vec3 g = fract(uv.xyx * vec3(193.17, 271.43, 349.81));
            g += dot(g, g.yzx + 33.33);
            float weave = fract((g.x + g.y) * g.z) - 0.5;
            float fineGrid = sin(uv.x * 260.0) * sin(uv.y * 260.0);

            // Matte obsidian carry shell + subtle brushed silver edge catchlight.
            vec3 obsidian = vec3(0.036, 0.039, 0.046);
            obsidian += vec3(0.072, 0.077, 0.090) * diff;
            obsidian += vec3(0.11, 0.12, 0.14) * refl * (0.28 + 0.52 * fresnel);
            obsidian += vec3(0.32, 0.34, 0.39) * spec * 0.42;
            obsidian += vec3(0.46, 0.49, 0.55) * fresnel * 0.45;
            obsidian += (weave * 0.022 + fineGrid * 0.006);

            // Brushed silver welded border & crisp stitched welt.
            vec3 collarMetal = vec3(0.32, 0.34, 0.38) + 0.36 * refl + 0.06 * ribs;
            float topCollar = smoothstep(0.75, 0.80, uv.y) * (part == 1 ? 1.0 : 0.35);
            vec3 col = mix(obsidian, collarMetal, clamp(0.16 * seal + 0.46 * topCollar, 0.0, 1.0));
            col += vec3(0.42, 0.45, 0.50) * welt * stitchDash * 0.58;
            col -= 0.05 * band(seam - 1.0, 0.025, 0.06);

            // Metallic interlocking brushed-silver zipper teeth right along the seam (0.77).
            float intact = step(tear.x, uv.x * tear.y);
            float trackMask = band(uv.y - 0.77, 0.022, 0.008);
            float teeth = band(fract(uv.x * 26.0) - 0.5, 0.24, 0.06);
            vec3 toothColor = vec3(0.48, 0.51, 0.57) + 0.42 * refl;
            if (part == 0) {
                col = mix(col, vec3(0.015, 0.016, 0.020), trackMask * 0.85 * intact);
                col = mix(col, toothColor, trackMask * teeth * (0.92 * intact + 0.35 * (1.0 - intact)));
                col = satinMedallion(col, n, weave);
            } else {
                // Peel strip brushed silver backing edge.
                col = mix(col, toothColor, band(uv.y - 0.77, 0.026, 0.012) * 0.85);
            }
            return clamp(col, 0.018, 1.0);
        }

        vec3 headphonesMaterial(vec3 n, vec3 v) {
            float facing = clamp(dot(n, v), 0.0, 1.0);
            vec3 r = reflect(-v, n);
            float refl = studio(r);
            vec3 key = normalize(vec3(-0.46, 0.74, 0.62));
            float diff = max(0.0, dot(n, key));
            float spec = pow(max(0.0001, dot(n, normalize(key + v))), 26.0);
            float fresnel = pow(max(0.0001, 1.0 - facing), 2.6);

            vec3 outCol;
            if (uv.x < 0.5) {
                // 0: Brushed anodized silver / titanium (headband arch, yokes, rings, jack barrel).
                float brush = sin(local.x * 220.0 + local.y * 140.0) * 0.025;
                outCol = vec3(0.42, 0.44, 0.49) + vec3(0.54, 0.56, 0.60) * refl;
                outCol += vec3(0.28, 0.30, 0.34) * spec + vec3(0.22, 0.24, 0.28) * fresnel + brush;
            } else if (uv.x < 1.5) {
                // 1: Anodized obsidian outer earcup housing dome.
                outCol = vec3(0.042, 0.045, 0.054) + vec3(0.095, 0.10, 0.118) * diff;
                outCol += vec3(0.26, 0.28, 0.32) * refl * (0.28 + 0.65 * fresnel);
                outCol += vec3(0.65, 0.68, 0.74) * pow(max(0.0001, spec), 1.8) * 0.45;
            } else if (uv.x < 2.5) {
                // 2: Plush matte-black lambskin leather cushions.
                vec3 g = fract(local.xyz * vec3(137.3, 189.7, 241.1));
                g += dot(g, g.yzx + 19.19);
                float grain = fract((g.x + g.y) * g.z) - 0.5;
                outCol = vec3(0.032, 0.034, 0.040) + vec3(0.068, 0.072, 0.084) * diff;
                outCol += vec3(0.18, 0.19, 0.22) * fresnel + grain * 0.015;
            } else if (uv.x < 3.5) {
                // 3: Braided dark-gunmetal wired audio cable (readable rim on pure AMOLED black).
                float braid = 0.5 + 0.5 * sin(uv.y * 280.0 + atan(local.z, local.x) * 4.0);
                outCol = vec3(0.11, 0.12, 0.145) + vec3(0.22, 0.24, 0.28) * diff;
                outCol += vec3(0.58, 0.62, 0.69) * (fresnel * 0.92 + spec * 0.55);
                outCol += vec3(0.08, 0.09, 0.11) * braid;
            } else if (uv.x < 4.99) {
                // 4: Stepped 3.5mm TRS stereo jack pin with twin crisp matte-black insulator bands.
                float ring1 = band(uv.x - 4.30, 0.035, 0.012);
                float ring2 = band(uv.x - 4.65, 0.035, 0.012);
                float insulator = max(ring1, ring2);
                vec3 trsMetal = vec3(0.76, 0.72, 0.64) * (0.48 + 0.62 * refl) + vec3(0.45, 0.43, 0.40) * spec;
                outCol = mix(trsMetal, vec3(0.025, 0.027, 0.032), insulator);
            } else {
                // 5: Engraved chrome Melodrift earcup star emblem.
                outCol = vec3(0.76, 0.79, 0.85) + 0.35 * refl;
            }

            // Build luminous silver energy as headphones converge into the star logo.
            float glowBoost = smoothstep(0.08, 0.95, morph.x);
            outCol = mix(outCol, vec3(0.95, 0.97, 1.0), glowBoost * 0.78);
            return clamp(outCol * illumination, 0.0, 1.0);
        }

        vec3 compassStarMaterial(vec3 n, vec3 v) {
            float facing = clamp(dot(n, v), 0.0, 1.0);
            vec3 r = reflect(-v, n);
            float refl = studio(r);
            vec3 key = normalize(vec3(-0.42, 0.78, 0.60));
            float diff = max(0.0, dot(n, key));
            float spec = pow(max(0.0001, dot(n, normalize(key + v))), 32.0);
            float sheenBand = band(local.x * 0.8 + local.y * 0.6 - (-1.4 + 2.8 * morph.w), 0.14, 0.24) *
                smoothstep(0.01, 0.25, morph.w) * (1.0 - smoothstep(0.78, 1.0, morph.w));

            if (uv.x > 1.5) {
                // Central glowing 4-point pearl sparkle jewel.
                return vec3(1.0, 1.0, 1.0);
            }
            if (uv.x > 0.5) {
                // Concentric 3D beveled silver rings.
                vec3 ring = vec3(0.54, 0.56, 0.60) + vec3(0.52, 0.54, 0.58) * refl + 0.35 * spec;
                return clamp(ring + sheenBand * 0.28, 0.0, 1.0);
            }
            // Cut sterling silver compass spire facets (high light-vs-shade contrast).
            vec3 base = mix(vec3(0.38, 0.40, 0.44), vec3(0.95, 0.96, 0.98), clamp(0.18 + 0.62 * diff + 0.45 * refl, 0.0, 1.0));
            base += vec3(0.45, 0.47, 0.52) * spec + vec3(0.28, 0.30, 0.34) * pow(max(0.0001, 1.0 - facing), 2.5);
            base += sheenBand * vec3(0.45, 0.47, 0.52);
            return clamp(base, 0.0, 1.0);
        }

        void main() {
            vec3 n = normalize(N);
            vec3 v = normalize(V);
            if (part < 2) {
                color = vec4(headphonesPouch(n, v), 1.0);
            } else if (part == 2) {
                color = vec4(headphonesMaterial(n, v), hpAlpha);
            } else {
                color = vec4(compassStarMaterial(n, v), starAlpha);
            }
        }
    """

    const val QUAD = """
        #version 300 es
        uniform vec2 screen;
        uniform vec4 rect;
        out vec2 uv;
        void main() {
            uv = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
            vec2 xy = (rect.xy + uv * rect.zw) / screen;
            gl_Position = vec4(2.0 * xy.x - 1.0, 1.0 - 2.0 * xy.y, 0.0, 1.0);
        }
    """

    const val OVERLAY = """
        #version 300 es
        precision highp float;
        in vec2 uv;
        uniform float pulse;
        uniform vec3 floorLight;   // pool strength, contact shadow center u, inverse width
        uniform vec3 dotColor;     // luminous silver-pearl pull dot color
        out vec4 color;
        void main() {
            float d = length(uv);
            if (pulse > 2.0) {
                // Soft optical silver-white core flash during headphones -> star logo transform.
                float s = pulse - 2.0;
                float halo = exp(-d * d * 7.5) * 0.92 + exp(-d * d * 24.0) * 0.85;
                vec3 rgb = vec3(0.95, 0.97, 1.0) * halo * s;
                color = vec4(rgb, clamp(halo * s, 0.0, 1.0));
            } else if (pulse < 0.0) {
                // Studio floor light pool + tight dynamic contact shadow beneath headphones on bounce.
                float pool = max(0.0, exp(-4.4 * d * d) - 0.012);
                vec2 contact = vec2((uv.x - floorLight.y) * floorLight.z, uv.y * 7.2);
                float occlusion = exp(-dot(contact, contact)) * (-pulse - 1.0);
                vec3 rgb = vec3(0.24, 0.26, 0.31) * pool * (1.0 - occlusion * 0.78) * floorLight.x;
                color = vec4(rgb, 1.0);
            } else {
                // Luminous pulsing pearl-silver tear dot with concentric expanding ripple ring.
                float r = 2.0 * d;
                float aa = max(0.002, fwidth(r));
                float radius = 0.295 + 0.032 * sin(6.28318 * pulse);
                float ink = 1.0 - smoothstep(radius - aa, radius + aa, r);
                float edge = 1.0 - smoothstep(radius + 0.07 - aa, radius + 0.07 + aa, r);
                float ripple = 1.0 - smoothstep(0.015, 0.015 + max(0.002, fwidth(d)), abs(d - 0.20 - 0.72 * pulse));
                float glow = exp(-pow(max(0.0, r - radius) / 0.38, 2.0)) * (0.68 + 0.22 * sin(6.28318 * pulse)) *
                    (1.0 - smoothstep(0.84, 1.0, r));
                float ring = max(edge, ripple * (1.0 - pulse) * 0.88);
                vec3 rgb = edge > 0.0 ? mix(vec3(0.58, 0.62, 0.69), dotColor, ink) : mix(dotColor, vec3(1.0), 0.3);
                color = vec4(rgb, max(ring, glow * 0.75));
            }
        }
    """
}
