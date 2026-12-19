package com.aftab.gradelab.editor

internal enum class GradePasteMode { Replace, AddOnTop }

// Spatial references and depth maps belong to the destination picture.
internal fun GradeSettings.forClipboard() = copy(
    localMask = null, masks = emptyList(), cutout = null,
    relight = if (relight.lights.isEmpty()) RelightSettings() else relight.copy(
        analysis = null, highQuality = false, lights = relight.lights.map { it.copy(maskId = null) }),
)

internal fun GradeSettings.resetGlobalGrade() = GradeSettings(
    localMask = localMask, masks = masks, cutout = cutout,
    relight = RelightSettings(analysis = relight.analysis, highQuality = relight.highQuality),
)

internal val AnimationProperty.globalGradeTrack: Boolean
    get() = gradeTool != null && maskLayerId == null && this !is MaskProperty

internal fun GradeSettings.hasGlobalGrade() = copy(warpPreservesLuma = true) != resetGlobalGrade()

// Return null on overflow so the caller can offer Replace without losing any layers.
internal fun GradeSettings.pasting(incoming: GradeSettings, mode: GradePasteMode, video: Boolean): GradeSettings? {
    val add = mode == GradePasteMode.AddOnTop
    val existing = if (add) adjustmentLayers else emptyList()
    if (existing.size + incoming.adjustmentLayers.size > MaxAdjustmentLayers) return null
    val layers = existing + incoming.adjustmentLayers.map { layer ->
        if (layer.linked || existing.any { it.id == layer.id }) layer.detached() else layer
    }
    val lighting = when {
        !video -> relight
        incoming.relight.lights.isNotEmpty() -> incoming.relight.copy(
            analysis = relight.analysis, highQuality = relight.highQuality,
            lights = incoming.relight.lights.map { it.copy(maskId = null) })
        add -> relight
        else -> resetGlobalGrade().relight
    }
    if (!add) return incoming.copy(localMask = localMask, masks = masks, cutout = cutout,
        adjustmentLayers = layers, relight = lighting)

    // Primary sliders add. Each authored shape or effect replaces only its own group.
    val primary = adjustments.toMutableMap()
    for ((key, amount) in incoming.adjustments) {
        val sum = key.normalized(this[key] + amount)
        if (sum == 0f) primary.remove(key) else primary[key] = sum
    }
    val groups = incoming.finishing.keys.mapTo(mutableSetOf()) { it.tool }
    if (FinishControl.Vignette.value(incoming) == 0f) groups.remove(GradeTool.Vignette)
    if (incoming.warps.isEmpty()) groups.remove(GradeTool.Warper) else groups.add(GradeTool.Warper)
    val incomingLook = incoming.look != Look.None
    return copy(
        adjustments = primary, adjustmentLayers = layers, relight = lighting,
        advanced = advanced.copy(
            curves = advanced.curves + incoming.advanced.curves.filter { (key, value) -> value != key.neutral },
            hsl = advanced.hsl + incoming.advanced.hsl.filterValues { !it.isNeutral },
            wheels = advanced.wheels + incoming.advanced.wheels.filterValues { it != WheelGrade() },
        ),
        look = if (incomingLook) incoming.look else look,
        intensity = if (incomingLook) incoming.intensity else intensity,
        finishing = finishing.filterKeys { it.tool !in groups } + incoming.finishing.filterKeys { it.tool in groups },
        noiseQuality = if (GradeTool.Noise in groups) incoming.noiseQuality else noiseQuality,
        warps = incoming.warps.ifEmpty { warps },
        warpPreservesLuma = if (incoming.warps.isEmpty()) warpPreservesLuma else incoming.warpPreservesLuma,
        cinemaDNA = incoming.cinemaDNA ?: cinemaDNA, skinProtection = incoming.skinProtection ?: skinProtection,
        palette = incoming.palette.ifEmpty { palette }, filmPrint = incoming.filmPrint ?: filmPrint,
    )
}

internal fun GradeSettings.resetTool(tool: GradeTool, maskId: String? = null): GradeSettings {
    if (maskId != null) return copy(masks = masks.map { layer ->
        if (layer.id != maskId) return@map layer
        val local = GradeSettings(adjustments = layer.mask.adjustments, advanced = layer.advanced)
        val reset = if (tool == GradeTool.Masks) GradeSettings() else local.resetTool(tool)
        layer.copy(mask = layer.mask.copy(adjustments = reset.adjustments), advanced = reset.advanced)
    })
    return when (tool) {
        GradeTool.Light, GradeTool.Color, GradeTool.Balance -> copy(adjustments = adjustments.filterKeys { it.tool != tool })
        GradeTool.Skin -> copy(skinProtection = null)
        GradeTool.Palette -> copy(palette = emptyList())
        GradeTool.Layers -> copy(adjustmentLayers = emptyList())
        GradeTool.Scene -> withoutSceneMatch()
        GradeTool.FilmLab -> copy(filmPrint = null)
        GradeTool.CinemaDNA -> copy(cinemaDNA = null)
        GradeTool.Curves -> copy(advanced = advanced.copy(curves = emptyMap()))
        GradeTool.Hsl -> copy(advanced = advanced.copy(hsl = emptyMap()))
        GradeTool.Wheels -> copy(advanced = advanced.copy(wheels = emptyMap()))
        GradeTool.Warper -> resetFinish(tool).copy(warps = emptyList())
        GradeTool.Noise, GradeTool.Vignette, GradeTool.Effects -> resetFinish(tool)
        GradeTool.Relight -> copy(relight = resetGlobalGrade().relight)
        GradeTool.Local -> copy(localMask = null)
        GradeTool.Looks -> copy(look = Look.None, intensity = 100)
        GradeTool.Masks, GradeTool.Match -> this // Requires a selected mask or a match session.
    }
}

internal fun VideoClip.resetGradeTool(tool: GradeTool, maskId: String? = null): VideoClip {
    val reset = grade.resetTool(tool, maskId)
    // Base values are independent of animation. Only remove tracks whose owner was removed.
    return when (tool) {
        GradeTool.Relight -> withRelight(reset.relight)
        GradeTool.Local -> copy(grade = reset, animation = animation.copy(tracks = animation.tracks.filterKeys { it !is MaskProperty }))
        else -> copy(grade = reset)
    }
}

// Applying a saved preset changes the base, leaving the clip's animation and local edits intact.
internal fun VideoClip.applyingPreset(preset: GradeSettings): VideoClip = copy(
    grade = preset.copy(localMask = grade.localMask, masks = grade.masks, cutout = grade.cutout,
        relight = if (preset.relight.analysis == null) grade.relight else preset.relight),
)
