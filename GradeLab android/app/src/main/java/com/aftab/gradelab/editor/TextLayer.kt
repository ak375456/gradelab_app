package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class TextCase(val title: Int) {
    Original(R.string.original), Upper(R.string.ui_uppercase), Lower(R.string.ui_lowercase), Title(R.string.ui_title_case);

    fun apply(text: String): String = when (this) {
        Original -> text
        Upper -> text.uppercase()
        Lower -> text.lowercase()
        Title -> Regex("""\p{L}[\p{L}\p{M}']*""").replace(text) {
            it.value.lowercase().replaceFirstChar { char -> char.titlecase(Locale.getDefault()) }
        }
    }
}

internal enum class TextAlignment(val label: Int) {
    Left(R.string.ui_left),
    Center(R.string.title_center),
    Right(R.string.ui_right),
    Justified(R.string.ui_justified)
}
internal enum class TextField(
    override val label: Int, val range: ClosedFloatingPointRange<Float>, override val default: Float = 0f,
) : NumericAnimationProperty {
    Size(R.string.text_font_size, 6f..2048f, 64f),
    Tracking(R.string.text_tracking, -20f..100f),
    LineSpacing(R.string.text_line_spacing, 0f..300f),
    Width(R.string.text_layout_width, .05f..1.5f, .8f),
    X(R.string.framing_x, -1f..2f, .5f),
    Y(R.string.framing_y, -1f..2f, .5f),
    Scale(R.string.text_scale, .05f..6f, 1f),
    ScaleX(R.string.text_scale_x, .1f..6f, 1f),
    ScaleY(R.string.text_scale_y, .1f..6f, 1f),
    Rotation(R.string.text_rotation, -720f..720f),
    PivotX(R.string.text_pivot_x, 0f..1f, .5f),
    PivotY(R.string.text_pivot_y, 0f..1f, .5f),
    Opacity(R.string.text_opacity, 0f..1f, 1f),
    FillOpacity(R.string.text_fill_opacity, 0f..1f, 1f),
    GradientAngle(R.string.text_gradient_angle, 0f..360f, 90f),
    Stroke(R.string.text_stroke_width, 0f..64f),
    BackgroundOpacity(R.string.text_background_opacity, 0f..1f),
    Padding(R.string.text_padding, 0f..150f, 12f),
    Corner(R.string.text_roundness, 0f..150f),
    ShadowOpacity(R.string.text_shadow_opacity, 0f..1f),
    ShadowRadius(R.string.text_shadow_radius, 0f..100f, 8f),
    ShadowX(R.string.text_shadow_x, -150f..150f),
    ShadowY(R.string.text_shadow_y, -150f..150f, 4f),
    GlowOpacity(R.string.text_glow_opacity, 0f..1f),
    GlowRadius(R.string.text_glow_radius, 0f..100f, 12f),
    Curve(R.string.text_curvature, -1f..1f);

    override val key get() = "Text.$name"
    override fun normalized(value: Float) = if (value.isFinite()) value.coerceIn(range) else default

    val transform get() = ordinal in X.ordinal..Opacity.ordinal
}

internal enum class TextInk(val title: String, override val label: Int, override val argb: Int) : ColorAnimationProperty {
    Fill("Fill", R.string.text_fill_color, -1),
    GradientStart("Start color", R.string.text_gradient_start, -1),
    GradientEnd("End color", R.string.text_gradient_end, 0xFFFF6B1A.toInt()),
    Stroke("Stroke", R.string.text_stroke_color, 0xFF000000.toInt()),
    Background("Background", R.string.text_background_color, 0xFF000000.toInt()),
    Shadow("Shadow", R.string.text_shadow_color, 0xFF000000.toInt()),
    Glow("Glow", R.string.text_glow_color, -1);

    override val key get() = "TextColor.$name"
}

internal data class TextLayer(
    val text: String = "Text",
    val font: String? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val letterCase: TextCase = TextCase.Original,
    val alignment: TextAlignment = TextAlignment.Center,
    val lockAspect: Boolean = true,
    val blend: VisualBlend = VisualBlend.Normal,
    val gradient: Boolean = false,
    val fields: Map<TextField, Float> = emptyMap(),
    val inks: Map<TextInk, Int> = emptyMap(),
    val motion: TextMotion = TextMotion(),
) {
    operator fun get(field: TextField): Float = fields[field] ?: field.default
    operator fun get(ink: TextInk): Int = inks[ink] ?: ink.argb

    fun with(field: TextField, value: Float): TextLayer {
        val valid = field.normalized(value)
        return copy(fields = if (valid == field.default) fields - field else fields + (field to valid))
    }

    fun with(ink: TextInk, value: Int): TextLayer =
        copy(inks = if (value == ink.argb) inks - ink else inks + (ink to value))

    fun applying(preset: TextLayer): TextLayer = copy(
        bold = preset.bold, gradient = preset.gradient,
        inks = (inks - PresetInks) + preset.inks,
        fields = (fields - PresetFields) + preset.fields.filterKeys { it in PresetFields },
    )
}

