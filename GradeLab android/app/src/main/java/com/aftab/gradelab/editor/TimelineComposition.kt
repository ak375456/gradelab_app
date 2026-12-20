package com.aftab.gradelab.editor

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.OverlaySettings
import androidx.media3.common.SpeedParameters
import androidx.media3.effect.GradeLabHdrPipeline
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.Size
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.effect.GlEffect
import androidx.media3.effect.FrameDropEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import kotlin.math.roundToInt

internal fun VideoTimeline.hasLayeredVideo(): Boolean = layers.any {
    it.kind.isPicture && !it.settings.hidden && it.items.isNotEmpty()
}

@UnstableApi
internal fun timelineComposition(
    project: SavedProject,
    timeline: VideoTimeline,
    videoUri: (VideoAsset) -> Uri,
    outputSize: ExportDimensions? = null,
    inspectionFraming: (() -> PreviewViewport)? = null,
    clockUri: (() -> Uri)? = null,
    duckingTimeline: VideoTimeline = timeline,
    voicePeaks: (VoiceKey) -> FloatArray? = { null },
    meter: ClipAudioMeter? = null,
    liveAudio: ((String) -> ClipAudio?)? = null,
    previewScopes: ScopeFeed? = null,
    previewLongEdge: Int? = null,
    transitionPreview: TransitionPreviewFrames? = null,
    showPreviewTransitions: Boolean = true,
    colorMode: TimelineVideoColor = timeline.videoColor(project.assets, useTransitionStills = transitionPreview != null,
        canvasClock = project.canvas.needsBackgroundClock(timeline)),
    outputColor: VideoColor = colorMode.native,
    decoderToneMapping: Boolean = false,
    exportFps: Double? = null,
    textFonts: TextFontLibrary? = null,
    liveTextLayers: (() -> List<PlacedClip>)? = null,
    liveGraphicLayers: ((String) -> List<PlacedClip>)? = null,
    liveMattes: (() -> TimelineMattes)? = null,
    inspectedMatte: (() -> String?)? = null,
    liveSceneCamera: ((Long) -> SceneCamera)? = null,
    originalCanvas: VideoAsset = project.canvasFor(timeline),
    effect: (VideoClip, Long) -> GradeEffect,
): Composition {
    // Bypass the display transform without losing the detected profile in source info.
    val assets = timeline.renderAssets(project.assets)
    val playbackLimit = previewLongEdge.takeIf { exportFps == null }
    val previewSize = previewDimensions(originalCanvas.width, originalCanvas.height, playbackLimit)
    val canvas = originalCanvas.copy(width = previewSize.width, height = previewSize.height)
    val previewResolution = playbackLimit?.let(::PreviewResolutionEffect)
    val camera: ((Long) -> SceneCamera)? = if (timeline.cameraRows.isNotEmpty())
        liveSceneCamera ?: timeline::sceneCameraAt else null
    val background = project.canvas.background
    val coloredCanvas = background != CanvasBlack
    val rows = timeline.trackRows()
    val hasAppleLog = rows.any { row ->
        !row.settings.hidden && row.kind.isPicture &&
            row.items.any { assets.getValue(it.clip.assetId).appleLog != null }
    }
    val main = rows.first { it.id == MainTrackId }
    val composite = colorMode.composite ||
        (exportFps != null && (main.settings.hidden || timeline.footageDurationMs < timeline.durationMs))
    val preserveCompositeHdr = composite && outputColor.isHdr && !decoderToneMapping
    val previewStills = transitionPreview.takeUnless { preserveCompositeHdr }
    val liveGraphics = liveGraphicLayers != null && exportFps == null
    val directMattes = !composite && liveGraphics && timeline.hasTrackMattes()
    val directLayerMasks = !composite && !main.settings.hidden && main.items.any { it.clip.layerMask != null }
    val flattenCanvas = camera != null || coloredCanvas || directLayerMasks || main.items.any { it.clip.grade.cutout != null }
    val composeGraphics = (composite || directMattes) && timeline.usesGraphicsCompositor()
    val singleInputGraphics = !composite && !directMattes && timeline.hasVisibleShapes()
    val proceduralText = composeGraphics && liveGraphics
    val graphicRows = if (composeGraphics || singleInputGraphics) rows.filter {
        it.kind.isGraphic && it.items.isNotEmpty() && (it.kind == TimelineMedia.Shape || textFonts != null) &&
            (!it.settings.hidden || (proceduralText && timeline.hasTrackMattes() && it.kind == TimelineMedia.Text))
    } else emptyList()
    val sequences = mutableListOf<EditedMediaItemSequence>()
    val clipAudioProcessor: (VideoClip, Long, Long) -> ClipAudioProcessor = { clip, time, offset ->
        val voice = duckingTimeline.voiceFor(clip.id, clip.audio.effects.ducking)
        val ducking = voice?.let { ClipDucking(it, clip.audio.effects.ducking, voicePeaks) }
        val start = duckingTimeline.findClip(clip.id)?.item?.timeMs ?: time
        val audio = clip.audio.normalized(ClipAudio.maxFadeAt(clip.durationMs))
        ClipAudioProcessor(clip, audio, start, ducking, meter, liveAudio, offset)
    }
    val audioEffects: (VideoClip, Long, Boolean) -> List<AudioProcessor> = { clip, time, normalize ->
        val audio = clip.audio.normalized(ClipAudio.maxFadeAt(clip.durationMs))
        audioProcessors(audio, normalize || exportFps != null, meter != null, liveAudio != null) {
            clipAudioProcessor(clip, time, 0)
        }
    }
    fun addTransitionAudio(runs: List<List<PlacedClip>>) {
        sequences += transitionAudioSequence(runs, assets, timeline.durationMs, videoUri, audioEffects, clipAudioProcessor)
    }
    fun clockSequence(effects: List<GlEffect> = emptyList()): EditedMediaItemSequence {
        val clock = requireNotNull(clockUri).invoke()
        val duration = timeline.durationMs
        val rate = (exportFps ?: canvas.exportFps).roundToInt().coerceIn(1, 240)
        val marker = MediaItem.Builder().setUri(clock).setMimeType(MimeTypes.IMAGE_PNG).setImageDurationMs(duration).build()
        val item = EditedMediaItem.Builder(marker).setDurationUs(duration * 1_000).setFrameRate(rate)
            .setEffects(Effects(emptyList(), effects)).build()
        return EditedMediaItemSequence.withVideoFrom(listOf(item))
    }

    // During interactive playback a continuous main video supplies the clock. A separate
    // bitmap would make the compositor wait for a synthetic picture before releasing each real frame.
    val mainDrivesPreview = composite && liveGraphics && timeline.hasTrackMattes() && !main.settings.hidden &&
        main.items.isNotEmpty() && !timeline.hasMainGaps && timeline.footageDurationMs == timeline.durationMs &&
        (previewStills != null || !timeline.hasCenteredTransitions())
    if (composite && !mainDrivesPreview) sequences += clockSequence()
    val visuals = mutableMapOf<Int, List<TransitionVideoSource>>()
    val visualRows = mutableListOf<CompositeVideoRow>()
    val visualEffects = mutableMapOf<String, GradeEffect>()
    val graphicTracks = mutableMapOf<String, TimelineTrackLayer>()
    val stillSpans = mutableMapOf<String, List<TransitionSpan>>()
    val layerEffect = { clip: VideoClip, start: Long ->
        effect(clip, start).also { grade ->
            grade.sceneCamera = camera
            visualEffects[clip.id] = grade
        }
    }
    fun transitionEffect(row: TimelineTrackLayer, flatten: Boolean): (VideoClip) -> GlEffect? {
        val frames = previewStills?.takeIf { showPreviewTransitions } ?: return { null }
        val spans = timeline.transitionSpans(row)
        for (span in spans) {
            for (id in listOf(span.cut.outgoingId, span.cut.incomingId)) {
                stillSpans[id] = stillSpans[id].orEmpty() + span
            }
        }
        return { clip ->
            stillSpans[clip.id]?.let {
                TransitionPreviewEffect({ clip.id }, it, frames, assets, visualEffects::get, flatten,
                    preserveAlpha = !flatten || flattenCanvas)
            }
        }
    }
    val mainAudio = main.hasAudibleSource(assets)
    if (composeGraphics) {
        for (row in graphicRows) {
            row.items.forEach { graphicTracks[it.clip.id] = row }
            if (row.kind == TimelineMedia.Shape || proceduralText) {
                visualRows += CompositeVideoRow(row.items, emptyList(), emptyMap())
            } else {
                val input = sequences.size
                visuals[input] = row.items.map { TransitionVideoSource(it) }
                val slotForClip = row.items.associate { it.clip.id to input }
                sequences += clockSequence(listOf(TextOverlayEffect(requireNotNull(textFonts), canvas, { row.items }, isolated = true, camera = camera)))
                visualRows += CompositeVideoRow(row.items, emptyList(), slotForClip)
            }
        }
    }
    if (composite) {
        val pictures = rows.filter { it.kind.isPicture && !it.settings.hidden && it.items.isNotEmpty() }
        val visibleVideo = if (mainDrivesPreview) pictures.sortedBy { it.id != MainTrackId } else pictures
        val transitionAudio = mutableListOf<List<List<PlacedClip>>>()
        for (row in visibleVideo) {
            val allSpans = timeline.transitionSpans(row)
            val spans = if (previewStills == null && showPreviewTransitions) allSpans else emptyList()
            val runs = transitionAudioRuns(row, allSpans, assets)
            val separateAudio = row.hasAudibleSource(assets) && (spans.isNotEmpty() || row.needsPictureAudioSplit() || runs.any { it.size > 1 })
            val firstInput = sequences.size
            val lanes = if (spans.isEmpty()) listOf(row.items.map { TransitionVideoSource(it) })
                else transitionVideoLanes(row, spans, assets)
            val slotForClip = mutableMapOf<String, Int>()
            for ((lane, clips) in lanes.withIndex()) {
                val input = firstInput + lane
                visuals[input] = clips
                clips.forEach { slotForClip[it.item.clip.id] = input }
                sequences += if (spans.isEmpty()) {
                    sequenceFor(row, assets, canvas, timeline, videoUri, true, audioEffects, layerEffect,
                        previewResolution = previewResolution, transitionEffect = transitionEffect(row, flatten = false),
                        includeAudio = !separateAudio)
                } else {
                    transitionVideoSequence(clips, assets, canvas, timeline, videoUri, layerEffect, previewResolution)
                }
            }
            visualRows += CompositeVideoRow(row.items, spans, slotForClip)
            if (separateAudio) transitionAudio += runs
        }
        transitionAudio.forEach(::addTransitionAudio)
    } else {
        val spans = timeline.transitionSpans(main)
        val runs = transitionAudioRuns(main, spans, assets)
        val separateAudio = mainAudio && (main.needsPictureAudioSplit() || runs.any { it.size > 1 })
        val continuous = if (previewStills != null && exportFps == null && !directMattes && camera == null &&
            (!mainAudio || separateAudio)) main.continuousTransitionClip(spans, assets, timeline.durationMs) else null
        if (continuous != null && previewStills != null) {
            val asset = assets.getValue(continuous.assetId)
            val items = main.items
            val grades = items.map { layerEffect(it.clip, it.timeMs) }
            fun indexAt(timeUs: Long): Int {
                val index = items.binarySearchBy(timeUs / 1_000L, selector = PlacedClip::timeMs)
                return if (index >= 0) index else (-index - 2).coerceAtLeast(0)
            }
            fun gradeAt(timeUs: Long) = grades[indexAt(timeUs)]
            val effects = buildList {
                if (previewResolution != null) add(previewResolution.forAsset(asset))
                add(grades.first().continuousPreview(::gradeAt))
                add(ClipFramingEffect(canvas) { gradeAt(it).framing(it) })
                add(ClipFinishEffect(continuous, 0, ClipFinish(null, null, null), asset.frameMs, { false },
                    { time -> gradeAt(time).let { if (it.matteVisible()) ClipFraming.Default else it.framing(time) } },
                    background.takeIf { flattenCanvas }))
                if (showPreviewTransitions) add(TransitionPreviewEffect({ items[indexAt(it)].clip.id },
                    spans, previewStills, assets, visualEffects::get, opacityBaked = true, preserveAlpha = flattenCanvas))
            }
            val video = mediaItemFor(continuous, asset, videoUri(asset)).setRemoveAudio(true)
                .setEffects(Effects(emptyList(), effects)).build()
            sequences += EditedMediaItemSequence.withVideoFrom(listOf(video))
        } else {
            sequences += sequenceFor(main, assets, canvas, timeline, videoUri,
                timeline.layers.any { !it.kind.isGraphic && it.kind != TimelineMedia.Camera && it.items.isNotEmpty() }, audioEffects, layerEffect,
                exportFps, outputSize.takeUnless { singleInputGraphics || directMattes },
                flattenAppearance = !directMattes, previewResolution = previewResolution,
                transitionEffect = transitionEffect(main, flatten = !directMattes), canvasBackground = background.takeIf { flattenCanvas },
                includeAudio = !separateAudio)
        }
        if (directMattes) visualRows += CompositeVideoRow(main.items, emptyList(), emptyMap())
        if (separateAudio) addTransitionAudio(runs)
    }
    // Input sequences may start with the playback clock or main video. The blend
    // shader walks the authored visual stack from back to front independently.
    if (visualRows.size > 1) {
        val order = rows.withIndex().associate { it.value.id to it.index }
        visualRows.sortBy { order[timeline.findClip(it.items.first().clip.id)?.track?.id] }
    }
    for (row in rows) {
        if (row.kind == TimelineMedia.Audio && row.hasAudibleSource(assets)) {
            if (row.hasInlineFreezes()) addTransitionAudio(transitionAudioRuns(row, emptyList(), assets))
            else sequences += sequenceFor(row, assets, canvas, timeline, videoUri, true, audioEffects, effect)
        }
    }

    val builder = Composition.Builder(sequences)
    if (decoderToneMapping && colorMode.containsHdr) {
        builder.setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_MEDIACODEC)
    } else if (outputColor == VideoColor.Sdr &&
        (previewScopes == null || colorMode.containsHdr)) {
        builder.setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
    }
    val centered = visualRows.any { it.transitions.isNotEmpty() }
    val blendInputs = if (composite && visualRows.isNotEmpty() && (centered || timeline.usesVisualBlend() || timeline.usesLayerCompositor() || composeGraphics))
        VideoBlendInputs(Size(canvas.width, canvas.height), visuals.size.coerceAtLeast(1), preserveCompositeHdr) else null
    val blendSlots = if (blendInputs == null) emptyMap() else visuals.keys.withIndex().associate { it.value to it.index }

    fun visualAt(inputId: Int, timeUs: Long): String? {
        val time = timeUs / 1_000
        val items = visuals[inputId] ?: return null
        val hit = items.binarySearchBy(time, selector = TransitionVideoSource::startMs)
        val index = if (hit >= 0) hit else -hit - 2
        val item = items.getOrNull(index)?.takeIf { it.contains(time) } ?: return null
        return item.item.clip.id
    }

    fun previewTransitionActive(clipId: String, timeUs: Long): Boolean =
        stillSpans[clipId]?.any { it.previewSource(clipId, timeUs) != null } == true

    fun framingAt(clipId: String, time: Long): ClipFraming {
        val grade = visualEffects.getValue(clipId)
        val framing = grade.framing(time)
        return when {
            grade.matteVisible() -> framing.copy(opacity = 1f, blend = VisualBlend.Normal)
            previewTransitionActive(clipId, time) -> framing.copy(opacity = 1f)
            else -> framing
        }
    }

    fun blendSlot(row: CompositeVideoRow, clipId: String) =
        if (directMattes) 0 else blendSlots.getValue(row.inputs.getValue(clipId))

    val preferredOutputColor = outputColor.takeIf {
        preserveCompositeHdr || (hasAppleLog && it == VideoColor.Sdr)
    }?.mediaColorInfo()
    if (composite || preferredOutputColor != null) {
        val transparent = StaticOverlaySettings.Builder().setAlphaScale(0f).build()
        val opaque = StaticOverlaySettings.Builder().build()
        builder.setVideoCompositorSettings(object : GradeLabHdrPipeline.Settings {
            override fun hdrOutputColor(): ColorInfo? = preferredOutputColor

            override fun getOutputSize(inputSizes: List<Size>) =
                blendInputs?.outputSize() ?: Size(canvas.width, canvas.height)

            override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
                val clipId = visualAt(inputId, presentationTimeUs) ?: return transparent
                if (blendInputs != null) return blendInputs.overlay(blendSlots.getValue(inputId))
                return when (val opacity = framingAt(clipId, presentationTimeUs).opacity) {
                    0f -> transparent
                    1f -> opaque
                    else -> StaticOverlaySettings.Builder().setAlphaScale(opacity).build()
                }
            }
        })
    }
    val finalEffects = buildList {
        if (blendInputs != null || directMattes) {
            val rowByClip = visualRows.flatMap { row -> row.items.map { it.clip.id to row } }.toMap()
            val authoredMattes = timeline.trackMattes()
            fun activeTransition(row: CompositeVideoRow, time: Long) = row.transitions.firstOrNull { it.progress(time) != null }
            fun baseFrame(
                row: CompositeVideoRow, time: Long, consumed: Set<String> = emptySet(), requested: String? = null,
            ): VideoBlendFrame? {
                val transition = activeTransition(row, time)
                if (transition == null) {
                    val item = row.active(time / 1_000L) ?: return null
                    val id = item.clip.id
                    if ((requested != null && requested != id) || id in consumed) return null
                    val track = graphicTracks[id]
                    if (track != null) {
                        val live = liveGraphicLayers?.invoke(track.id) ?: track.items
                        val clip = live.firstOrNull { it.clip.id == id }?.clip ?: return null
                        if (track.kind == TimelineMedia.Shape) {
                            val shape = clip.shapeAt(time / 1_000L - item.timeMs) ?: return null
                            return VideoBlendFrame(slot = 0, framing = ClipFraming(blend = shape.blend), shape = shape,
                                camera = camera?.invoke(time / 1_000L)?.project(clip.cameraDepth) ?: CameraProjection.Identity)
                        }
                        val framing = ClipFraming(blend = clip.textLayer?.blend ?: VisualBlend.Normal)
                        if (proceduralText) {
                            val text = item.copy(clip = clip).textRenderFrame(time / 1_000L, camera?.invoke(time / 1_000L)) ?: return null
                            return VideoBlendFrame(slot = 0, framing = framing, text = text)
                        }
                        return VideoBlendFrame(blendSlot(row, id), framing)
                    }
                    return VideoBlendFrame(blendSlot(row, id), framingAt(id, time))
                }
                val out = transition.cut.outgoingId
                val incoming = transition.cut.incomingId
                if (requested != null && requested != out && requested != incoming) return null
                val progress = requireNotNull(transition.progress(time))
                val outgoingFraming = framingAt(out, time)
                val incomingFraming = framingAt(incoming, time)
                val blend = if (progress < .5f) outgoingFraming.blend else incomingFraming.blend
                val outgoingOpacity = if (out in consumed) 0f else outgoingFraming.opacity
                val incomingOpacity = if (incoming in consumed) 0f else incomingFraming.opacity
                return VideoBlendFrame(blendSlot(row, out), outgoingFraming.copy(blend = blend, opacity = outgoingOpacity),
                    VideoTransitionFrame(blendSlot(row, incoming), incomingOpacity, transition.transition.style, progress))
            }
            fun matteChain(id: String, time: Long, mattes: TimelineMattes): List<VideoMatteSample> {
                var matte = mattes.configurations[id] ?: return emptyList()
                val chain = mutableListOf<VideoMatteSample>()
                val visited = hashSetOf(id)
                while (visited.add(matte.sourceId)) {
                    val source = matte.sourceId
                    val sourcePicture = rowByClip[source]?.let { baseFrame(it, time, requested = source) }
                    chain += VideoMatteSample(sourcePicture, matte.mode == TrackMatteMode.AlphaInverted)
                    if (sourcePicture == null) break
                    matte = mattes.configurations[source] ?: break
                }
                return chain
            }
            val inspection: ((Long) -> List<VideoMatteSample>)? = inspectedMatte?.let { read ->
                { time -> read()?.let { matteChain(it, time, liveMattes?.invoke() ?: authoredMattes) }.orEmpty() }
            }
            add(VideoBlendEffect(Size(canvas.width, canvas.height), blendInputs, visualRows.size, centered, background,
                inspection = inspection, referenceWidth = originalCanvas.width, straightInput = directMattes,
                textFonts = textFonts.takeIf { proceduralText }) { index, time ->
                val row = visualRows[index]
                val mattes = liveMattes?.invoke() ?: authoredMattes
                val picture = baseFrame(row, time, mattes.consumed) ?: return@VideoBlendEffect null
                val transition = activeTransition(row, time)
                val id = if (transition == null) row.active(time / 1_000L)?.clip?.id
                    else if (requireNotNull(transition.progress(time)) < .5f) transition.cut.outgoingId else transition.cut.incomingId
                picture.copy(mattes = id?.let { matteChain(it, time, mattes) }.orEmpty())
            })
        } else if (flattenCanvas) {
            add(CanvasBackgroundEffect(background, premultiplied = composite))
        }
        if (singleInputGraphics) {
            // The single-input graph can replay the decoded frame with new shape values while paused.
            val size = Size(canvas.width, canvas.height)
            for (row in graphicRows.asReversed()) {
                val live = { liveGraphicLayers?.invoke(row.id) ?: row.items }
                if (row.kind == TimelineMedia.Shape) {
                    add(VideoBlendEffect(size, inputs = null, layerCount = 1, referenceWidth = originalCanvas.width) { _, time ->
                        val now = time / 1_000L
                        val item = live().firstOrNull { it.contains(now) }
                        val shape = item?.clip?.shapeAt(now - item.timeMs)
                        shape?.let {
                            val projection = camera?.invoke(now)?.project(item.clip.cameraDepth) ?: CameraProjection.Identity
                            VideoBlendFrame(slot = 0, framing = ClipFraming(blend = it.blend), shape = it, camera = projection)
                        }
                    })
                } else if (textFonts != null) {
                    add(TextOverlayEffect(textFonts, canvas, live, camera = camera))
                }
            }
        } else if (textFonts != null && !composeGraphics) {
            val text = timeline.visibleText()
            if (liveTextLayers != null || text.isNotEmpty()) {
                add(TextOverlayEffect(textFonts, canvas, liveTextLayers ?: { text }, camera = camera))
            }
        }
        if (previewScopes != null) add(ScopePreview(previewScopes, colorMode.native))
        if (inspectionFraming != null) add(InspectionEffect(inspectionFraming))
        else if (!composite && (main.settings.hidden || timeline.footageDurationMs < timeline.durationMs)) {
            add(ClipFramingEffect(canvas) { ClipFraming.Default })
        }
        if (composite || singleInputGraphics || exportFps == null) {
            if (outputSize != null && outputSize != ExportDimensions(canvas.width, canvas.height)) {
                add(Presentation.createForWidthAndHeight(outputSize.width, outputSize.height, Presentation.LAYOUT_STRETCH_TO_FIT))
            }
        }
        if (exportFps != null && composite) add(ExportFrameGrid(exportFps, 0, timeline.durationMs * 1_000))
        val projectRate = project.canvas.frameRate.fps
        if (exportFps == null && !composite && projectRate != null &&
            main.items.any { assets.getValue(it.clip.assetId).exportFps > projectRate }) {
            add(FrameDropEffect.createDefaultFrameDropEffect(projectRate.toFloat()))
        }
    }
    if (finalEffects.isNotEmpty()) builder.setEffects(Effects(emptyList(), finalEffects))
    return builder.build()
}

