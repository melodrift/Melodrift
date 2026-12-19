// Studio reflection lighting and seam/strip deformation adapted from nOS setup / fundotinc/joyride.
// Copyright 2026 Fun Limited Liability Company.
// SPDX-License-Identifier: Apache-2.0
// Melodrift modifications: Tripo Studio HD v2.5 textured holographic headphone pouch with
// thin-film iridescent foil sheen, wired in-ear earphones with metallic/silicone/gold shading
// and elastic cable whip, and forged sterling-silver 3D compass star logo shader.
package app.aether.ui.onboarding

internal object Unpack3DShaders {
    const val VERTEX = """#version 300 es
precision highp float;
layout(location=0) in vec3 point;
layout(location=1) in vec3 normal;
layout(location=2) in vec2 pattern;

uniform vec3 screen;      // width, height, focal distance
uniform vec4 object;      // center x, y in px, model radius, depth offset z
uniform mat3 rotation;
uniform vec4 tear;        // tip along seam (-1..1), facing side, detached strip, opening mouth
uniform vec3 body;        // squash, taper, bend
uniform vec3 cableWhip;   // dynamic 3D lag/sway applied to flexible braided cable loop
uniform vec4 hpLeftFlex;  // independent Left earbud swing/stretch (dx, dy, dz, tiltZ)
uniform vec4 hpRightFlex; // independent Right earbud swing/stretch (dx, dy, dz, tiltZ)
uniform vec4 hpBodyFlex;  // whole-earphone flex (bendX, bendZ, twistY, spread)
uniform vec4 morph;       // hpConverge, starReach, starRing, starSheen
uniform float floorY;     // floor screen Y px (<= 0 disables cable clamp)
uniform highp int part;   // 0=pouch, 1=strip, 2=earphones, 3=logo
uniform highp int useTripo;

out vec3 N, V, local, origPos;
out vec2 uv;

vec3 bendPouch(vec3 p, vec2 st, float side) {
    float x = st.x * tear.y;
    float freeAmt = max(0.0, tear.x - x);
    float loose = smoothstep(0.0, 0.13, freeAmt);
    float seamY = (useTripo != 0) ? 0.730 : 0.88;
    if (part == 1) {
        float arc = min(freeAmt * 2.4, 3.8);
        float lift = 0.20 * (1.0 - cos(arc)) + 0.13 * freeAmt;
        float flutter = tear.z * (6.0 - x * 2.0);
        float ribbon = p.y - seamY;
        p.y += lift + tear.z * (2.45 + 0.72 * x) + ribbon * (cos(flutter) - 1.0);
        p.x += tear.y * (0.10 * freeAmt + 1.7 * tear.z);
        p.z += tear.y * (0.21 * sin(arc) + 0.18 * freeAmt + 0.48 * tear.z + ribbon * sin(flutter));
    } else {
        float lipStart = (useTripo != 0) ? 0.28 : 0.32;
        float lipEnd = (useTripo != 0) ? 0.73 : 0.78;
        float ax = min(1.0, abs(x));
        float ax2 = ax * ax;
        float lip = loose * smoothstep(lipStart, lipEnd, st.y) * (1.0 - ax2 * ax2);
        p.y -= lip * (0.030 + 0.075 * side * tear.y);
        p.z += side * lip * (0.085 + 0.28 * tear.w);
        p.x *= 1.0 - 0.085 * lip * tear.w;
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

vec3 deformEarphone(vec3 p0, float cableMask) {
    vec3 p = p0;
    // Smooth L/R branch blend (0=left earbud & stem, 1=right earbud & stem, 0.5=center bottom loop).
    float rightMix = smoothstep(-0.32, 0.32, p0.x);
    float leftMix = 1.0 - rightMix;
    float upperMask = smoothstep(-0.78, 0.32, p0.y);
    float earMask = smoothstep(-0.22, 0.56, p0.y);

    // 1. Independent Left / Right earbud swing, tilt around neck pivot, and stretch.
    vec2 lRel = p.xy - vec2(-0.54, 0.42);
    float lAng = hpLeftFlex.w * earMask * leftMix;
    float lcs = cos(lAng), lsn = sin(lAng);
    vec2 lRot = vec2(lcs * lRel.x - lsn * lRel.y, lsn * lRel.x + lcs * lRel.y) + vec2(-0.54, 0.42);
    p.xy = mix(p.xy, lRot, leftMix * earMask);

    vec2 rRel = p.xy - vec2(0.54, 0.42);
    float rAng = hpRightFlex.w * earMask * rightMix;
    float rcs = cos(rAng), rsn = sin(rAng);
    vec2 rRot = vec2(rcs * rRel.x - rsn * rRel.y, rsn * rRel.x + rcs * rRel.y) + vec2(0.54, 0.42);
    p.xy = mix(p.xy, rRot, rightMix * earMask);

    vec3 branchDelta = mix(hpLeftFlex.xyz, hpRightFlex.xyz, rightMix);
    p += branchDelta * upperMask;

    // 2. Elastic spread/pinch across both earbuds and stems.
    p.x += p0.x * hpBodyFlex.w * (0.28 + 0.72 * upperMask);

    // 3. Whole-body soft bow/S-curve bend & helical torsional twist along Y.
    float bendProfile = (p0.y + 0.15) * (p0.y + 0.15) * 0.55 + 0.18 * sin(p0.y * 2.8);
    p.x += hpBodyFlex.x * bendProfile;
    p.z += hpBodyFlex.y * bendProfile;
    float twistAng = hpBodyFlex.z * (p0.y + 0.35);
    float tcs = cos(twistAng), tsn = sin(twistAng);
    p.xz = mat2(tcs, -tsn, tsn, tcs) * p.xz;

    // 4. Curved flexible bottom braided loop & 3.5mm jack whip.
    if (cableMask > 0.005) {
        float w = cableMask * cableMask;
        float arcWave = sin(p0.x * 2.4) * 0.18;
        p += cableWhip * w;
        p.y += cableWhip.x * arcWave * w;
        p.z += cableWhip.y * arcWave * w * 0.75;
    }
    return p;
}

void main() {
    vec3 p = point;
    vec3 n = normal;
    origPos = point;

    if (part < 2 && tear.x > -1.0) {
        float s = (useTripo != 0) ? (point.z < 0.0 ? -1.0 : 1.0) : (n.z < 0.0 ? -1.0 : 1.0);
        if (useTripo != 0) {
            vec3 baseP = bendPouch(point, point.xy, s);
            vec3 upRef = abs(normal.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
            vec3 t1 = normalize(cross(upRef, normal));
            vec3 t2 = cross(normal, t1);
            float eps = 0.004;
            vec3 p1 = point + t1 * eps;
            vec3 p2 = point + t2 * eps;
            vec3 d1 = bendPouch(p1, p1.xy, s) - baseP;
            vec3 d2 = bendPouch(p2, p2.xy, s) - baseP;
            vec3 cn = cross(d1, d2);
            p = baseP;
            if (dot(cn, cn) > 1e-10) n = normalize(cn);
        } else {
            float safeNz = abs(n.z) < 0.08 ? s * 0.08 : n.z;
            vec3 dx = vec3(0.0025, 0.0, -0.0025 * n.x / safeNz);
            vec3 dy = vec3(0.0, 0.0025, -0.0025 * n.y / safeNz);
            p = bendPouch(point, pattern, s);
            vec3 a = bendPouch(point + dx, pattern + dx.xy, s) - p;
            vec3 b = bendPouch(point + dy, pattern + dy.xy, s) - p;
            vec3 cn = cross(a, b) * s;
            if (dot(cn, cn) > 1e-10) n = cn;
        }
    }

    float cableMask = 0.0;
    if (part == 2) {
        cableMask = (useTripo != 0) ? smoothstep(0.32, -0.95, point.y) : pattern.y;
        bool hasFlex = (dot(hpLeftFlex, hpLeftFlex) + dot(hpRightFlex, hpRightFlex) +
            dot(hpBodyFlex, hpBodyFlex) + dot(cableWhip, cableWhip)) > 1e-6;
        if (useTripo != 0 && hasFlex) {
            vec3 baseP = deformEarphone(point, cableMask);
            vec3 upRef = abs(normal.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
            vec3 t1 = normalize(cross(upRef, normal));
            vec3 t2 = cross(normal, t1);
            float eps = 0.005;
            vec3 p1 = point + t1 * eps;
            vec3 p2 = point + t2 * eps;
            float cm1 = smoothstep(0.32, -0.95, p1.y);
            float cm2 = smoothstep(0.32, -0.95, p2.y);
            vec3 cn = cross(deformEarphone(p1, cm1) - baseP, deformEarphone(p2, cm2) - baseP);
            p = baseP;
            if (dot(cn, cn) > 1e-10) n = normalize(cn);
        } else if (cableMask > 0.005) {
            float w = cableMask * cableMask;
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
        if (useTripo != 0) {
            p *= max(0.001, morph.y);
        } else if (pattern.y > 0.5) {
            p *= max(0.001, morph.y);
        } else {
            p *= mix(0.76, 1.0, morph.z);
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
    if (part == 2 && cableMask > 0.005 && floorY > 0.0 && morph.x < 0.05) {
        float screenY = object.y - camera.y;
        if (screenY > floorY - 3.0) {
            camera.y = object.y - (floorY - 3.0);
        }
    }

    V = vec3(0.0, 0.0, screen.z) - camera;
    N = dot(n, n) > 1e-10 ? normalize(n) : vec3(0.0, 0.0, 1.0);
    uv = pattern;
    vec2 center = vec2(1.0, -1.0) * (2.0 * object.xy / screen.xy - 1.0);
    float w = max(0.1, 1.0 - camera.z / screen.z);
    gl_Position = vec4(center * w + camera.xy * 2.0 / screen.xy, -camera.z * 2.0 / screen.z, w);
}
"""