private val PresetInks = setOf(TextInk.Fill, TextInk.Stroke, TextInk.Background, TextInk.GradientStart, TextInk.GradientEnd)
private val PresetFields = setOf(TextField.Stroke, TextField.BackgroundOpacity, TextField.GradientAngle)

internal data class TextPreset(@param:androidx.annotation.StringRes val title: Int, val style: TextLayer)

internal val textPresets = buildList {
    fun preset(bold: Boolean, size: Float = 64f, fill: Int = -1, stroke: Int = 0xFF000000.toInt(),
        width: Float = 0f, background: Int = 0xFF000000.toInt(), opacity: Float = 0f) =
        TextLayer(bold = bold).with(TextField.Size, size).with(TextInk.Fill, fill)
            .with(TextInk.Stroke, stroke).with(TextField.Stroke, width).with(TextInk.Background, background)
            .with(TextField.BackgroundOpacity, opacity)
    add(TextPreset(R.string.style_clean, preset(false)))
    add(TextPreset(R.string.style_label, preset(true, 48f, width = 2f, opacity = .65f)))
    add(TextPreset(R.string.style_white, preset(true, width = 5f)))
    add(TextPreset(R.string.style_black, preset(true, fill = 0xFF000000.toInt(), stroke = -1, width = 5f)))
    add(TextPreset(R.string.style_subtitle, preset(true, 48f, width = 2f, opacity = .7f)))
    val colors = listOf(
        Triple(R.string.style_yellow_outline, R.string.style_yellow_label, 0xFFFFE600),
        Triple(R.string.style_orange_outline, R.string.style_orange_label, 0xFFFF7300),
        Triple(R.string.style_blue_outline, R.string.style_blue_label, 0xFF00A6FF),
        Triple(R.string.style_green_outline, R.string.style_green_label, 0xFF33FF26),
        Triple(R.string.style_pink_outline, R.string.style_pink_label, 0xFFFF1F66),
        Triple(R.string.style_purple_outline, R.string.style_purple_label, 0xFFA61AFF),
    )
    for ((outline, label, color) in colors) {
        add(TextPreset(outline, preset(true, fill = color.toInt(), width = 4f)))
        add(TextPreset(label, preset(true, fill = if (label == R.string.style_yellow_label) 0xFF000000.toInt() else -1,
            background = color.toInt(), opacity = 1f)))
    }
    val gradients = listOf(
        Triple(R.string.style_sunset, 0xFFFFD933, 0xFFFF3359), Triple(R.string.style_ocean, 0xFF59FFF2, 0xFF2659FF),
        Triple(R.string.style_candy, 0xFFFF73F2, 0xFF8C80FF), Triple(R.string.style_gold, 0xFFFFF28C, 0xFFBF800D),
        Triple(R.string.style_chrome, 0xFFFFFFFF, 0xFF738099),
    )
    for ((name, start, end) in gradients) {
        val style = preset(true, width = if (name == R.string.style_gold || name == R.string.style_chrome) 4f else 0f)
            .copy(gradient = true).with(TextInk.GradientStart, start.toInt()).with(TextInk.GradientEnd, end.toInt())
            .with(TextField.GradientAngle, if (name == R.string.style_candy) 0f else 90f)
        add(TextPreset(name, style))
    }
}

internal enum class TextMotionSlot(val title: Int) { In(R.string.trim_in), Out(R.string.trim_out), Loop(R.string.ui_loop) }