private data class CompositeVideoRow(
    val items: List<PlacedClip>, val transitions: List<TransitionSpan>, val inputs: Map<String, Int>,
) {
    fun active(time: Long): PlacedClip? {
        val hit = items.binarySearchBy(time, selector = PlacedClip::timeMs)
        return items.getOrNull(if (hit >= 0) hit else -hit - 2)?.takeIf { it.contains(time) }
    }
}

@UnstableApi
private fun transitionVideoSequence(
    lane: List<TransitionVideoSource>, assets: Map<String, VideoAsset>, canvas: VideoAsset, timeline: VideoTimeline,
    uri: (VideoAsset) -> Uri, effect: (VideoClip, Long) -> GradeEffect,
    previewResolution: PreviewResolutionEffect?,
): EditedMediaItemSequence {
    val builder = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO))
    val mainClipIndexes = timeline.clips.mapIndexed { index, clip -> clip.id to index }.toMap()
    var time = 0L
    for (source in lane) {
        if (time < source.startMs) builder.addGap((source.startMs - time) * 1_000L)
        val clip = source.item.clip
        val grade = effect(clip, source.item.timeMs)
        val asset = assets.getValue(clip.assetId)
        grade.configureAppleLog(asset, clip)
        val finish = mainClipIndexes[clip.id]?.let(timeline::finishAt)
            ?: ClipFinish(clip.title?.takeIf { it.startMs < clip.endMs && it.endMs > clip.startMs }, null, null)
        val videoEffects = buildList {
            if (previewResolution != null) add(previewResolution.forAsset(asset))
            add(grade)
            if (clip.layerMask != null) add(LayerMaskEffect(grade::layerMask))
            if (clip.stabilization != null) add(StabilizationEffect(grade::stabilization))
            if (clip.reframe != null) add(ReframeEffect(canvas, grade::reframe))
            add(ClipFramingEffect(canvas, grade::framing))
            if (grade.sceneCamera != null) add(LayerMaskEffect(grade::cameraAperture))
            if (!finish.isEmpty) add(ClipFinishEffect(clip, source.item.timeMs, finish, asset.frameMs, grade::matteVisible))
        }
        val range = clip.copy(startMs = source.sourceStartMs, endMs = source.sourceEndMs)
        builder.addItem(pictureMediaItem(range, asset, assets, uri, source.endMs - source.startMs)
            .setRemoveAudio(true)
            .setSpeed(source.speed()).setEffects(Effects(emptyList(), videoEffects)).build())
        time = source.endMs
    }
    if (time < timeline.durationMs) builder.addGap((timeline.durationMs - time) * 1_000L)
    return builder.build()
}

