package com.aftab.gradelab.editor

internal enum class ProExportFeature(val title: String, val freeAlternative: String) {
    Resolution("Resolution above 1080p", "Choose 1080p or 720p. Turn off “Use canvas size and frame rate” if needed."),
    ProRes("ProRes", "Choose HEVC or H.264."),
    FrameRate("Custom frame rate", "Choose “Canvas frame rate”."),
    Bitrate("Manual bitrate", "In Advanced, turn off “Set bitrate manually”."),
    Png("PNG export", "Choose JPEG. Full resolution stays free."),
    Heic("HEIC export", "Choose JPEG. Full resolution stays free."),
    Camera("Scene Camera", "Hide the camera layer."),
    Reframe("Reframe", "Remove Reframe from the clip."),
    Stabilization("Stabilization", "Turn off stabilization for the clip."),
    Font("Premium or imported font", "Choose a free font for your title."),
    CinemaDNA("Cinema DNA", "Remove the reference look."),
    CustomLut("Custom LUT", "Remove the imported LUT or set Strength to zero."),
    PremiumLook("Premium look", "Choose a free look or set Strength to zero."),
    ColorCurves("Color curves", "Reset the color curves. Master and RGB curves are free."),
    Warper("Color Warper", "Reset the warper or set Strength to zero."),
    Noise("Noise reduction", "Reset Luma and Chroma in noise reduction."),
    Bloom("Bloom", "Set Bloom to zero in Effects."),
    Glow("Glow", "Set Glow to zero in Effects."),
    Halation("Halation", "Set Halation to zero in Effects."),
    Grain("Grain", "Set Grain to zero in Effects."),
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
internal fun proExportRequirement(settings: ExportSettings, configuration: ExportState.Configuring, edit: EditorEdit): String? =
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

internal const val CinemaDNAProMessage =
    "Upgrade to GradeLab Pro to export with Cinema DNA, or remove the look to export without it."

internal fun Set<ProExportFeature>.paywallMessage(): String? = when {
    isEmpty() -> null
    singleOrNull() == ProExportFeature.CinemaDNA -> CinemaDNAProMessage
    else -> joinToString(separator = "\n", prefix = "Unlock GradeLab Pro for this export.\n") { "• ${it.title}" }
}

internal fun proGradeRequirement(grade: GradeSettings): String? = proGradeFeatures(grade).paywallMessage()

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