    const val FRAGMENT = """#version 300 es
precision highp float;
in vec3 N, V, local, origPos;
in vec2 uv;

uniform highp int part;
uniform highp int useTripo;
uniform float illumination;
uniform sampler2D albedoMap;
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

vec3 satinMedallion(vec3 shell, vec3 n, vec2 coord) {
    vec2 st = (coord - stamp.xy) * vec2(1.0, -1.0) / stamp.z + 0.5;
    if (origPos.z < 0.0 || dot(n, rotation[2]) <= 0.0 || any(greaterThan(abs(st - 0.5), vec2(0.5)))) return shell;
    float mark = texture(printMap, st).a;
    float diff = max(0.0, dot(n, normalize(vec3(-0.48, 0.76, 0.58))));
    vec3 brushed = vec3(0.84, 0.87, 0.94) + 0.20 * diff;
    return mix(shell, brushed, 0.82 * mark);
}

vec3 tripoHolographicPouch(vec3 n, vec3 v) {
    // Inside dark metallic foil lining revealed as the tear strip rips away.
    if (!gl_FrontFacing && tear.x > -0.99) {
        vec3 ni = -n;
        float reflI = studio(reflect(-v, ni));
        return vec3(0.036, 0.040, 0.052) + vec3(0.08, 0.09, 0.12) * (0.4 + 0.6 * reflI);
    }

    vec3 albedo = texture(albedoMap, uv).rgb;
    vec3 r = reflect(-v, n);
    float refl = studio(r);
    float facing = clamp(dot(n, v), 0.0, 1.0);
    float fresnel = pow(max(0.0001, 1.0 - facing), 2.2);
    vec3 key = normalize(vec3(-0.40, 0.72, 0.64));
    float diff = max(0.0, dot(n, key));
    float spec = pow(max(0.0001, dot(n, normalize(key + v))), 26.0);

    // Live view-dependent holographic thin-film rainbow sheen gliding across foil crinkles.
    float phase = fresnel * 1.35 + refl * 0.62 + origPos.x * 0.36 + origPos.y * 0.24 + r.x * 0.32;
    vec3 rainbow = 0.58 + 0.42 * cos(6.28318 * (phase + vec3(0.0, 0.33, 0.67)));
    vec3 foil = albedo * (0.48 + 0.58 * diff + 0.38 * refl);
    foil += rainbow * refl * (0.20 + 0.26 * fresnel);
    foil += vec3(0.92, 0.96, 1.0) * (spec * 0.48 + fresnel * 0.26);

    // Crisp specular line right along the tear seam groove.
    if (part == 0) {
        float seamGlow = band(origPos.y - 0.730, 0.012, 0.014);
        float intact = step(tear.x, origPos.x * tear.y);
        foil = mix(foil, vec3(0.84, 0.89, 0.98) + 0.2 * rainbow, seamGlow * 0.42 * intact);
        foil = satinMedallion(foil, n, origPos.xy);
    }
    return clamp(foil, 0.02, 1.0);
}

vec3 tripoEarphonesMaterial(vec3 n, vec3 v) {
    vec3 albedo = texture(albedoMap, uv).rgb;
    vec3 r = reflect(-v, n);
    float refl = studio(r);
    float facing = clamp(dot(n, v), 0.0, 1.0);
    float fresnel = pow(max(0.0001, 1.0 - facing), 2.4);
    vec3 key = normalize(vec3(-0.44, 0.74, 0.62));
    float diff = max(0.0, dot(n, key));
    float spec = pow(max(0.0001, dot(n, normalize(key + v))), 30.0);

    float luma = dot(albedo, vec3(0.299, 0.587, 0.114));
    float metalMask = smoothstep(0.18, 0.56, luma);
    float goldHint = clamp((albedo.r - albedo.b) * 3.8, 0.0, 1.0) * metalMask;

    // Satin matte-black silicone tips vs gleaming brushed chrome housing & braided wire.
    vec3 matte = albedo * (0.42 + 0.68 * diff) + vec3(0.24, 0.26, 0.30) * fresnel + vec3(0.16) * spec;
    vec3 metal = albedo * (0.46 + 0.64 * refl + 0.28 * diff) + vec3(0.62, 0.65, 0.71) * spec +
        vec3(0.38, 0.40, 0.46) * fresnel;
    metal = mix(metal, metal * vec3(1.18, 1.06, 0.78) + vec3(0.25, 0.20, 0.08) * spec, goldHint * 0.65);

    vec3 outCol = mix(matte, metal, metalMask);
    // Bright edge separation on pure AMOLED black background.
    outCol += vec3(0.32, 0.35, 0.42) * fresnel * 0.42;

    float glowBoost = smoothstep(0.08, 0.95, morph.x);
    outCol = mix(outCol, vec3(0.95, 0.97, 1.0), glowBoost * 0.80);
    return clamp(outCol * illumination, 0.0, 1.0);
}

vec3 tripoLogoMaterial(vec3 n, vec3 v) {
    vec3 albedo = texture(albedoMap, uv).rgb;
    vec3 r = reflect(-v, n);
    float refl = studio(r);
    float facing = clamp(dot(n, v), 0.0, 1.0);
    float fresnel = pow(max(0.0001, 1.0 - facing), 2.3);
    vec3 key = normalize(vec3(-0.42, 0.78, 0.60));
    float diff = max(0.0, dot(n, key));
    float spec = pow(max(0.0001, dot(n, normalize(key + v))), 34.0);
    float sheenBand = band(local.x * 0.8 + local.y * 0.6 - (-1.4 + 2.8 * morph.w), 0.14, 0.24) *
        smoothstep(0.01, 0.25, morph.w) * (1.0 - smoothstep(0.78, 1.0, morph.w));

    // Forged polished sterling silver compass star with crisp facet contrast.
    vec3 silver = mix(vec3(0.42, 0.45, 0.50), vec3(0.96, 0.97, 1.0), clamp(0.24 + 0.54 * diff + 0.48 * refl, 0.0, 1.0));
    vec3 base = mix(silver, silver * (0.68 + 0.52 * albedo), 0.55);
    base += vec3(0.48, 0.50, 0.56) * spec + vec3(0.32, 0.35, 0.42) * fresnel;
    base += sheenBand * vec3(0.50, 0.52, 0.58);
    return clamp(base, 0.0, 1.0);
}

// Procedural fallback materials (used only if packed assets are unavailable).
vec3 proceduralPouch(vec3 n, vec3 v) {
    float facing = dot(n, v);
    if (facing < 0.0) {
        float wallLight = 0.025 + 0.065 * abs(n.y) + 0.03 * max(0.0, uv.y);
        return vec3(wallLight * 0.92, wallLight * 0.96, wallLight * 1.12);
    }
    vec3 r = reflect(-v, n);
    float refl = studio(r);
    float fresnel = pow(max(0.0001, 1.0 - clamp(facing, 0.0, 1.0)), 2.4);
    float phase = fresnel * 1.3 + refl * 0.6 + uv.x * 0.3 + uv.y * 0.25;
    vec3 rainbow = 0.58 + 0.42 * cos(6.28318 * (phase + vec3(0.0, 0.33, 0.67)));
    vec3 col = rainbow * (0.35 + 0.55 * refl) + vec3(0.3, 0.32, 0.38) * fresnel;
    if (part == 0) col = satinMedallion(col, n, uv);
    return clamp(col, 0.02, 1.0);
}

vec3 proceduralHeadphones(vec3 n, vec3 v) {
    float facing = clamp(dot(n, v), 0.0, 1.0);
    float refl = studio(reflect(-v, n));
    vec3 outCol = vec3(0.35, 0.37, 0.42) + 0.45 * refl + 0.25 * pow(max(0.0001, 1.0 - facing), 2.5);
    outCol = mix(outCol, vec3(0.95, 0.97, 1.0), smoothstep(0.08, 0.95, morph.x) * 0.78);
    return clamp(outCol * illumination, 0.0, 1.0);
}

vec3 proceduralStar(vec3 n, vec3 v) {
    float refl = studio(reflect(-v, n));
    return clamp(vec3(0.45, 0.47, 0.52) + 0.55 * refl, 0.0, 1.0);
}

void main() {
    vec3 n = normalize(N);
    vec3 v = normalize(V);
    if (useTripo != 0) {
        if (part < 2) {
            color = vec4(tripoHolographicPouch(n, v), 1.0);
        } else if (part == 2) {
            color = vec4(tripoEarphonesMaterial(n, v), hpAlpha);
        } else {
            color = vec4(tripoLogoMaterial(n, v), starAlpha);
        }
    } else {
        if (part < 2) {
            color = vec4(proceduralPouch(n, v), 1.0);
        } else if (part == 2) {
            color = vec4(proceduralHeadphones(n, v), hpAlpha);
        } else {
            color = vec4(proceduralStar(n, v), starAlpha);
        }
    }
}
"""