@UnstableApi
private fun GradeEffect.configureAppleLog(asset: VideoAsset, clip: VideoClip) {
    sourceLog = asset.appleLog
    // A freeze bitmap or SDR retime already passed through the decoder's RGB conversion.
    sourceLogRange = asset.appleLog
        ?.takeIf { asset.type != TimelineMedia.Image && clip.retimedPicture == null }
        ?.let { asset.appleLogFullRange }
}

@UnstableApi
private fun PreviewResolutionEffect.forAsset(asset: VideoAsset): GlEffect =
    if (asset.appleLog != null) preservingPrecision() else this

private fun TimelineTrackLayer.hasAudibleSource(assets: Map<String, VideoAsset>): Boolean =
    settings.audioEnabled &&
        items.any { it.clip.hasSourceAudio(assets.getValue(it.clip.assetId)) }

private fun TimelineTrackLayer.hasInlineFreezes(): Boolean = items.any { it.clip.visibleFreezes().isNotEmpty() }

private fun TimelineTrackLayer.needsPictureAudioSplit(): Boolean =
    items.any { !it.clip.reversed && (it.clip.retimedPicture != null || it.clip.visibleFreezes().isNotEmpty()) }

internal fun VideoClip.hasSourceAudio(asset: VideoAsset): Boolean = !reversed && !audioSeparated && retimedAudio != RetimedAudio.Mute && asset.hasAudio

