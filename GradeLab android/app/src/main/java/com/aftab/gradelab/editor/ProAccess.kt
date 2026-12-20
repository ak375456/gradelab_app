package com.aftab.gradelab.editor

import com.aftab.gradelab.R

internal enum class ProExportFeature(val title: Int, val freeAlternative: Int) {
    Resolution(R.string.ui_resolution_above_1080p, R.string.ui_choose_1080p_or_720p_turn_off_use),
    ProRes(R.string.ui_prores, R.string.ui_choose_hevc_or_h_264),
    FrameRate(R.string.ui_custom_frame_rate, R.string.ui_choose_canvas_frame_rate),
    Bitrate(R.string.ui_manual_bitrate, R.string.ui_in_advanced_turn_off_set_bitrate_manually),
    Png(R.string.ui_png_export, R.string.ui_choose_jpeg_full_resolution_stays_free),
    Heic(R.string.ui_heic_export, R.string.ui_choose_jpeg_full_resolution_stays_free),
    Camera(R.string.scene_camera, R.string.ui_hide_the_camera_layer),
    Reframe(R.string.reframe_tool, R.string.ui_remove_reframe_from_the_clip),
    Stabilization(R.string.ui_stabilization, R.string.ui_turn_off_stabilization_for_the_clip),
    Font(R.string.ui_premium_or_imported_font, R.string.ui_choose_a_free_font_for_your_title),
    CinemaDNA(R.string.cinema_dna, R.string.ui_remove_the_reference_look),
    CustomLut(R.string.ui_custom_lut, R.string.ui_remove_the_imported_lut_or_set_strength),
    PremiumLook(R.string.ui_premium_look, R.string.ui_choose_a_free_look_or_set_strength),
    ColorCurves(R.string.ui_color_curves, R.string.ui_reset_the_color_curves_master_and_rgb),
    Warper(R.string.ui_color_warper, R.string.ui_reset_the_warper_or_set_strength_to),
    Noise(R.string.ui_noise_reduction, R.string.ui_reset_luma_and_chroma_in_noise_reduction),
    Bloom(R.string.finish_bloom, R.string.ui_set_bloom_to_zero_in_effects),
    Glow(R.string.finish_glow, R.string.ui_set_glow_to_zero_in_effects),
    Halation(R.string.finish_halation, R.string.ui_set_halation_to_zero_in_effects),
    Grain(R.string.finish_grain, R.string.ui_set_grain_to_zero_in_effects),
}

internal val proEffects = mapOf(
    FinishControl.Bloom to ProExportFeature.Bloom,
    FinishControl.Glow to ProExportFeature.Glow,
    FinishControl.Halation to ProExportFeature.Halation,
    FinishControl.Grain to ProExportFeature.Grain,
)

internal val CurveChannel.requiresPro get() = ordinal >= CurveChannel.HueVsHue.ordinal

internal fun FilmPrint.textureFeatures(): Set<ProExportFeature> = buildSet {
    for ((control, feature) in proEffects) if (contribution(control) > 0f) add(feature)
}

/** Keep the two independent sources separate so free export guidance points to the right controls. */
internal data class ProEditUsage(
    val direct: Set<ProExportFeature> = emptySet(),
    val film: Map<FilmStock, Set<ProExportFeature>> = emptyMap(),
) {
    val features = direct + film.values.flatten()
}

/** The dialog combines live output choices with the edit captured when it opened. */
internal fun proExportFeatures(
    settings: ExportSettings,
    configuration: ExportState.Configuring,
    editFeatures: Set<ProExportFeature> = configuration.usage.features,
): Set<ProExportFeature> = buildSet {
    when (settings) {
        is ExportSettings.Photo -> when (settings.type) {
            ExportFileType.Png -> add(ProExportFeature.Png)
            ExportFileType.Heic -> add(ProExportFeature.Heic)
            else -> Unit
        }
        is ExportSettings.Video -> {
            if (settings.size.longEdge > 1920) add(ProExportFeature.Resolution)
            if (settings.codec.isProRes) add(ProExportFeature.ProRes)
            if (settings.customFrameRate || kotlin.math.abs(settings.fps - configuration.canvasFps) > .01) {
                add(ProExportFeature.FrameRate)
            }
            if (settings.manualBitrate != null) add(ProExportFeature.Bitrate)
        }
    }
    addAll(editFeatures)
}