internal enum class TextMotionPreset(val title: Int, val slots: Set<TextMotionSlot> = setOf(TextMotionSlot.In, TextMotionSlot.Out)) {
    Fade(R.string.finish_fade), SlideUp(R.string.transition_style_slide_up), SlideDown(R.string.transition_style_slide_down), SlideLeft(R.string.transition_style_slide_left), SlideRight(R.string.transition_style_slide_right),
    Pop(R.string.ui_pop), Zoom(R.string.reframe_zoom), Scale(R.string.text_scale), Rotate(R.string.ui_rotate), Rise(R.string.ui_rise, setOf(TextMotionSlot.In)),
    Sink(R.string.ui_sink, setOf(TextMotionSlot.Out)), Typewriter(R.string.ui_typewriter, setOf(TextMotionSlot.In)), Wipe(R.string.ui_wipe),
    Tracking(R.string.mask_tracking_section), Blur(R.string.ui_blur), CharacterPop(R.string.ui_character_pop, setOf(TextMotionSlot.In)),
    CharacterFade(R.string.ui_character_fade, setOf(TextMotionSlot.Out)),
    Pulse(R.string.ui_pulse, setOf(TextMotionSlot.Loop)), Breathing(R.string.ui_breathing, setOf(TextMotionSlot.Loop)),
    Float(R.string.ui_float, setOf(TextMotionSlot.Loop)), Bounce(R.string.transition_style_bounce, setOf(TextMotionSlot.Loop)),
    Swing(R.string.ui_swing, setOf(TextMotionSlot.Loop)), Wiggle(R.string.ui_wiggle, setOf(TextMotionSlot.Loop)),
    Wave(R.string.transition_style_wave, setOf(TextMotionSlot.Loop)), Flicker(R.string.ui_flicker, setOf(TextMotionSlot.Loop)),
    TrackingPulse(R.string.ui_tracking_pulse, setOf(TextMotionSlot.Loop)),
}

internal data class TextMotion(
    val incoming: TextMotionPreset? = null, val outgoing: TextMotionPreset? = null, val loop: TextMotionPreset? = null,
    val incomingMs: Long = 500, val outgoingMs: Long = 500, val speed: Float = 1f, val strength: Float = 1f,
) {
    operator fun get(slot: TextMotionSlot) = when (slot) {
        TextMotionSlot.In -> incoming
        TextMotionSlot.Out -> outgoing
        TextMotionSlot.Loop -> loop
    }

    fun with(slot: TextMotionSlot, preset: TextMotionPreset?): TextMotion {
        if (preset != null && slot !in preset.slots) return this
        return when (slot) {
            TextMotionSlot.In -> copy(incoming = preset)
            TextMotionSlot.Out -> copy(outgoing = preset)
            TextMotionSlot.Loop -> copy(loop = preset)
        }
    }
}

internal data class TextPose(
    val x: Float = 0f, val y: Float = 0f, val scale: Float = 1f, val rotation: Float = 0f, val alpha: Float = 1f,
    val reveal: Float = 1f, val wipe: Float = 1f, val wipeFromRight: Boolean = false,
    val tracking: Float = 0f, val blur: Float = 0f,
    val characterPop: Float = 1f, val characterFade: Float = 1f, val waveTime: Float? = null, val waveStrength: Float = 0f,
) {
    operator fun plus(other: TextPose) = TextPose(x + other.x, y + other.y, scale * other.scale, rotation + other.rotation,
        alpha * other.alpha, minOf(reveal, other.reveal), minOf(wipe, other.wipe), wipeFromRight || other.wipeFromRight,
        tracking + other.tracking,
        maxOf(blur, other.blur), minOf(characterPop, other.characterPop), minOf(characterFade, other.characterFade),
        other.waveTime ?: waveTime, maxOf(waveStrength, other.waveStrength))
}

internal fun TextMotion.windows(durationMs: Long): Pair<Float, Float> {
    val incoming = if (this.incoming != null) minOf(incomingMs, durationMs).toFloat() else 0f
    val outgoing = if (this.outgoing != null) minOf(outgoingMs, durationMs).toFloat() else 0f
    val total = incoming + outgoing
    if (total <= durationMs) return incoming to outgoing
    val fittedIn = (incoming.toDouble() * durationMs / total).toFloat()
    return fittedIn to (durationMs - fittedIn)
}

