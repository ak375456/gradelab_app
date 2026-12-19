package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import kotlin.math.roundToInt

internal enum class NoiseQuality(val title: Int, val hint: Int) {
    Preview(R.string.noise_quality_preview, R.string.noise_quality_preview_hint),
    High(R.string.noise_quality_high, R.string.noise_quality_high_hint);

    // Motion vectors cover blocks of pixels. Keep the same search range and frame window.
    fun motionStep(longEdge: Int): Int {
        val step = if (longEdge >= 2400) 16 else 8
        return if (this == Preview) step * 2 else step
    }

    fun spatialRadius(amount: Float) = if (this == Preview) amount.coerceAtMost(.35f) else amount
}

internal fun GradeSettings.forNoiseExport() =
    if (noiseQuality == NoiseQuality.High) this else copy(noiseQuality = NoiseQuality.High)

internal fun GradeSettings.resetFinish(tool: GradeTool) = copy(
    finishing = finishing.filterKeys { it.tool != tool },
    noiseQuality = if (tool == GradeTool.Noise) NoiseQuality.Preview else noiseQuality,
)

internal enum class FinishControl(
    val tool: GradeTool,
    override val label: Int,
    val range: ClosedFloatingPointRange<Float> = 0f..100f,
    override val default: Float = 0f,
) : GradeProperty {
    Vignette(GradeTool.Vignette, R.string.finish_amount, -100f..100f),
    Midpoint(GradeTool.Vignette, R.string.finish_midpoint, default = 50f),
    Feather(GradeTool.Vignette, R.string.finish_feather, default = 70f),
    Fade(GradeTool.Effects, R.string.finish_fade),
    Sharpen(GradeTool.Effects, R.string.finish_sharpen),
    Clarity(GradeTool.Effects, R.string.finish_clarity),
    Bloom(GradeTool.Effects, R.string.finish_bloom),
    Glow(GradeTool.Effects, R.string.finish_glow),
    Halation(GradeTool.Effects, R.string.finish_halation),
    Grain(GradeTool.Effects, R.string.finish_grain),
    NoiseLuma(GradeTool.Noise, R.string.noise_luma),
    NoiseChroma(GradeTool.Noise, R.string.noise_chroma),
    NoiseRadius(GradeTool.Noise, R.string.noise_radius, default = 35f),
    NoiseDetail(GradeTool.Noise, R.string.noise_detail),
    TemporalLuma(GradeTool.Noise, R.string.noise_luma),
    TemporalChroma(GradeTool.Noise, R.string.noise_chroma),
    TemporalMotion(GradeTool.Noise, R.string.noise_motion, default = 50f),
    TemporalDetail(GradeTool.Noise, R.string.noise_detail, default = 50f),
    TemporalFrames(GradeTool.Noise, R.string.noise_frames, 2f..5f, 3f),
    TemporalCompensation(GradeTool.Noise, R.string.noise_compensate, default = 100f),
    WarperStrength(GradeTool.Warper, R.string.look_intensity, default = 100f);

    override val key get() = "Finish.$name"
    override fun normalized(value: Float) = value.coerceIn(range).roundToInt().toFloat()
    override fun value(grade: GradeSettings) = grade.finishing[this] ?: default
    override fun write(grade: GradeSettings, value: Float): GradeSettings =
        grade.copy(finishing = if (value == default) grade.finishing - this else grade.finishing + (this to value))
}

internal val SpatialFilmControls = listOf(
    FinishControl.Sharpen, FinishControl.Clarity, FinishControl.Bloom, FinishControl.Glow, FinishControl.Halation,
)

internal fun GradeSettings.usesSpatialFilm() = SpatialFilmControls.any { it.value(this) > 0f } ||
    filmPrint?.let { it.mix > 0f && (it.halation > 0f || it.bloom > 0f) } == true

internal fun GradeSettings.usesSpatialNoise() =
    FinishControl.NoiseLuma.value(this) > 0f || FinishControl.NoiseChroma.value(this) > 0f

internal enum class DenoisePreset(
    val label: Int,
    private val luma: Float,
    private val chroma: Float,
    private val radius: Float,
    private val detail: Float,
    private val frames: Int,
    private val temporalLuma: Float,
    private val temporalChroma: Float,
) {
    Light(R.string.light, 18f, 28f, 24f, 65f, 3, 45f, 55f),
    Medium(R.string.noise_medium, 33f, 50f, 35f, 55f, 3, 72f, 80f),
    Strong(R.string.noise_strong, 58f, 74f, 55f, 42f, 5, 85f, 92f),
    LowLight(R.string.noise_low_light, 42f, 82f, 65f, 68f, 5, 88f, 95f),
    Chroma(R.string.noise_chroma_cleanup, 0f, 80f, 45f, 80f, 3, 0f, 90f);

    fun adjustments(forVideo: Boolean): List<Pair<FinishControl, Float>> = buildList {
        add(FinishControl.NoiseLuma to luma)
        add(FinishControl.NoiseChroma to chroma)
        add(FinishControl.NoiseRadius to radius)
        add(FinishControl.NoiseDetail to detail)
        if (forVideo) {
            add(FinishControl.TemporalFrames to frames.toFloat())
            add(FinishControl.TemporalLuma to temporalLuma)
            add(FinishControl.TemporalChroma to temporalChroma)
        }
    }
}

// A seek can leave the renderer with only one frame. Use a conservative spatial
// pass until history is available, without rewriting the clip's saved strengths.
internal fun GradeSettings.withTemporalNoiseFallback(): GradeSettings {
    val luma = maxOf(FinishControl.NoiseLuma.value(this), FinishControl.TemporalLuma.value(this) * .6f)
    val chroma = maxOf(FinishControl.NoiseChroma.value(this), FinishControl.TemporalChroma.value(this) * .8f)
    if (luma == FinishControl.NoiseLuma.value(this) && chroma == FinishControl.NoiseChroma.value(this)) return this
    return copy(finishing = finishing + (FinishControl.NoiseLuma to luma) + (FinishControl.NoiseChroma to chroma))
}

internal const val SpatialGradeMargin = 96