/** Recheck the actual edit at the file-writing boundary, independently of the dialog snapshot. */
internal fun proExportRequirement(settings: ExportSettings, configuration: ExportState.Configuring, edit: EditorEdit): ExportRequirement? =
    proExportFeatures(settings, configuration, edit.proUsage().features).paywallMessage()

internal fun EditorEdit.proUsage(): ProEditUsage {
    val direct = linkedSetOf<ProExportFeature>()
    val stocks = mutableMapOf<FilmStock, MutableSet<ProExportFeature>>()
    fun collectFilm(grade: GradeSettings) {
        val film = grade.filmPrint ?: return
        val features = film.textureFeatures()
        if (features.isNotEmpty()) stocks.getOrPut(film.stock) { linkedSetOf() }.addAll(features)
    }
    if (timeline == null) {
        direct.addDirectFeatures(photoGrade)
        collectFilm(photoGrade)
        return ProEditUsage(direct, stocks)
    }
    for (row in timeline.trackRows()) {
        if (row.settings.hidden || row.kind == TimelineMedia.Audio) continue
        if (row.kind == TimelineMedia.Camera && row.items.isNotEmpty()) direct.add(ProExportFeature.Camera)
        for (item in row.items) {
            val clip = item.clip
            if (clip.audioOnly) continue
            if (clip.stabilization?.let { it.enabled && it.strength > 0 && it.covers(clip) && it.samples.size > 1 } == true) {
                direct.add(ProExportFeature.Stabilization)
            }
            if (clip.reframe != null) direct.add(ProExportFeature.Reframe)
            if (proFontRequiresAccess(clip.textLayer?.font)) direct.add(ProExportFeature.Font)
            collectFilm(clip.grade)
            // Animated values replace their base controls, including when every visible value is zero.
            if (clip.animation.tracks.isEmpty()) {
                direct.addDirectFeatures(clip.grade)
            } else {
                val visible = clip.startMs until clip.endMs
                val times = listOf(visible.first, visible.last) + clip.animation.tracks.values.flatten()
                    .map { it.sourceMs }.filter { it in visible }
                for (time in times.distinct()) direct.addDirectFeatures(clip.animation.evaluate(clip.grade, time))
            }
        }
    }
    return ProEditUsage(direct, stocks)
}

private val freeLooks = setOf("Warm_Cinema.cube", "Teal_Orange.cube", "Soft_Film.cube", "Cinematic.cube",
    "Vintage_Fox.cube", "Portrait_160.cube", "Moody_Aqua.cube", "Palm_Springs.cube", "Bold_Film.cube",
    "Serenity.CUBE", "Daylight.cube", "Vivid_Cinema.cube", "Silver_Mono.cube")
private val technicalLooks = setOf("Apple_LOG2_A.cube", "Apple_LOG2_B.cube", "Apple_LOG2_C.cube",
    "Apple_Log_To_Rec_709.cube", "DJI Mavic 3 D-Log M to Rec.709 V1.cube",
    "SLog2_Cine709.cube", "SLog2_LC709.cube", "SLog2_LC709TypeA.cube", "SLog2_SLog2709.cube",
    "SLog3_Cine709.cube", "SLog3_LC709.cube", "SLog3_LC709TypeA.cube", "SLog3_SLog2709.cube")

internal fun proLookRequiresAccess(look: LookSelection): Boolean = when (look) {
    is ImportedLook -> true
    is BundledLook -> look.filename !in freeLooks && look.filename !in technicalLooks
    else -> false
}

