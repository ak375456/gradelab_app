package com.aftab.gradelab.editor

internal const val RetimeMotionShader = """
    precision highp float;
    uniform sampler2D uFrame, uNext, uForward, uBackward;
    uniform vec2 uFrameSize, uFieldSize;
    uniform float uTime, uMotionEnabled;
    varying vec2 vCoordinate;
    void main() {
        if (uTime < 0.0) {
            gl_FragColor = texture2D(uFrame, vCoordinate);
            return;
        }
        if (uMotionEnabled < 0.5) {
            gl_FragColor = mix(texture2D(uFrame, vCoordinate), texture2D(uNext, vCoordinate), uTime);
            return;
        }
        vec2 fieldUv = vCoordinate * uFrameSize / uFieldSize;
        vec3 f = texture2D(uForward, fieldUv).rgb;
        vec3 b = texture2D(uBackward, fieldUv).rgb;
        vec2 d = 255.0 * f.rg - 128.0;
        vec2 e = 255.0 * b.rg - 128.0;
        vec3 first = texture2D(uFrame, vCoordinate - uTime * d / uFrameSize).rgb;
        vec3 next = texture2D(uNext, vCoordinate - (1.0 - uTime) * e / uFrameSize).rgb;
        float t = uTime;
        vec2 disagreement = abs(d + e);
        if (disagreement.x + disagreement.y > 12.0) {
            float a = f.b * (1.0 - t);
            float c = b.b * t;
            if (a + c > 0.001) t = c / (a + c);
        }
        gl_FragColor = vec4(mix(first, next, t), 1.0);
    }
"""