@UnstableApi
private fun sequenceFor(
    row: TimelineTrackLayer,
    assets: Map<String, VideoAsset>,
    canvas: VideoAsset,
    timeline: VideoTimeline,
    uri: (VideoAsset) -> Uri,
    normalize: Boolean,
    audioEffects: (VideoClip, Long, Boolean) -> List<AudioProcessor>,
    effect: (VideoClip, Long) -> GradeEffect,
    exportFps: Double? = null,
    outputSize: ExportDimensions? = null,
    primaryBlank: Boolean = row.id == MainTrackId && !timeline.hasLayeredVideo(),
    flattenAppearance: Boolean = false,
    previewResolution: PreviewResolutionEffect? = null,
    transitionEffect: (VideoClip) -> GlEffect? = { null },
    canvasBackground: Int? = null,
    includeAudio: Boolean = true,
): EditedMediaItemSequence {
    val visual = row.kind != TimelineMedia.Audio && !row.settings.hidden
    val audio = includeAudio && row.hasAudibleSource(assets)
    val tracks = buildSet {
        if (visual || primaryBlank) add(C.TRACK_TYPE_VIDEO)
        if (audio) add(C.TRACK_TYPE_AUDIO)
    }
    val builder = EditedMediaItemSequence.Builder(tracks)
    var currentMs = 0L
    row.items.forEachIndexed { index, item ->
        if (item.timeMs > currentMs) builder.addGap((item.timeMs - currentMs) * 1_000)
        currentMs = item.endMs
        val clip = item.clip
        val asset = assets.getValue(clip.assetId)
        val audible = audio && clip.hasSourceAudio(asset)
        if (!visual && !audible) {
            builder.addGap(clip.durationMs * 1_000)
        } else {
            val videoEffects = buildList {
                if (visual) {
                    val grade = effect(clip, item.timeMs)
                    grade.configureAppleLog(asset, clip)
                    if (previewResolution != null) add(previewResolution.forAsset(asset))
                    add(grade)
                    if (clip.layerMask != null) add(LayerMaskEffect(grade::layerMask))
                    if (clip.stabilization != null) add(StabilizationEffect(grade::stabilization))
                    if (clip.reframe != null) add(ReframeEffect(canvas, grade::reframe))
                    add(ClipFramingEffect(canvas, grade::framing))
                    if (grade.sceneCamera != null) add(LayerMaskEffect(grade::cameraAperture))
                    val finish = if (row.id == MainTrackId) timeline.finishAt(index)
                        else ClipFinish(clip.title?.takeIf { it.startMs < clip.endMs && it.endMs > clip.startMs }, null, null)
                    if (!finish.isEmpty || flattenAppearance) {
                        val framing = if (flattenAppearance) grade::framing else null
                        add(ClipFinishEffect(clip, item.timeMs, finish, asset.frameMs, grade::matteVisible, framing, canvasBackground))
                    }
                    transitionEffect(clip)?.let { add(it) }
                    if (exportFps != null) {
                        if (outputSize != null && outputSize != ExportDimensions(canvas.width, canvas.height)) {
                            add(Presentation.createForWidthAndHeight(outputSize.width, outputSize.height, Presentation.LAYOUT_STRETCH_TO_FIT))
                        }
                        add(ExportFrameGrid(exportFps, item.timeMs * 1_000, item.endMs * 1_000))
                    }
                }
            }
            val media = if (visual) pictureMediaItem(clip, asset, assets, uri)
            else mediaItemFor(clip, asset, uri(asset))
            builder.addItem(
                media
                    .setRemoveVideo(!visual)
                    .setRemoveAudio(!audible)
                    .setEffects(Effects(
                        if (audible) audioEffects(clip, item.timeMs, normalize || row.items.size > 1) else emptyList(),
                        videoEffects,
                    )).build(),
            )
        }
    }
    if (currentMs < timeline.durationMs) builder.addGap((timeline.durationMs - currentMs) * 1_000)
    return builder.build()
}

