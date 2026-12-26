package com.aftab.gradelab.editor

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal const val MaxAdjustmentLayers = 6

// Primary grades and masks store positive magenta, just like the slider.
// The Bradford shader and saved adjustment layers use positive green.
internal fun greenAxisTint(sliderTint: Float): Float = -sliderTint

internal data class AdjustmentLayer(
    val name: String, val id: String = UUID.randomUUID().toString(),
    val linked: Boolean = false, val scene: Boolean = false, val enabled: Boolean = true,
    val opacity: Float = 1f, val exposure: Float = 0f, val contrast: Float = 0f,
    val temperature: Float = 0f, val tint: Float = 0f, val saturation: Float = 0f,
) {
    val sliderTint get() = -tint

    val active get() = enabled && opacity > 0f && (exposure != 0f || contrast != 0f ||
        temperature != 0f || tint != 0f || saturation != 0f)

    fun detached() = copy(id = UUID.randomUUID().toString(), linked = false)

    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("linked", linked)
        .put("scene", scene).put("enabled", enabled).put("opacity", opacity.toDouble())
        .put("exposure", exposure.toDouble()).put("contrast", contrast.toDouble())
        .put("temperature", temperature.toDouble()).put("tint", tint.toDouble()).put("saturation", saturation.toDouble())

    companion object {
        fun read(array: JSONArray?): List<AdjustmentLayer> {
            if (array == null) return emptyList()
            return (0 until minOf(MaxAdjustmentLayers, array.length())).mapNotNull { index ->
                val row = array.optJSONObject(index) ?: return@mapNotNull null
                val id = row.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                AdjustmentLayer(row.optString("name").take(40), id, row.optBoolean("linked"),
                    row.optBoolean("scene"), row.optBoolean("enabled", true), row.amount("opacity", 1f, 0f, 1f),
                    row.amount("exposure", 0f, -2f, 2f), row.amount("contrast"), row.amount("temperature"),
                    row.amount("tint"), row.amount("saturation"))
            }.distinctBy { it.id }
        }

        fun correction(name: String, match: ShotMatchResult, strength: Float): AdjustmentLayer {
            fun delta(key: Adjustment) = match.adjustments[key] ?: 0f
            return AdjustmentLayer(name, scene = true, opacity = strength, exposure = delta(Adjustment.Exposure),
                contrast = delta(Adjustment.Contrast), temperature = delta(Adjustment.Temperature),
                tint = greenAxisTint(delta(Adjustment.Tint)), saturation = delta(Adjustment.Saturation))
        }
    }
}

private fun JSONObject.amount(key: String, fallback: Float = 0f, low: Float = -100f, high: Float = 100f) =
    optDouble(key, fallback.toDouble()).toFloat().takeIf { it.isFinite() }?.coerceIn(low, high) ?: fallback

internal enum class FilmStock(
    val title: String, val contrast: Float, val warmth: Float, val tint: Float, val saturation: Float,
    val grain: Float, val fade: Float, val bloom: Float, val halation: Float,
) {
    Daylight("Daylight 100", 12f, 14f, 3f, 8f, 15f, 8f, 10f, 12f),
    Tungsten("Tungsten 500", 18f, -22f, 8f, -8f, 32f, 6f, 20f, 42f),
    Pastel("Pastel 160", -12f, 9f, 8f, -18f, 12f, 25f, 24f, 8f),
    Chrome("Chrome 64", 26f, -4f, -4f, 22f, 8f, 2f, 5f, 6f),
    Mono("Mono 400", 22f, 0f, 0f, -100f, 38f, 11f, 8f, 15f),
}

internal data class FilmPrint(
    val stock: FilmStock, val mix: Float = 1f, val grain: Float = stock.grain,
    val fade: Float = stock.fade, val bloom: Float = stock.bloom, val halation: Float = stock.halation,
) {
    fun contribution(control: FinishControl): Float = mix * when (control) {
        FinishControl.Grain -> grain
        FinishControl.Bloom -> bloom
        FinishControl.Halation -> halation
        FinishControl.Fade -> fade
        else -> 0f
    }

    fun withoutTexture() = copy(grain = 0f, bloom = 0f, halation = 0f)

    fun json(): JSONObject = JSONObject().put("stock", stock.name).put("mix", mix.toDouble())
        .put("grain", grain.toDouble()).put("fade", fade.toDouble())
        .put("bloom", bloom.toDouble()).put("halation", halation.toDouble())

    companion object {
        fun read(row: JSONObject?): FilmPrint? {
            if (row == null) return null
            val stock = FilmStock.entries.find { it.name == row.optString("stock") } ?: return null
            return FilmPrint(stock, row.amount("mix", 1f, 0f, 1f), row.amount("grain", stock.grain, 0f),
                row.amount("fade", stock.fade, 0f), row.amount("bloom", stock.bloom, 0f),
                row.amount("halation", stock.halation, 0f))
        }
    }
}

/** Resolve at draw time so underlying controls and animated values remain independent. */
internal fun GradeSettings.resolvingFilm(): GradeSettings {
    val film = filmPrint ?: return this
    val t = film.mix
    if (t == 0f) return copy(filmPrint = null)
    val stock = film.stock
    val primary = adjustments.toMutableMap()
    fun add(key: Adjustment, delta: Float) {
        primary[key] = (this[key] + t * delta).coerceIn(-100f, 100f)
    }
    add(Adjustment.Contrast, stock.contrast)
    add(Adjustment.Temperature, stock.warmth)
    add(Adjustment.Tint, -stock.tint)
    add(Adjustment.Saturation, if (stock == FilmStock.Mono) -100f - this[Adjustment.Saturation] else stock.saturation)
    val effects = finishing.toMutableMap()
    fun effect(key: FinishControl) {
        effects[key] = (key.value(this) + film.contribution(key)).coerceIn(0f, 100f)
    }
    effect(FinishControl.Grain)
    effect(FinishControl.Fade)
    effect(FinishControl.Bloom)
    effect(FinishControl.Halation)
    return copy(adjustments = primary, finishing = effects, filmPrint = null)
}

internal fun VideoTimeline.editableColorClips() = trackRows()
    .filter { it.kind.isPicture && !it.settings.hidden && !it.settings.locked }
    .flatMap { it.items }.filterNot { it.clip.locked || it.clip.audioOnly }.sortedBy { it.timeMs }

internal fun VideoTimeline.withLayerEdits(edits: Map<String, List<AdjustmentLayer>>): VideoTimeline {
    val eligible = editableColorClips().map { it.clip.id }.toSet()
    fun edit(clip: VideoClip): VideoClip {
        val layers = edits[clip.id] ?: return clip
        if (clip.id !in eligible || layers.size > MaxAdjustmentLayers) return clip
        return clip.copy(grade = clip.grade.copy(adjustmentLayers = layers))
    }
    return copy(clips = clips.map(::edit), layers = layers.map { row ->
        row.copy(items = row.items.map { it.copy(clip = edit(it.clip)) })
    })
}
