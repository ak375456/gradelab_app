package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import java.util.UUID
import kotlin.math.roundToInt

internal enum class GradeTool(val label: Int, val advanced: AdvancedTool? = null) {
    Light(R.string.light),
    Color(R.string.color),
    Balance(R.string.grade_balance),
    Skin(R.string.skin_tool),
    Palette(R.string.palette_tool),
    Layers(R.string.grade_layers),
    Scene(R.string.grade_scene),
    FilmLab(R.string.film_lab),
    CinemaDNA(R.string.cinema_dna),
    Curves(R.string.curves, AdvancedTool.Curves),
    Hsl(R.string.hsl, AdvancedTool.HSL),
    Warper(R.string.color_warper),
    Noise(R.string.grade_noise),
    Relight(R.string.grade_relight),
    Wheels(R.string.wheels, AdvancedTool.Wheels),
    Match(R.string.grade_match),
    Masks(R.string.masks),
    Local(R.string.grade_local),
    Vignette(R.string.grade_vignette),
    Effects(R.string.grade_effects),
    Looks(R.string.looks);

    val timelineOnly get() = this == Match || this == Scene || this == Relight
}

internal enum class Adjustment(val tool: GradeTool, override val label: Int) : GradeProperty {
    Exposure(GradeTool.Light, R.string.exposure),
    Contrast(GradeTool.Light, R.string.contrast),
    Highlights(GradeTool.Light, R.string.highlights),
    Shadows(GradeTool.Light, R.string.shadows),
    Whites(GradeTool.Light, R.string.whites),
    Blacks(GradeTool.Light, R.string.blacks),
    Temperature(GradeTool.Color, R.string.temperature),
    Tint(GradeTool.Color, R.string.tint),
    Saturation(GradeTool.Color, R.string.saturation),
    Vibrance(GradeTool.Color, R.string.vibrance),
    ShadowCyanRed(GradeTool.Balance, R.string.cyan_red),
    ShadowMagentaGreen(GradeTool.Balance, R.string.magenta_green),
    ShadowYellowBlue(GradeTool.Balance, R.string.yellow_blue),
    MidtoneCyanRed(GradeTool.Balance, R.string.cyan_red),
    MidtoneMagentaGreen(GradeTool.Balance, R.string.magenta_green),
    MidtoneYellowBlue(GradeTool.Balance, R.string.yellow_blue),
    HighlightCyanRed(GradeTool.Balance, R.string.cyan_red),
    HighlightMagentaGreen(GradeTool.Balance, R.string.magenta_green),
    HighlightYellowBlue(GradeTool.Balance, R.string.yellow_blue);

    override val key get() = name
    val limit get() = if (this == Exposure) 2f else 100f

    override fun normalized(value: Float): Float {
        val bounded = value.coerceIn(-limit, limit)
        return if (this == Exposure) (bounded * 100).roundToInt() / 100f else bounded.roundToInt().toFloat()
    }

    override fun value(grade: GradeSettings) = grade[this]

    override fun write(grade: GradeSettings, value: Float): GradeSettings =
        grade.copy(adjustments = if (value == 0f) grade.adjustments - this else grade.adjustments + (this to value))
}

internal val balanceRanges = mapOf(
    WheelRange.Shadows to listOf(Adjustment.ShadowCyanRed, Adjustment.ShadowMagentaGreen, Adjustment.ShadowYellowBlue),
    WheelRange.Midtones to listOf(Adjustment.MidtoneCyanRed, Adjustment.MidtoneMagentaGreen, Adjustment.MidtoneYellowBlue),
    WheelRange.Highlights to listOf(Adjustment.HighlightCyanRed, Adjustment.HighlightMagentaGreen, Adjustment.HighlightYellowBlue),
)

internal sealed interface LookSelection

internal object Look {
    data object None : LookSelection
    val SoftFilm = BundledLook("Soft_Film.cube")

    fun restore(filename: String): LookSelection = when (filename) {
        "WarmCinema" -> BundledLook("Warm_Cinema.cube")
        "SoftFilm" -> SoftFilm
        "TealOrange" -> BundledLook("Teal_Orange.cube")
        else -> if (filename.isCubeName()) BundledLook(filename) else None
    }
}

internal data class BundledLook(val filename: String) : LookSelection

internal data class ImportedLook(val id: UUID) : LookSelection

internal fun String.isCubeName() =
    endsWith(".cube", ignoreCase = true) && '/' !in this && '\\' !in this

internal data class GradeSettings(
    val adjustments: Map<Adjustment, Float> = emptyMap(),
    val look: LookSelection = Look.None,
    val intensity: Int = 100,
    val advanced: AdvancedGrade = AdvancedGrade(),
    val localMask: LocalMask? = null,
    val finishing: Map<FinishControl, Float> = emptyMap(),
    val warps: List<WarpPoint> = emptyList(),
    val warpPreservesLuma: Boolean = true,
    val relight: RelightSettings = RelightSettings(),
    val masks: List<MaskedGrade> = emptyList(),
    val cutout: BackgroundRemoval? = null,
    val cinemaDNA: CinemaDNA? = null,
    val skinProtection: SkinProtection? = null,
    val palette: List<PaletteColor> = emptyList(),
    val adjustmentLayers: List<AdjustmentLayer> = emptyList(),
    val filmPrint: FilmPrint? = null,
    val noiseQuality: NoiseQuality = NoiseQuality.Preview,
) {
    operator fun get(adjustment: Adjustment) = adjustments[adjustment] ?: 0f

    fun withAdjustment(adjustment: Adjustment, value: Float): GradeSettings {
        val normalized = adjustment.normalized(value)
        return copy(adjustments = if (normalized == 0f) adjustments - adjustment else adjustments + (adjustment to normalized))
    }
}

internal class EditHistory<T>(initial: T) {
    private val undo = ArrayDeque<T>()
    private val redo = ArrayDeque<T>()
    private var committed = initial
    var current = initial
        private set
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun adjust(value: T) {
        current = value
    }

    fun commit(): Boolean {
        if (current == committed) return false
        undo.addLast(committed)
        redo.clear()
        committed = current
        return true
    }

    fun discardDraft() {
        current = committed
    }

    fun undo(): Boolean {
        if (!canUndo) return false
        redo.addLast(committed)
        committed = undo.removeLast()
        current = committed
        return true
    }

    fun redo(): Boolean {
        if (!canRedo) return false
        undo.addLast(committed)
        committed = redo.removeLast()
        current = committed
        return true
    }
}