internal fun TextMotion.pose(localMs: Long, durationMs: Long, fontSize: Float): TextPose {
    fun ease(t: Float): Float = if (t < .5f) 4f * t * t * t else 1f - 4f * (1f - t) * (1f - t) * (1f - t)
    fun transition(preset: TextMotionPreset?, visible: Float, out: Boolean): TextPose {
        if (preset == null || visible >= 1f) return TextPose()
        val hidden = 1f - visible
        val distance = hidden * hidden * hidden * strength
        val fade = ease(visible)
        val direction = if (out) -1f else 1f
        return when (preset) {
            TextMotionPreset.Fade -> TextPose(alpha = fade)
            TextMotionPreset.SlideUp -> TextPose(y = .25f * distance * direction, alpha = fade)
            TextMotionPreset.SlideDown -> TextPose(y = -.25f * distance * direction, alpha = fade)
            TextMotionPreset.SlideLeft -> TextPose(x = .25f * distance * direction, alpha = fade)
            TextMotionPreset.SlideRight -> TextPose(x = -.25f * distance * direction, alpha = fade)
            TextMotionPreset.Pop -> {
                val lead = (visible / .6f).coerceAtMost(1f)
                val curve = if (visible < .6f) .65f + .45f * (1f - (1f - lead) * (1f - lead) * (1f - lead))
                    else 1.10f - .10f * ease((visible - .6f) / .4f)
                TextPose(scale = 1f + (curve - 1f) * strength, alpha = (visible / .45f).coerceAtMost(1f))
            }
            TextMotionPreset.Zoom -> TextPose(scale = 1f - .6f * distance, alpha = fade)
            TextMotionPreset.Scale -> TextPose(scale = 1f - .15f * distance, alpha = fade)
            TextMotionPreset.Rotate -> TextPose(scale = 1f - .1f * distance, rotation = -12f * distance * direction, alpha = fade)
            TextMotionPreset.Rise, TextMotionPreset.Sink -> TextPose(y = .07f * distance, alpha = fade)
            TextMotionPreset.Typewriter -> TextPose(reveal = visible)
            TextMotionPreset.Wipe -> TextPose(wipe = fade, wipeFromRight = out && fade < 1f)
            TextMotionPreset.Tracking -> TextPose(tracking = fontSize * .6f * distance, alpha = fade)
            TextMotionPreset.Blur -> TextPose(blur = fontSize * .28f * distance, alpha = fade)
            TextMotionPreset.CharacterPop -> TextPose(characterPop = visible)
            TextMotionPreset.CharacterFade -> TextPose(characterFade = visible)
            else -> TextPose()
        }
    }

    val (inTime, outTime) = windows(durationMs)
    val inProgress = if (inTime > 0) (localMs / inTime).coerceIn(0f, 1f) else 1f
    val outProgress = if (outTime > 0) ((durationMs - localMs) / outTime).coerceIn(0f, 1f) else 1f
    val enter = transition(incoming, inProgress, false)
    val exit = transition(outgoing, outProgress, true)
    val phase = localMs / 1_000f * speed * PI.toFloat()
    val amount = strength * inProgress * outProgress
    val wave = sin(phase) * amount
    val repeated = when (loop) {
        TextMotionPreset.Pulse -> TextPose(scale = 1f + wave * .05f)
        TextMotionPreset.Breathing -> {
            val slow = sin(phase * .5f)
            TextPose(scale = 1f + slow * amount * .035f, alpha = 1f - .09f * amount * (.5f - slow * .5f))
        }
        TextMotionPreset.Float -> TextPose(y = wave * .013f)
        TextMotionPreset.Bounce -> TextPose(y = -abs(wave) * .022f)
        TextMotionPreset.Swing -> TextPose(rotation = wave * 5f)
        TextMotionPreset.Wiggle -> TextPose(rotation = sin(phase * 1.7f) * amount * 3f, x = sin(phase * 2.3f) * amount * .004f)
        TextMotionPreset.Wave -> TextPose(waveTime = phase.takeIf { amount > 0f }, waveStrength = amount)
        TextMotionPreset.Flicker -> {
            val noise = .5f + .5f * (.6f * sin(phase * 3.1f) + .4f * sin(phase * 7.3f))
            TextPose(alpha = 1f - .28f * amount * (1f - noise))
        }
        TextMotionPreset.TrackingPulse -> TextPose(tracking = fontSize * .08f * wave)
        else -> TextPose()
    }
    return enter + exit + repeated
}

internal const val TextMaximumDuration = 600_000L
internal const val TextMaximumLength = 2_000
internal const val DefaultGraphicDuration = 3_000L

internal fun VideoClip.textAt(localMs: Long): TextLayer? {
    val base = textLayer ?: return null
    val time = startMs + localMs.coerceIn(0, durationMs - 1)
    return animation.tracks.keys.fold(base) { layer, property ->
        when (property) {
            is TextField -> animation.value(property, time)?.let { layer.with(property, it) } ?: layer
            is TextInk -> animation.value(property, time)?.let { layer.with(property, it) } ?: layer
            else -> layer
        }
    }
}

internal fun VideoTimeline.visibleText(): List<PlacedClip> = trackRows().asReversed().flatMap { row ->
    if (row.kind == TimelineMedia.Text && !row.settings.hidden) row.items else emptyList()
}


internal fun textInsertionTiming(
    playhead: Long, timelineDuration: Long, frame: Long, atPictureBoundary: Boolean = false,
): Pair<Long, Long> {
    val snapped = if (atPictureBoundary) playhead else ((playhead + frame / 2) / frame) * frame
    val start = snapped.coerceIn(0, (timelineDuration - frame).coerceAtLeast(0))
    val remaining = timelineDuration - start
    return start to if (remaining > 0L) remaining.coerceIn(frame, DefaultGraphicDuration) else DefaultGraphicDuration
}