    const val QUAD = """#version 300 es
uniform vec2 screen;
uniform vec4 rect;
out vec2 uv;
void main() {
    uv = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0 - 1.0;
    vec2 xy = (rect.xy + uv * rect.zw) / screen;
    gl_Position = vec4(2.0 * xy.x - 1.0, 1.0 - 2.0 * xy.y, 0.0, 1.0);
}
"""

    const val OVERLAY = """#version 300 es
precision highp float;
in vec2 uv;
uniform float pulse;
uniform vec3 floorLight;   // pool strength, contact shadow center u, inverse width
uniform vec3 dotColor;     // luminous pull dot color
out vec4 color;
void main() {
    float d = length(uv);
    if (pulse > 2.0) {
        // Soft optical silver-white core flash & compass star jewel glow.
        float s = pulse - 2.0;
        float halo = exp(-d * d * 7.5) * 0.92 + exp(-d * d * 24.0) * 0.85;
        vec3 rgb = vec3(0.95, 0.97, 1.0) * halo * s;
        color = vec4(rgb, clamp(halo * s, 0.0, 1.0));
    } else if (pulse < 0.0) {
        // Studio floor light pool + tight dynamic contact shadow beneath earphones on bounce.
        float pool = max(0.0, exp(-4.4 * d * d) - 0.012);
        vec2 contact = vec2((uv.x - floorLight.y) * floorLight.z, uv.y * 7.2);
        float occlusion = exp(-dot(contact, contact)) * (-pulse - 1.0);
        vec3 rgb = vec3(0.24, 0.27, 0.34) * pool * (1.0 - occlusion * 0.78) * floorLight.x;
        color = vec4(rgb, 1.0);
    } else {
        // Luminous pulsing pearl-silver tear dot with concentric expanding ripple ring.
        float r = 2.0 * d;
        float aa = max(0.002, fwidth(r));
        float radius = 0.295 + 0.032 * sin(6.28318 * pulse);
        float ink = 1.0 - smoothstep(radius - aa, radius + aa, r);
        float edge = 1.0 - smoothstep(radius + 0.07 - aa, radius + 0.07 + aa, r);
        float ripple = 1.0 - smoothstep(0.015, 0.015 + max(0.002, fwidth(d)), abs(d - 0.20 - 0.72 * pulse));
        float gr = max(0.0, r - radius) / 0.38;
        float glow = exp(-(gr * gr)) * (0.68 + 0.22 * sin(6.28318 * pulse)) *
            (1.0 - smoothstep(0.84, 1.0, r));
        float ring = max(edge, ripple * (1.0 - pulse) * 0.88);
        vec3 rgb = edge > 0.0 ? mix(vec3(0.58, 0.65, 0.78), dotColor, ink) : mix(dotColor, vec3(1.0), 0.3);
        color = vec4(rgb, max(ring, glow * 0.78));
    }
}
"""
}
