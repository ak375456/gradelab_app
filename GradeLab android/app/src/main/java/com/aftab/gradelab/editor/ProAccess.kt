package com.aftab.gradelab.editor

/** Previews stay available. Premium settings are checked again at the file-writing boundary. */
internal fun proExportRequirement(settings: ExportSettings, configuration: ExportState.Configuring, edit: EditorEdit): String? {
    if (settings is ExportSettings.Photo && settings.type != ExportFileType.Jpeg) {
        return "Export stills as HEIC or lossless PNG with GradeLab Pro. Full-resolution JPEG stays free."
    }
    if (settings is ExportSettings.Video) {
        if (settings.size.longEdge > 1920) return "Export in 4K and original resolution with GradeLab Pro."
        if (settings.codec.isProRes) return "Unlock professional ProRes export with GradeLab Pro."
        if (settings.customFrameRate || settings.manualBitrate != null || kotlin.math.abs(settings.fps - configuration.canvasFps) > .01) {
            return "Choose your own export frame rate and bitrate with GradeLab Pro."
        }
    }
    val timeline = edit.timeline
    if (timeline == null) return proGradeRequirement(edit.photoGrade)
    for (row in timeline.trackRows().filter { !it.settings.hidden }) {
        if (row.kind == TimelineMedia.Audio) continue
        if (row.kind == TimelineMedia.Camera && row.items.isNotEmpty()) return "Export Camera layers and Reframe with GradeLab Pro."
        for (item in row.items) {
            val clip = item.clip
            if (clip.stabilization?.let { it.enabled && it.strength > 0 && it.covers(clip) && it.samples.size > 1 } == true) {
                return "Unlock stabilized exports with GradeLab Pro."
            }
            if (clip.reframe != null) return "Export Camera layers and Reframe with GradeLab Pro."
            if (proFontRequiresAccess(clip.textLayer?.font)) return "Export titles with premium or imported fonts using GradeLab Pro."
            proGradeRequirement(clip.grade)?.let { return it }
            val times = listOf(clip.startMs, clip.endMs) + clip.animation.tracks.values.flatten()
                .map { it.sourceMs }.filter { it in clip.startMs..clip.endMs }
            for (time in times.distinct()) {
                proGradeRequirement(clip.animation.evaluate(clip.grade, time))?.let { return it }
            }
        }
    }
    return null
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

@androidx.compose.runtime.Composable
internal fun proMarkedLabel(label: String, premium: Boolean): String {
    val pro = com.aftab.gradelab.purchases.ProBilling.get(androidx.compose.ui.platform.LocalContext.current)
    return label + if (premium && !pro.hasPro) " · Pro" else ""
}

@androidx.compose.runtime.Composable
internal fun ProPreviewNote(feature: String) {
    val pro = com.aftab.gradelab.purchases.ProBilling.get(androidx.compose.ui.platform.LocalContext.current)
    if (!pro.hasPro) androidx.compose.material3.Text(
        "Preview $feature freely · Pro to export",
        color = com.aftab.gradelab.ui.theme.TextSecondary,
        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
    )
}

internal const val CinemaDNAProMessage =
    "Upgrade to GradeLab Pro to export with Cinema DNA, or remove the look to export without it."

internal fun proGradeRequirement(grade: GradeSettings): String? {
    if (grade.cinemaDNA != null) return CinemaDNAProMessage
    if (grade.filmPrint != null) return proGradeRequirement(grade.resolvingFilm())
    if (grade.intensity > 0) {
        when (val look = grade.look) {
            is ImportedLook -> return "Export with your own LUTs using GradeLab Pro."
            is BundledLook -> if (look.filename !in freeLooks && look.filename !in technicalLooks) {
                return "Give every frame character with premium cinematic looks."
            }
            else -> Unit
        }
    }
    val curves = listOf(grade.advanced) + grade.masks.filter { it.visible }.map { it.advanced }
    if (curves.any { advanced -> advanced.curves.any { (channel, curve) -> channel.ordinal >= CurveChannel.HueVsHue.ordinal && !curve.isIdentity } }) {
        return "Fine-tune individual colors with Pro color curves."
    }
    if (grade.warps.any { it.weight > 0 && it.source != it.target } && FinishControl.WarperStrength.value(grade) > 0) return "Shape every color with the Pro color warper."
    if (listOf(FinishControl.NoiseLuma, FinishControl.NoiseChroma, FinishControl.TemporalLuma, FinishControl.TemporalChroma)
            .any { it.value(grade) > 0 }) return "Clean up low-light footage with Pro noise reduction."
    if (listOf(FinishControl.Bloom, FinishControl.Glow, FinishControl.Halation, FinishControl.Grain).any { it.value(grade) > 0 }) {
        return "Finish your look with Pro bloom, glow, halation and grain."
    }
    return null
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