@UnstableApi
private fun transitionAudioSequence(
    runs: List<List<PlacedClip>>,
    assets: Map<String, VideoAsset>,
    durationMs: Long,
    uri: (VideoAsset) -> Uri,
    audioEffects: (VideoClip, Long, Boolean) -> List<AudioProcessor>,
    clipProcessor: (VideoClip, Long, Long) -> ClipAudioProcessor,
): EditedMediaItemSequence {
    val sequence = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
    var time = 0L
    for (run in runs) {
        val first = run.first()
        val end = run.last().endMs
        val clip = first.clip
        val asset = assets.getValue(clip.assetId)
        if (first.timeMs > time) sequence.addGap((first.timeMs - time) * 1_000)
        if (!clip.hasSourceAudio(asset)) {
            sequence.addGap((end - first.timeMs) * 1_000)
        } else if (clip.visibleFreezes().isNotEmpty()) {
            // Insert silence directly. Stretching a few source samples to the hold duration
            // can overrun the time-stretch processor and leave the following audio out of sync.
            var start = clip.startMs
            fun appendAudio(until: Long) {
                if (until <= start) return
                val range = clip.copy(startMs = start, endMs = until, inlineFreezes = emptyList())
                val offset = clip.timelineOffsetAt(start - clip.startMs)
                val effects = pcmAudioProcessors(stereo = true, normalize = true) + clipProcessor(clip, first.timeMs, offset)
                val target = clip.timelineOffsetAt(until - clip.startMs) - offset
                if (target <= 0) return
                val speed = SpeedParameters(range.timing.speedProvider(targetMs = target), clip.retimedAudio == RetimedAudio.PreservePitch)
                sequence.addItem(mediaItemFor(range, asset, uri(asset)).setRemoveVideo(true).setSpeed(speed)
                    .setEffects(Effects(effects, emptyList())).build())
            }
            for (hold in clip.visibleFreezes()) {
                appendAudio(hold.sourceMs)
                val inTime = clip.timelineOffsetAt(hold.sourceMs - clip.startMs)
                val outTime = clip.timelineOffsetAt(hold.endMs - clip.startMs)
                sequence.addGap((outTime - inTime) * 1_000L)
                start = hold.endMs
            }
            appendAudio(clip.endMs)
        } else {
            val range = clip.copy(endMs = run.last().clip.endMs)
            val effects = if (run.size == 1) audioEffects(clip, first.timeMs, true)
            else pcmAudioProcessors(stereo = true, normalize = true) + ContinuousClipAudioProcessor(
                run.map { it.endMs - first.timeMs },
                run.map { clipProcessor(it.clip, it.timeMs, 0) },
            )
            sequence.addItem(mediaItemFor(range, asset, uri(asset)).setRemoveVideo(true)
                .setEffects(Effects(effects, emptyList())).build())
        }
        time = end
    }
    if (time < durationMs) sequence.addGap((durationMs - time) * 1_000)
    return sequence.build()
}

