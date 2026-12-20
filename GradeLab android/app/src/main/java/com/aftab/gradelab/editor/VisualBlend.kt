package com.aftab.gradelab.editor

import com.aftab.gradelab.R

internal enum class VisualBlend(val title: Int) {
    Normal(R.string.ui_normal), Multiply(R.string.ui_multiply), Screen(R.string.camera_depth_screen), Overlay(R.string.mask_overlay),
    SoftLight(R.string.transition_style_soft_light), HardLight(R.string.ui_hard_light), Darken(R.string.ui_darken), Lighten(R.string.ui_lighten)
}

internal const val VisualBlendShader = """
            vec3 overlay(vec3 low, vec3 high) {
                return mix(2.0 * low * high, 1.0 - 2.0 * (1.0 - low) * (1.0 - high), step(0.5, low));
            }
            vec3 blendVisual(vec3 b, vec3 a, float mode) {
                if (mode < 0.5) return a;
                if (mode < 1.5) return a * b;
                if (mode < 2.5) return 1.0 - (1.0 - a) * (1.0 - b);
                if (mode < 3.5) return overlay(b, a);
                if (mode < 4.5) {
                    vec3 d = mix(((16.0 * b - 12.0) * b + 4.0) * b, sqrt(max(b, 0.0)), step(0.25, b));
                    return mix(b - (1.0 - 2.0 * a) * b * (1.0 - b), b + (2.0 * a - 1.0) * (d - b), step(0.5, a));
                }
                if (mode < 5.5) return overlay(a, b);
                return mode < 6.5 ? min(a, b) : max(a, b);
            }

"""
