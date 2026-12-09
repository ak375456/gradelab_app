package com.aftab.gradelab.editor

// Port of GradeLab's Metal timeline transition functions, using the same top-left UVs and style IDs.
internal const val TimelineTransitionShader = """
const float PI = 3.14159265359;
uniform float uTransitionWhite;

float easeTransition(float t) {
    return t * t * (3.0 - 2.0 * t);
}

float transitionSquare(float value) { return value * value; }

float transitionHash(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

TRANSITION_SAMPLER

vec4 directionalBlur(vec4 tile, vec2 uv, vec2 direction, float amount) {
    vec4 sum = vec4(0.0);
    for (int tap = 0; tap < 9; ++tap) {
        float offset = (float(tap) / 8.0 - 0.5) * amount;
        sum += transitionSample(tile, uv + direction * offset);
    }
    return sum / 9.0;
}

vec2 rotateTransitionUV(vec2 uv, float angle, float scale, float aspect) {
    vec2 p = uv - 0.5;
    p.x *= aspect;
    float c = cos(angle), s = sin(angle);
    p = vec2(c * p.x - s * p.y, s * p.x + c * p.y) / max(scale, 0.001);
    return vec2(p.x / aspect, p.y) + 0.5;
}

vec4 transitionEdgeGlow(vec4 color, float distance, float width, float amount) {
    float glow = 1.0 - smoothstep(0.0, width, abs(distance));
    color.rgb = mix(color.rgb, vec3(uTransitionWhite * max(color.a, 0.001)), glow * amount);
    return color;
}

vec4 renderTimelineTransition(vec2 uv, float p, int effect, float aspect) {
    vec4 a = transitionSample(uTile, uv);
    if (p <= 0.0) return a;
    vec4 b = transitionSample(uNextTile, uv);
    if (p >= 1.0) return b;
    float e = easeTransition(p);
    if (effect == 0) { // Cross dissolve
        return mix(a, b, e);
    }
    if (effect == 1) { // Dip to black
        float side = p < 0.5 ? p * 2.0 : (p - 0.5) * 2.0;
        return p < 0.5 ? mix(a, vec4(0, 0, 0, max(a.a, b.a)), easeTransition(side))
                       : mix(vec4(0, 0, 0, max(a.a, b.a)), b, easeTransition(side));
    }
    if (effect == 2) { // Dip to white
        float side = p < 0.5 ? p * 2.0 : (p - 0.5) * 2.0;
        float alpha = max(a.a, b.a);
        vec4 white = vec4(vec3(uTransitionWhite * alpha), alpha);
        return p < 0.5 ? mix(a, white, easeTransition(side)) : mix(white, b, easeTransition(side));
    }
    if (effect == 3) { // Slide left: incoming lays over outgoing
        return mix(a, transitionSample(uNextTile, uv - vec2(1.0 - e, 0)),
                   step(1.0 - e, uv.x));
    }
    if (effect == 4) {
        return mix(a, transitionSample(uNextTile, uv + vec2(1.0 - e, 0)),
                   step(uv.x, e));
    }
    if (effect == 5) {
        return mix(a, transitionSample(uNextTile, uv - vec2(0, 1.0 - e)),
                   step(1.0 - e, uv.y));
    }
    if (effect == 6) {
        return mix(a, transitionSample(uNextTile, uv + vec2(0, 1.0 - e)),
                   step(uv.y, e));
    }
    if (effect == 7) { // Push left
        vec4 first = transitionSample(uTile, uv + vec2(e, 0));
        vec4 second = transitionSample(uNextTile, uv - vec2(1.0 - e, 0));
        return uv.x < 1.0 - e ? first : second;
    }
    if (effect == 8) { // Zoom in
        vec2 auv = (uv - 0.5) / (1.0 + 0.16 * e) + 0.5;
        vec2 buv = (uv - 0.5) / (0.92 + 0.08 * e) + 0.5;
        return mix(transitionSample(uTile, auv), transitionSample(uNextTile, buv), e);
    }
    if (effect == 9) { // Zoom out
        vec2 auv = (uv - 0.5) / (1.0 - 0.08 * e) + 0.5;
        vec2 buv = (uv - 0.5) / (1.16 - 0.16 * e) + 0.5;
        return mix(transitionSample(uTile, auv), transitionSample(uNextTile, buv), e);
    }
    if (effect == 10) { // Blur dissolve
        float blur = sin(p * PI) * 0.035;
        vec4 first = directionalBlur(uTile, uv, vec2(1, 0), blur);
        vec4 second = directionalBlur(uNextTile, uv, vec2(0, 1), blur);
        return mix(first, second, e);
    }
    if (effect == 11) { // Whip pan left
        float velocity = sin(p * PI);
        vec4 first = directionalBlur(uTile, uv + vec2(e, 0), vec2(1, 0), 0.10 * velocity);
        vec4 second = directionalBlur(uNextTile, uv - vec2(1.0 - e, 0), vec2(1, 0), 0.10 * velocity);
        return uv.x < 1.0 - e ? first : second;
    }
    if (effect == 12) { // Whip pan right
        float velocity = sin(p * PI);
        vec4 first = directionalBlur(uTile, uv - vec2(e, 0), vec2(1, 0), 0.10 * velocity);
        vec4 second = directionalBlur(uNextTile, uv + vec2(1.0 - e, 0), vec2(1, 0), 0.10 * velocity);
        return uv.x > e ? first : second;
    }
    if (effect == 13) { // Controlled spin
        float angle = sin(p * PI) * 0.32;
        float scale = 1.0 + sin(p * PI) * 0.08;
        vec2 auv = rotateTransitionUV(uv, angle, scale, aspect);
        vec2 buv = rotateTransitionUV(uv, angle - 0.32 * (1.0 - p), scale, aspect);
        return mix(transitionSample(uTile, auv), transitionSample(uNextTile, buv), e);
    }
    if (effect == 14) { // Flash
        float flash = exp(-transitionSquare((p - 0.5) / 0.13));
        vec4 mixed = mix(a, b, e);
        mixed.rgb = mix(mixed.rgb, vec3(uTransitionWhite * max(mixed.a, 0.001)), flash * 0.92);
        return mixed;
    }
    if (effect == 15) { // Feathered wipe left
        float reveal = 1.0 - smoothstep(e - 0.025, e + 0.025, uv.x);
        return transitionEdgeGlow(mix(a, b, reveal), uv.x - e, 0.032, 0.18);
    }
    if (effect == 16) { // Feathered wipe right
        float reveal = smoothstep(1.0 - e - 0.025, 1.0 - e + 0.025, uv.x);
        return transitionEdgeGlow(mix(a, b, reveal), uv.x - (1.0 - e), 0.032, 0.18);
    }
    if (effect == 17) { // Feathered wipe up
        float reveal = smoothstep(1.0 - e - 0.025, 1.0 - e + 0.025, uv.y);
        return transitionEdgeGlow(mix(a, b, reveal), uv.y - (1.0 - e), 0.032, 0.18);
    }
    if (effect == 18) { // Feathered wipe down
        float reveal = 1.0 - smoothstep(e - 0.025, e + 0.025, uv.y);
        return transitionEdgeGlow(mix(a, b, reveal), uv.y - e, 0.032, 0.18);
    }
    if (effect == 19) { // Iris reveal
        vec2 point = uv - 0.5; point.x *= aspect;
        float radius = e * sqrt(0.25 * aspect * aspect + 0.25);
        float reveal = 1.0 - smoothstep(radius - 0.025, radius + 0.025, length(point));
        return transitionEdgeGlow(mix(a, b, reveal), length(point) - radius, 0.034, 0.16);
    }
    if (effect == 20) { // Clock wipe
        float angle = (atan(uv.x - 0.5, uv.y - 0.5) + PI) / (2.0 * PI);
        float reveal = 1.0 - smoothstep(e - 0.015, e + 0.015, angle);
        float edgeDistance = min(abs(angle - e), 1.0 - abs(angle - e));
        return transitionEdgeGlow(mix(a, b, reveal), edgeDistance, 0.018, 0.16);
    }
    if (effect == 21) { // Horizontal split from centre
        float distance = abs(uv.y - 0.5);
        float reveal = 1.0 - smoothstep(e * 0.5 - 0.02, e * 0.5 + 0.02, distance);
        return transitionEdgeGlow(mix(a, b, reveal), distance - e * 0.5, 0.026, 0.18);
    }
    if (effect == 22) { // Vertical split from centre
        float distance = abs(uv.x - 0.5);
        float reveal = 1.0 - smoothstep(e * 0.5 - 0.02, e * 0.5 + 0.02, distance);
        return transitionEdgeGlow(mix(a, b, reveal), distance - e * 0.5, 0.026, 0.18);
    }
    if (effect == 23) { // Controlled warm film burn
        vec4 mixed = mix(a, b, e);
        float flare = exp(-transitionSquare((p - 0.52) / 0.19));
        float edge = smoothstep(0.0, 0.32, uv.x + uv.y * 0.35 + p - 0.55);
        vec3 tint = vec3(1.0, 0.30, 0.035);
        if (uTransitionWhite < 1.0) tint = TO_2020 * decodeSrgbLight(tint);
        vec3 burn = tint * (uTransitionWhite * max(mixed.a, 0.001));
        mixed.rgb = mix(mixed.rgb, burn, flare * edge * 0.78);
        return mixed;
    }
    if (effect == 24) { // Subtle RGB split
        float offset = sin(p * PI) * 0.018;
        vec4 baseMix = mix(a, b, e);
        vec4 redMix = mix(transitionSample(uTile, uv + vec2(offset, 0)),
                            transitionSample(uNextTile, uv + vec2(offset, 0)), e);
        vec4 blueMix = mix(transitionSample(uTile, uv - vec2(offset, 0)),
                             transitionSample(uNextTile, uv - vec2(offset, 0)), e);
        baseMix.r = redMix.r; baseMix.b = blueMix.b;
        return baseMix;
    }
    if (effect == 25) { // Soft light dissolve
        vec4 mixed = mix(a, b, e);
        float lift = sin(p * PI) * 0.30;
        mixed.rgb = mix(mixed.rgb, vec3(uTransitionWhite * max(mixed.a, 0.001)), lift);
        return mixed;
    }
    if (effect == 26) { // Restrained digital glitch
        float band = floor(uv.y * 28.0);
        float jitter = (transitionHash(vec2(band, floor(p * 18.0))) - 0.5) * 0.08 * sin(p * PI);
        float stepped = clamp(e + (transitionHash(vec2(band, 7.0)) - 0.5) * 0.14, 0.0, 1.0);
        return mix(transitionSample(uTile, uv + vec2(jitter, 0)),
                   transitionSample(uNextTile, uv - vec2(jitter, 0)), stepped);
    }
    if (effect == 27) { // Soft diagonal wipe from the upper-left corner
        float axis = (uv.x + uv.y) * 0.5;
        float reveal = 1.0 - smoothstep(e - 0.025, e + 0.025, axis);
        return transitionEdgeGlow(mix(a, b, reveal), axis - e, 0.032, 0.20);
    }
    if (effect == 28) { // Diamond reveal from the centre
        vec2 point = uv - 0.5; point.x *= aspect;
        float distance = abs(point.x) + abs(point.y);
        float radius = e * (0.5 * aspect + 0.5);
        float reveal = 1.0 - smoothstep(radius - 0.025, radius + 0.025, distance);
        return transitionEdgeGlow(mix(a, b, reveal), distance - radius, 0.034, 0.20);
    }
    if (effect == 29) { // Horizontal venetian blinds
        float stripe = fract(uv.y * 8.0);
        float reveal = 1.0 - smoothstep(e - 0.035, e + 0.035, stripe);
        return transitionEdgeGlow(mix(a, b, reveal), stripe - e, 0.042, 0.16);
    }
    if (effect == 30) { // Vertical venetian blinds
        float stripe = fract(uv.x * 10.0);
        float reveal = 1.0 - smoothstep(e - 0.035, e + 0.035, stripe);
        return transitionEdgeGlow(mix(a, b, reveal), stripe - e, 0.042, 0.16);
    }
    if (effect == 31) { // Alternating checkerboard dissolve
        vec2 cell = floor(uv * vec2(10.0, 8.0));
        float phase = mod(cell.x + cell.y, 2.0) * 0.16;
        float local = clamp((e - phase) / 0.84, 0.0, 1.0);
        float reveal = smoothstep(0.0, 1.0, local);
        vec4 mixed = mix(a, b, reveal);
        mixed.rgb = mix(mixed.rgb, vec3(uTransitionWhite * max(mixed.a, 0.001)), sin(local * PI) * 0.12);
        return mixed;
    }
    if (effect == 32) { // Pixelate through the edit
        float strength = sin(p * PI);
        vec2 fineGrid = vec2(720.0 * max(aspect, 1.0), 720.0);
        vec2 grid = mix(fineGrid, vec2(24.0 * max(aspect, 1.0), 24.0), strength);
        vec2 pixelUV = (floor(uv * grid) + 0.5) / grid;
        return mix(transitionSample(uTile, pixelUV), transitionSample(uNextTile, pixelUV), e);
    }
    if (effect == 33) { // Concentric water ripple
        vec2 point = uv - 0.5;
        point.x *= aspect;
        float distance = length(point);
        vec2 direction = point / max(distance, 0.001);
        direction.x /= max(aspect, 0.001);
        vec2 offset = direction * sin(distance * 48.0 - p * 10.0) * 0.018 * sin(p * PI);
        return mix(transitionSample(uTile, uv + offset * (1.0 - e)),
                   transitionSample(uNextTile, uv - offset * e), e);
    }
    if (effect == 34) { // Flowing horizontal wave
        float wave = sin((uv.y * 7.0 + p * 2.0) * 2.0 * PI) * 0.028 * sin(p * PI);
        return mix(transitionSample(uTile, uv + vec2(wave * (1.0 - e), 0)),
                   transitionSample(uNextTile, uv - vec2(wave * e, 0)), e);
    }
    if (effect == 35) { // Horizontal squeeze through the centre
        float firstScale = 1.0 - 0.36 * e;
        float secondScale = 0.64 + 0.36 * e;
        vec2 firstUV = vec2((uv.x - 0.5) / firstScale + 0.5, uv.y);
        vec2 secondUV = vec2((uv.x - 0.5) / secondScale + 0.5, uv.y);
        return mix(transitionSample(uTile, firstUV), transitionSample(uNextTile, secondUV), e);
    }
    if (effect == 36) { // Radial cross zoom with a light two-tap trail
        vec2 trail = (uv - 0.5) * 0.14 * sin(p * PI);
        vec4 first = (a + transitionSample(uTile, uv - trail)) * 0.5;
        vec4 second = (b + transitionSample(uNextTile, uv + trail)) * 0.5;
        return mix(first, second, e);
    }
    if (effect == 37) { // Incoming frame settles with a restrained overshoot
        float q = p - 1.0;
        float settle = 1.0 + 2.70158 * q * q * q + 1.70158 * q * q;
        float edge = 1.0 - settle;
        float reveal = smoothstep(edge - 0.012, edge + 0.012, uv.y);
        return mix(a, transitionSample(uNextTile, uv - vec2(0, edge)), reveal);
    }
    if (effect == 38) { // Fine-grained organic noise dissolve
        vec2 cell = floor(uv * vec2(160.0 * max(aspect, 1.0), 160.0));
        float noise = transitionHash(cell);
        float reveal = smoothstep(noise - 0.08, noise + 0.08, e);
        float energy = sin(p * PI);
        float band = floor(uv.y * 90.0);
        float jitter = (transitionHash(vec2(band, floor(p * 36.0))) - 0.5) * 0.055 * energy;
        vec4 mixed = mix(transitionSample(uTile, uv + vec2(jitter, 0)),
                           transitionSample(uNextTile, uv - vec2(jitter, 0)), reveal);
        float staticNoise = (transitionHash(cell + floor(p * 48.0)) - 0.5) * 0.24 * energy;
        mixed.rgb += staticNoise * max(mixed.a, 0.001);
        return mixed;
    }
    if (effect == 39) { // Radial chromatic prism
        float energy = sin(p * PI);
        vec2 point = uv - 0.5;
        float distance = length(point);
        vec2 direction = point / max(distance, 0.001);
        vec2 split = direction * 0.038 * energy;
        vec4 mixed = mix(a, b, e);
        vec4 red = mix(transitionSample(uTile, uv + split),
                         transitionSample(uNextTile, uv + split), e);
        vec4 blue = mix(transitionSample(uTile, uv - split),
                          transitionSample(uNextTile, uv - split), e);
        mixed.r = red.r; mixed.b = blue.b;
        return mixed;
    }
    if (effect == 40) { // Animated barrel/pincushion lens warp
        float energy = sin(p * PI);
        vec2 point = uv - 0.5; point.x *= aspect;
        float radius2 = dot(point, point);
        vec2 firstPoint = point * (1.0 + radius2 * 0.62 * energy);
        vec2 secondPoint = point * (1.0 - radius2 * 0.34 * energy);
        firstPoint.x /= max(aspect, 0.001);
        secondPoint.x /= max(aspect, 0.001);
        return mix(transitionSample(uTile, firstPoint + 0.5),
                   transitionSample(uNextTile, secondPoint + 0.5), e);
    }
    if (effect == 41) { // Mirrored kaleidoscope at the midpoint
        float energy = sin(p * PI);
        vec2 mirrored = abs(fract((uv - 0.5) * 3.0 + 0.5) * 2.0 - 1.0);
        vec2 effectUV = mix(uv, mirrored, energy * 0.88);
        return mix(transitionSample(uTile, effectUV),
                   transitionSample(uNextTile, effectUV), e);
    }
    if (effect == 42) { // Multi-axis liquid displacement
        float energy = sin(p * PI);
        float flowX = sin((uv.y * 5.0 + p * 1.7) * 2.0 * PI);
        float flowY = cos((uv.x * 4.0 - p * 1.3) * 2.0 * PI);
        vec2 offset = vec2(flowX * 0.040, flowY * 0.024) * energy;
        float organic = sin((uv.x * 3.0 + uv.y * 4.0 + p) * 2.0 * PI) * 0.13 * energy;
        float reveal = smoothstep(0.0, 1.0, clamp(e + organic, 0.0, 1.0));
        return mix(transitionSample(uTile, uv + offset * (1.0 - e)),
                   transitionSample(uNextTile, uv - offset * e), reveal);
    }
    if (effect == 43) { // Centre-weighted vortex
        float energy = sin(p * PI);
        vec2 point = uv - 0.5; point.x *= aspect;
        float reach = 1.0 - smoothstep(0.08, 0.78, length(point));
        float angle = energy * reach * 1.55;
        return mix(transitionSample(uTile, rotateTransitionUV(uv, angle, 1.0, aspect)),
                   transitionSample(uNextTile, rotateTransitionUV(uv, -angle, 1.0, aspect)), e);
    }
    if (effect == 44) { // Dimensional page-turn style fold
        float fold = e;
        float signedEdge = uv.x - fold;
        float curl = exp(-transitionSquare(signedEdge / 0.13)) * sin(p * PI);
        vec2 outgoingUV = uv + vec2(curl * 0.065, curl * (uv.y - 0.5) * 0.035);
        float reveal = 1.0 - smoothstep(-0.018, 0.018, signedEdge);
        vec4 mixed = mix(transitionSample(uTile, outgoingUV), b, reveal);
        float shadow = exp(-transitionSquare(signedEdge / 0.055)) * sin(p * PI);
        mixed.rgb *= 1.0 - shadow * 0.28;
        return transitionEdgeGlow(mixed, signedEdge, 0.018, 0.32);
    }
    return mix(a, b, e);
}
"""