@UnstableApi
@OptIn(ExperimentalApi::class)
internal fun mediaItemFor(
    clip: VideoClip, asset: VideoAsset, uri: Uri, imageDurationMs: Long = clip.durationMs,
): EditedMediaItem.Builder {
    val item = MediaItem.Builder().setMediaId(clip.id).setUri(uri)
    if (asset.type == TimelineMedia.Image) {
        item.setMimeType(MimeTypes.IMAGE_PNG).setImageDurationMs(imageDurationMs)
        return EditedMediaItem.Builder(item.build()).setDurationUs(imageDurationMs * 1_000)
            .setFrameRate(asset.exportFps.roundToInt().coerceIn(1, 240))
    }
    if (clip.startMs > 0 || clip.endMs < asset.durationMs) {
        item.setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(clip.startMs).setEndPositionMs(clip.endMs).build())
    }
    return EditedMediaItem.Builder(item.build()).setDurationUs(asset.durationMs * 1_000).apply {
        if (clip.speed != NormalClipSpeed || clip.usesTimeMap) {
            setSpeed(SpeedParameters(clip.timing.speedProvider(), clip.retimedAudio == RetimedAudio.PreservePitch))
        }
    }
}

/** Prepare a video-backed hold from one decoded HDR frame. The grid repeats it in linear BT.2020. */
@UnstableApi
internal fun hdrFreezeComposition(
    source: VideoAsset, uri: Uri, frameUs: Long, fps: Double, size: ExportDimensions,
): Composition = hdrPreparationComposition(
    source, uri, frameUs, frameUs + 1, fps, size, FreezeDurationRange.last * 1_000,
)