internal fun isProChoice(option: Any?): Boolean = when (option) {
    is CurveChannel -> option.requiresPro
    is GradeTool -> option == GradeTool.Noise || option == GradeTool.Warper || option == GradeTool.CinemaDNA
    is ScopeMode -> option != ScopeMode.Histogram
    is VideoCodec -> option.isProRes
    is ExportFrameRate -> option != ExportFrameRate.Canvas
    is ExportFileType -> option == ExportFileType.Png || option == ExportFileType.Heic
    is WorkspaceMode -> option == WorkspaceMode.Reframe || option == WorkspaceMode.SceneCamera || option == WorkspaceMode.Stabilize
    else -> false
}

internal data class ExportRequirement(val features: Set<ProExportFeature>) {
    fun localized(context: android.content.Context): String {
        if (this == CinemaDNAProMessage) return context.getString(R.string.ui_upgrade_to_gradelab_pro_to_export_with)
        return features.joinToString(separator = "\n", prefix = context.getString(R.string.ui_unlock_gradelab_pro_for_this_export) + "\n") {
            "• ${context.getString(it.title)}"
        }
    }
}

internal val CinemaDNAProMessage = ExportRequirement(setOf(ProExportFeature.CinemaDNA))

internal fun Set<ProExportFeature>.paywallMessage() = if (isEmpty()) null else ExportRequirement(this)

internal fun proGradeRequirement(grade: GradeSettings) = proGradeFeatures(grade).paywallMessage()

internal fun proGradeFeatures(grade: GradeSettings): Set<ProExportFeature> = EditorEdit(photoGrade = grade).proUsage().features

private fun MutableSet<ProExportFeature>.addDirectFeatures(grade: GradeSettings) {
    if (grade.cinemaDNA != null) add(ProExportFeature.CinemaDNA)
    if (grade.intensity > 0 && proLookRequiresAccess(grade.look)) {
        add(if (grade.look is ImportedLook) ProExportFeature.CustomLut else ProExportFeature.PremiumLook)
    }
    fun AdvancedGrade.hasColorCurves() = curves.any { (channel, curve) ->
        channel.requiresPro && !curve.isIdentity
    }
    if (grade.advanced.hasColorCurves() || grade.masks.any { it.visible && it.advanced.hasColorCurves() }) {
        add(ProExportFeature.ColorCurves)
    }
    if (grade.warps.any { it.weight > 0 && it.source != it.target } && FinishControl.WarperStrength.value(grade) > 0) {
        add(ProExportFeature.Warper)
    }
    if (grade.usesSpatialNoise() || grade.usesTemporalNoise()) {
        add(ProExportFeature.Noise)
    }
    for ((control, feature) in proEffects) if (control.value(grade) > 0f) add(feature)
}

// The same bundled display/script families as iOS. System and workhorse fonts stay free.
private val proFontFamilyKeys = setOf(
    "aguafinascript", "asapsharp", "astloch", "bitcountpropsingle", "blackopsone", "brunoace",
    "caacupeone", "carterone", "chango", "doppioone", "doto", "dynalight", "freckleface",
    "gloock", "hennypenny", "holtwoodonesc", "imperialscript", "kenia", "knewave",
    "londrinasketch", "margarine", "matemasie", "meaculpa", "medievalsharp", "mrdafoe",
    "pinyonscript", "playwrite", "racingsansone", "ranchers", "rubikbeastly", "scoutiesans",
    "slabo13px", "spicyrice", "tacone", "valleysans", "winkysans",
)

internal fun proFontRequiresAccess(idOrFamily: String?): Boolean {
    if (idOrFamily == null) return false
    if (idOrFamily.startsWith("import/")) return true
    val key = idOrFamily.lowercase().filter { it.isLetterOrDigit() }
    return proFontFamilyKeys.any { key.startsWith(it) }
}
