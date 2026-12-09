package com.aftab.gradelab.editor

// Media3 passes linear BT.2020 in units of 1,000 nits. The reversible compression
// gives bounded grading tools room for HDR highlights and preserves the linear signal between passes.
internal const val HdrWorkingShader = """
    const float HDR_WHITE = 0.203;
    const float HDR_PEAK = 10.0;
    const vec3 LUMA_709 = vec3(0.2126, 0.7152, 0.0722);
    const vec3 LUMA_2020 = vec3(0.2627, 0.6780, 0.0593);
    const mat3 TO_2020 = mat3(
        0.627404, 0.069097, 0.016391,
        0.329283, 0.919540, 0.088013,
        0.043314, 0.011362, 0.895595);
    const mat3 TO_709 = mat3(
        1.660491, -0.124550, -0.018151,
        -0.587641, 1.132900, -0.100579,
        -0.072850, -0.008349, 1.118730);

    vec3 packHdr(vec3 linear) {
        linear = clamp(linear, 0.0, HDR_PEAK);
        return linear / (linear + HDR_WHITE);
    }

    vec3 unpackHdr(vec3 bounded) {
        bounded = clamp(bounded, vec3(0.0), vec3(HDR_PEAK / (HDR_PEAK + HDR_WHITE)));
        return HDR_WHITE * bounded / (1.0 - bounded);
    }

    vec3 decodeSrgbLight(vec3 signal) {
        signal = clamp(signal, 0.0, 1.0);
        return mix(signal / 12.92, pow((signal + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), signal));
    }
"""