@UnstableApi
internal fun hdrPreparationComposition(
    source: VideoAsset, uri: Uri, startUs: Long, endUs: Long, fps: Double, size: ExportDimensions,
    holdDurationUs: Long? = null, scale: Int = 1, flow: OpticalFlowQuality? = null, frameBlending: Boolean = false,
    bypassMotion: List<LongRange> = emptyList(),
): Composition {
    val clipping = MediaItem.ClippingConfiguration.Builder()
        .setStartPositionUs(startUs).setEndPositionUs(endUs).build()
    val item = MediaItem.Builder().setUri(uri).setClippingConfiguration(clipping).build()
    val picture = EditedMediaItem.Builder(item)
        .setDurationUs(maxOf(source.durationMs * 1_000, endUs))
        .setRemoveAudio(true)
        .setEffects(Effects(emptyList(), listOf(
            Presentation.createForWidthAndHeight(size.width, size.height, Presentation.LAYOUT_STRETCH_TO_FIT),
            ExportFrameGrid(fps, 0, holdDurationUs ?: (endUs - startUs) * scale,
                extendDuration = holdDurationUs != null, interpolation = flow, frameBlending = frameBlending, bypassMotion = bypassMotion),
        ))).apply { if (scale > 1) setSpeed(constantSpeedProvider(1f / scale)) }
        .build()
    return Composition.Builder(EditedMediaItemSequence.withVideoFrom(listOf(picture)))
        .setHdrMode(Composition.HDR_MODE_KEEP_HDR).build()
}

