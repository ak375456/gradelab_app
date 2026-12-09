package com.aftab.gradelab.editor

import com.aftab.gradelab.R

internal enum class TransitionCategory(val label: Int) {
    Basic(R.string.transition_category_basic),
    Movement(R.string.transition_category_movement),
    Camera(R.string.transition_category_camera),
    Wipes(R.string.transition_category_wipes),
    Geometric(R.string.transition_category_geometric),
    Creative(R.string.transition_category_creative),
    Stylized(R.string.transition_category_stylized),
    Advanced(R.string.transition_category_advanced),
}

internal enum class TransitionStyle(val label: Int, val category: TransitionCategory, val shaderId: Int) {
    Cut(R.string.transition_none, TransitionCategory.Basic, -1),
    CrossDissolve(R.string.transition_style_cross_dissolve, TransitionCategory.Basic, 0),
    Black(R.string.transition_black, TransitionCategory.Basic, 1),
    White(R.string.transition_white, TransitionCategory.Basic, 2),
    SlideLeft(R.string.transition_style_slide_left, TransitionCategory.Movement, 3),
    SlideRight(R.string.transition_style_slide_right, TransitionCategory.Movement, 4),
    SlideUp(R.string.transition_style_slide_up, TransitionCategory.Movement, 5),
    SlideDown(R.string.transition_style_slide_down, TransitionCategory.Movement, 6),
    Push(R.string.transition_style_push, TransitionCategory.Movement, 7),
    ZoomIn(R.string.transition_style_zoom_in, TransitionCategory.Camera, 8),
    ZoomOut(R.string.transition_style_zoom_out, TransitionCategory.Camera, 9),
    BlurDissolve(R.string.transition_style_blur_dissolve, TransitionCategory.Creative, 10),
    WhipPanLeft(R.string.transition_style_whip_pan_left, TransitionCategory.Camera, 11),
    WhipPanRight(R.string.transition_style_whip_pan_right, TransitionCategory.Camera, 12),
    Spin(R.string.transition_style_spin, TransitionCategory.Creative, 13),
    Flash(R.string.transition_style_flash, TransitionCategory.Creative, 14),
    WipeLeft(R.string.transition_style_wipe_left, TransitionCategory.Wipes, 15),
    WipeRight(R.string.transition_style_wipe_right, TransitionCategory.Wipes, 16),
    WipeUp(R.string.transition_style_wipe_up, TransitionCategory.Wipes, 17),
    WipeDown(R.string.transition_style_wipe_down, TransitionCategory.Wipes, 18),
    Iris(R.string.transition_style_iris, TransitionCategory.Wipes, 19),
    ClockWipe(R.string.transition_style_clock_wipe, TransitionCategory.Wipes, 20),
    SplitHorizontal(R.string.transition_style_split_horizontal, TransitionCategory.Wipes, 21),
    SplitVertical(R.string.transition_style_split_vertical, TransitionCategory.Wipes, 22),
    FilmBurn(R.string.transition_style_film_burn, TransitionCategory.Creative, 23),
    RgbSplit(R.string.transition_style_rgb_split, TransitionCategory.Creative, 24),
    SoftLight(R.string.transition_style_soft_light, TransitionCategory.Creative, 25),
    Glitch(R.string.transition_style_glitch, TransitionCategory.Creative, 26),
    DiagonalWipe(R.string.transition_style_diagonal_wipe, TransitionCategory.Geometric, 27),
    Diamond(R.string.transition_style_diamond, TransitionCategory.Geometric, 28),
    HorizontalBlinds(R.string.transition_style_horizontal_blinds, TransitionCategory.Geometric, 29),
    VerticalBlinds(R.string.transition_style_vertical_blinds, TransitionCategory.Geometric, 30),
    Checkerboard(R.string.transition_style_checkerboard, TransitionCategory.Geometric, 31),
    Pixelate(R.string.transition_style_pixelate, TransitionCategory.Stylized, 32),
    Ripple(R.string.transition_style_ripple, TransitionCategory.Stylized, 33),
    Wave(R.string.transition_style_wave, TransitionCategory.Stylized, 34),
    Squeeze(R.string.transition_style_squeeze, TransitionCategory.Stylized, 35),
    CrossZoom(R.string.transition_style_cross_zoom, TransitionCategory.Stylized, 36),
    Bounce(R.string.transition_style_bounce, TransitionCategory.Stylized, 37),
    NoiseDissolve(R.string.transition_style_noise_dissolve, TransitionCategory.Stylized, 38),
    Prism(R.string.transition_style_prism, TransitionCategory.Advanced, 39),
    LensWarp(R.string.transition_style_lens_warp, TransitionCategory.Advanced, 40),
    Kaleidoscope(R.string.transition_style_kaleidoscope, TransitionCategory.Advanced, 41),
    Liquid(R.string.transition_style_liquid, TransitionCategory.Advanced, 42),
    Vortex(R.string.transition_style_vortex, TransitionCategory.Advanced, 43),
    PageTurn(R.string.transition_style_page_turn, TransitionCategory.Advanced, 44),
    ;

    val luminance: Float get() = if (this == White) 1f else 0f
    val isDip: Boolean get() = this == Black || this == White
}