@UnstableApi
private fun pictureMediaItem(
    clip: VideoClip, source: VideoAsset, assets: Map<String, VideoAsset>, uri: (VideoAsset) -> Uri,
    imageDurationMs: Long = clip.durationMs,
): EditedMediaItem.Builder {
    val picture = clip.retimedPicture ?: return mediaItemFor(clip, source, uri(source), imageDurationMs)
    val asset = assets.getValue(picture.assetId)
    val (inMs, outMs) = picture.range(clip.startMs, clip.endMs)
    val media = clip.copy(assetId = asset.id, startMs = inMs, endMs = outMs, speed = NormalClipSpeed,
        reversed = false, speedPoints = emptyList(), retimedPicture = null, inlineFreezes = emptyList())
    return mediaItemFor(media, asset, uri(asset)).setSpeed(clip.timing.speedProvider(scale = picture.scale))
}

@UnstableApi
internal fun constantSpeedProvider(speed: Float): SpeedProvider = if (speed == 1f) SpeedProvider.DEFAULT
else object : SpeedProvider {
    override fun getSpeed(timeUs: Long): Float = speed
    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
}

@UnstableApi
internal fun clipAudioComposition(
    clip: VideoClip, asset: VideoAsset, uri: Uri, startMs: Long, ducking: ClipDucking?,
): Composition {
    val audio = clip.audio.normalized(ClipAudio.maxFadeAt(clip.durationMs))
    val processors = audioProcessors(audio, normalize = true, metering = false, live = false) {
        ClipAudioProcessor(clip, audio, startMs, ducking)
    }
    val item = mediaItemFor(clip, asset, uri).setRemoveVideo(true)
        .setEffects(Effects(processors, emptyList())).build()
    return Composition.Builder(EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addItem(item).build()).build()
}

@UnstableApi
private fun audioProcessors(
    audio: ClipAudio, normalize: Boolean, metering: Boolean, live: Boolean, processor: () -> ClipAudioProcessor,
): List<AudioProcessor> {
    val stereo = normalize || audio.balance != 0 || live
    val process = audio.gain != 1f || audio.balance != 0 || audio.hasFades || audio.effects.hasProcessing || metering
    if (!stereo && !process) return emptyList()
    val pcm = pcmAudioProcessors(stereo, normalize)
    return if (process) pcm + processor() else pcm
}

@UnstableApi
private fun pcmAudioProcessors(stereo: Boolean, normalize: Boolean): List<AudioProcessor> = buildList {
    add(ToInt16PcmAudioProcessor())
    if (stereo) {
        val mixing = ChannelMixingAudioProcessor()
        for (channels in 1..8) mixing.putChannelMixingMatrix(stereoMixMatrix(channels))
        add(mixing)
    }
    if (normalize) add(SonicAudioProcessor().apply { setOutputSampleRateHz(48_000) })
}

@UnstableApi
internal fun stereoMixMatrix(channels: Int): ChannelMixingMatrix = when (channels) {
    1, 2 -> ChannelMixingMatrix.createForConstantGain(channels, 2)
    in 3..6 -> ChannelMixingMatrix.createForConstantPower(channels, 2)
    else -> {
        val front = FloatArray(channels * 2)
        front[0] = 1f
        front[3] = 1f
        ChannelMixingMatrix(channels, 2, front)
    }
}
