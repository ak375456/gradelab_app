package com.aftab.gradelab

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.transformer.Composition
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.Adjustment
import com.aftab.gradelab.editor.AudioVoicePreset
import com.aftab.gradelab.editor.BackgroundRemoval
import com.aftab.gradelab.editor.ClipAudio
import com.aftab.gradelab.editor.ClipAudioEffects
import com.aftab.gradelab.editor.ClipAudioMeter
import com.aftab.gradelab.editor.ClipTransition
import com.aftab.gradelab.editor.CanvasBackgroundEffect
import com.aftab.gradelab.editor.ClipFramingEffect
import com.aftab.gradelab.editor.ExportDimensions
import com.aftab.gradelab.editor.ExportFrameGrid
import com.aftab.gradelab.editor.ExportFrameRate
import com.aftab.gradelab.editor.CurveChannel
import com.aftab.gradelab.editor.CurveProperty
import com.aftab.gradelab.editor.CutoutBrush
import com.aftab.gradelab.editor.CutoutMode
import com.aftab.gradelab.editor.CutoutStroke
import com.aftab.gradelab.editor.FramingControl
import com.aftab.gradelab.editor.FinishControl
import com.aftab.gradelab.editor.GradeSettings
import com.aftab.gradelab.editor.LocalMask
import com.aftab.gradelab.editor.MaskLayerControl
import com.aftab.gradelab.editor.MaskQualifier
import com.aftab.gradelab.editor.MaskUv
import com.aftab.gradelab.editor.MaskedGrade
import com.aftab.gradelab.editor.RelightFilter
import com.aftab.gradelab.editor.RelightField
import com.aftab.gradelab.editor.RelightLightExposure
import com.aftab.gradelab.editor.RelightLightProperty
import com.aftab.gradelab.editor.RelightSettings
import com.aftab.gradelab.editor.SceneLight
import com.aftab.gradelab.editor.WarpPlane
import com.aftab.gradelab.editor.WarpPoint
import com.aftab.gradelab.editor.GradeAnimation
import com.aftab.gradelab.editor.FreezeDurationRange
import com.aftab.gradelab.editor.OpticalFlowQuality
import com.aftab.gradelab.editor.SpeedEase
import com.aftab.gradelab.editor.SpeedHandle
import com.aftab.gradelab.editor.SpeedPoint
import com.aftab.gradelab.editor.hdrFreezeComposition
import com.aftab.gradelab.editor.mapClip
import com.aftab.gradelab.editor.GradeEffect
import com.aftab.gradelab.editor.KeyframeInterpolation
import com.aftab.gradelab.editor.MarkerColor
import com.aftab.gradelab.editor.readSoundEffects
import com.aftab.gradelab.editor.LayerColor
import com.aftab.gradelab.editor.LookLibrary
import com.aftab.gradelab.editor.PlacedClip
import com.aftab.gradelab.editor.PreviewResolutionEffect
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.ProjectCanvas
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.MainTrackId
import com.aftab.gradelab.editor.moveLayer
import com.aftab.gradelab.editor.TimelineMarker
import com.aftab.gradelab.editor.TimelineMedia
import com.aftab.gradelab.editor.TimelineTrackLayer
import com.aftab.gradelab.editor.ToneCurve
import com.aftab.gradelab.editor.ToneCurvePoint
import com.aftab.gradelab.editor.TrackHeight
import com.aftab.gradelab.editor.TrackSettings
import com.aftab.gradelab.editor.TransitionPreviewEffect
import com.aftab.gradelab.editor.TransitionPreviewFrames
import com.aftab.gradelab.editor.TransitionStyle
import com.aftab.gradelab.editor.VideoAsset
import com.aftab.gradelab.editor.VideoBlendEffect
import com.aftab.gradelab.editor.VideoColor
import com.aftab.gradelab.editor.VideoClip
import com.aftab.gradelab.editor.VideoTimeline
import com.aftab.gradelab.editor.timelineComposition
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class LayeredProjectTest {
    @Test
    fun savedCanvasKeepsSourceMetadataAndFeedsPreviewAndExport() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ProjectStore(context)
        val id = UUID.randomUUID().toString()
        val source = VideoAsset(id, "Landscape", 3_000, 17, 1920, 1080, true, nominalFrameRate = 60.0)
        val timeline = VideoTimeline(listOf(source.fullClip(UUID.randomUUID().toString())))
        val preset = ProjectCanvas(ExportDimensions(1080, 1920), ExportFrameRate.Fps24, -1, exportFollowsCanvas = false)
        val legacy = SavedProject(id, "Portrait canvas", assets = mapOf(id to source), timeline = timeline)
        val project = legacy.copy(canvas = preset)
        try {
            store.save(legacy)
            assertEquals(ProjectCanvas(), store.list().single { it.id == id }.canvas)
            store.save(project)
            val saved = store.list().single { it.id == id }
            assertEquals(project, saved)
            assertEquals(source, saved.sourceCanvas(timeline))

            val looks = LookLibrary(context)
            val url = android.net.Uri.parse("file:///canvas-source.mp4")
            val preview = timelineComposition(saved, timeline, { url }) { clip, start -> GradeEffect(looks, clip, start) }
            val item = preview.sequences.single().editedMediaItems.single()
            val framing = item.effects.videoEffects.filterIsInstance<ClipFramingEffect>().single()
            assertEquals(Size(1080, 1920), framing.configure(1920, 1080))
            assertTrue(preview.effects.videoEffects.any { it is CanvasBackgroundEffect })
            assertTrue(preview.effects.videoEffects.any { it is FrameDropEffect })
            val export = timelineComposition(saved, timeline, { url }, exportFps = saved.canvasFor(timeline).exportFps) {
                clip, start -> GradeEffect(looks, clip, start)
            }
            assertTrue(export.effects.videoEffects.any { it is CanvasBackgroundEffect })
            assertTrue(export.sequences.single().editedMediaItems.single().effects.videoEffects.any { it is ExportFrameGrid })
        } finally {
            store.remove(project)
        }
    }

    @Test
    fun reopenLegacyCurvesAndRoundTripNewControlPointPositions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val records = context.getSharedPreferences("video_projects", Context.MODE_PRIVATE)
        val store = ProjectStore(context)
        val id = UUID.randomUUID().toString()
        val legacy = """{"name":"Curve test","kind":"Photo","advanced":{"curves":{"Master":[0,0.25,0.7,0.75,1]}}}"""
        try {
            check(records.edit().putString(id, legacy).commit())
            val project = store.list().single { it.id == id }
            val curve = project.grade.advanced.curves.getValue(CurveChannel.Master)
            assertEquals(0.5039286f, curve.sample(0.375f), 0.00001f)

            val (updated, _) = curve.addPoint(ToneCurvePoint(0.62f, 0.34f))
            val edited = project.copy(grade = project.grade.copy(
                advanced = project.grade.advanced.withCurve(CurveChannel.Master, updated),
            ))
            store.save(edited)
            assertEquals(edited, store.list().single { it.id == id })
        } finally {
            records.edit().remove(id).commit()
        }
    }

    @Test
    fun saveAndReopenLayerPlacementTrackNamesClipLocksAndMarkers() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ProjectStore(context)
        val id = UUID.randomUUID().toString()
        val asset = VideoAsset(id, "Source", 2_000, 40, 1280, 720, true)
        val clip = asset.fullClip(UUID.randomUUID().toString()).copy(audioSeparated = true, locked = true)
        val sound = clip.copy(id = UUID.randomUUID().toString(), audioOnly = true, audioSeparated = false,
            audio = ClipAudio(effects = ClipAudioEffects(tone = AudioVoicePreset.Warm.tone)))
        val timeline = VideoTimeline(
            listOf(clip),
            mainTrack = TrackSettings(hidden = true, color = LayerColor.Blue, height = TrackHeight.Tall, name = "Main edit"),
            layers = listOf(TimelineTrackLayer("audio", TimelineMedia.Audio,
                TrackSettings.defaults(TimelineMedia.Audio).copy(name = "Music"), listOf(PlacedClip(sound, 600)))),
            markers = listOf(TimelineMarker("beat", 350, "Beat", MarkerColor.Blue)),
            layerOrder = listOf("audio", MainTrackId),
        )
        val project = SavedProject(id, "Timeline test", assets = mapOf(id to asset), timeline = timeline)
        try {
            store.save(project)
            assertEquals(project, store.list().single { it.id == id })
        } finally {
            store.remove(project)
        }
    }

    @Test
    fun clipAnimationKeepsLegacyFramesAlongsideCurvesTransformAndEasing() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val records = context.getSharedPreferences("video_projects", Context.MODE_PRIVATE)
        val store = ProjectStore(context)
        val id = UUID.randomUUID().toString()
        val asset = VideoAsset(id, "Source", 2_000, 40, 1280, 720, true)
        val curve = CurveProperty(CurveChannel.Master)
        val changed = ToneCurve.neutral.addPoint(ToneCurvePoint(.4f, .8f)).first
        val animation = GradeAnimation()
            .put(Adjustment.Exposure, 80, .8f)
            .put(curve, 120, ToneCurve.neutral).put(curve, 520, changed)
            .interpolation(curve, 120, KeyframeInterpolation.EaseOut)
            .put(FramingControl.Zoom, 120, 180f)
        val clip = asset.fullClip(id).copy(animation = animation)
        val project = SavedProject(id, "Keyframes", assets = mapOf(id to asset), timeline = VideoTimeline(listOf(clip)))
        try {
            store.save(project)
            val reopened = store.list().single { it.id == id }
            assertEquals(project, reopened)
            assertEquals(.8f, reopened.timeline!!.clips.single().gradeAt(600)[Adjustment.Exposure], 0f)
        } finally {
            records.edit().remove(id).commit()
        }
    }

    @Test
    fun savesFinishingWarperRelightAndQualifiedMaskAnimation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ProjectStore(context)
        val id = UUID.randomUUID().toString()
        val asset = VideoAsset(id, "Source", 2_000, 40, 1280, 720, false)
        val mask = MaskedGrade(UUID.randomUUID().toString(),
            LocalMask().freehand(listOf(MaskUv(.2f, .3f), MaskUv(.8f, .3f), MaskUv(.5f, .8f))),
            qualifier = MaskQualifier(hue = .8f, width = .22f))
        val warp = WarpPoint(WarpPlane.ChromaLuma, MaskUv(.8f, .2f), MaskUv(.5f, .3f))
        val grade = GradeSettings(
            finishing = mapOf(FinishControl.Grain to 70f, FinishControl.Vignette to -60f),
            warps = listOf(warp), masks = listOf(mask), warpPreservesLuma = false,
            relight = RelightSettings(UUID.randomUUID().toString(), listOf(SceneLight(
                intensity = -.6f, radius = 1.2f, exposure = 2.2f, name = "Window", maskId = mask.id,
                filter = 0xff6699ee.toInt(), tint = -.32f, falloff = .8f, feather = .3f, spotReach = .61f,
                aimX = -.15f, aimY = 1.25f, shadowResponse = .75f, specular = .2f, roughness = .4f, lightWrap = .65f)),
                highlightProtection = .72f, blackProtection = .25f, enabled = false, highQuality = true),
            cutout = BackgroundRemoval(CutoutMode.Lasso, lasso = mask.mask)
                .correctOutline(700, mask.mask.copy(center = MaskUv(.65f, .5f)))
                .copy(strokes = listOf(CutoutStroke(CutoutBrush.Remove, listOf(MaskUv(.6f, .65f)), .04f, 16f / 9f, 690, 730)),
                    trackingLostMs = 1_500),
        )
        val property = MaskLayerControl(mask.id, Adjustment.Exposure)
        val curve = CurveProperty(CurveChannel.HueVsLuma, mask.id)
        val changed = curve.channel.neutral.addPoint(ToneCurvePoint(.4f, .8f)).first
        val exposure = RelightLightExposure(grade.relight.lights.single().id)
        val strength = RelightLightProperty(exposure.lightId, RelightField.Intensity)
        val animation = GradeAnimation().put(property, 120, 1.2f).put(curve, 160, changed)
            .put(exposure, 400, 1.4f).put(exposure, 1_200, 2.4f)
            .put(strength, 400, -.2f).put(strength, 1_200, -.8f)
            .put(RelightFilter(exposure.lightId), 400, 0xffff0000.toInt())
            .put(RelightFilter(exposure.lightId), 1200, 0xff0000ff.toInt())
        val clip = asset.fullClip(id, grade).copy(animation = animation)
        val project = SavedProject(id, "Color workspace", grade = grade, assets = mapOf(id to asset), timeline = VideoTimeline(listOf(clip)))
        try {
            store.save(project)
            val reopened = store.list().single { it.id == id }
            assertEquals(project, reopened)
            val light = reopened.timeline!!.clips.single().gradeAt(800).relight.lights.single()
            assertEquals(0xff800080.toInt(), light.filter)
            assertEquals(1.9f, light.exposure, .001f)
            assertEquals(-.5f, light.intensity, .001f)
        } finally {
            store.remove(project)
        }
    }

    @Test
    fun preservesSavedHdrMetadataAndChoosesTheRequestedExportMode() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ProjectStore(context)
        val id = UUID.randomUUID().toString()
        val asset = VideoAsset(id, "HDR source", 2_000, 40, 1280, 720, false, videoColor = VideoColor.Hdr10)
        val stillId = UUID.randomUUID().toString()
        val still = asset.copy(id = stillId, durationMs = FreezeDurationRange.last)
        val clip = asset.fullClip(id)
        val hold = VideoClip(stillId, stillId, 0, 1_500, freezeSourceMs = 500)
        val timeline = VideoTimeline(listOf(clip, hold))
        val project = SavedProject(id, asset.name, assets = mapOf(id to asset, stillId to still), timeline = timeline)
        try {
            store.save(project)
            assertEquals(project, store.list().single { it.id == id })
            val looks = LookLibrary(context)
            val fixture = android.net.Uri.parse("file:///hdr-fixture.mp4")
            val native = timelineComposition(project, timeline, { fixture }) { item, start ->
                GradeEffect(looks, item, start)
            }
            val sdr = timelineComposition(project, timeline, { fixture }, outputColor = VideoColor.Sdr) { item, start ->
                GradeEffect(looks, item, start)
            }
            assertEquals(Composition.HDR_MODE_KEEP_HDR, native.hdrMode)
            assertEquals(1_500L, native.sequences.single().editedMediaItems.last().mediaItem.clippingConfiguration.endPositionMs)
            assertEquals(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL, sdr.hdrMode)
            val freeze = hdrFreezeComposition(asset, fixture, 500_000, 25.0, ExportDimensions(1280, 720))
            val source = freeze.sequences.single().editedMediaItems.single()
            assertEquals(Composition.HDR_MODE_KEEP_HDR, freeze.hdrMode)
            assertEquals(FreezeDurationRange.last * 1_000, source.effects.videoEffects.last().getDurationAfterEffectApplied(1))
        } finally {
            store.remove(project)
        }
    }

    @Test
    fun normalVideoWithSoundBuildsTheImportPreviewComposition() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val asset = VideoAsset("source", "Source", 2_000, 33, 1280, 720, true)
        val timeline = VideoTimeline(listOf(asset.fullClip("clip")))
        val project = SavedProject(asset.id, asset.name, assets = mapOf(asset.id to asset), timeline = timeline)
        val looks = LookLibrary(context)
        val composition = timelineComposition(
            project, timeline, { android.net.Uri.parse("file:///source.mp4") },
            meter = ClipAudioMeter({ false }) { _, _ -> },
            liveAudio = { null },
        ) { clip, start -> GradeEffect(looks, clip, start) }

        val sequence = composition.sequences.single()
        assertEquals(setOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO), sequence.trackTypes)
        val mixer = sequence.editedMediaItems.single().effects.audioProcessors
            .filterIsInstance<ChannelMixingAudioProcessor>().single()
        val mono = AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT)
        val stereo = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)
        assertEquals(2, mixer.configure(mono).channelCount)
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, mixer.configure(stereo))
    }


    @Test
    fun layerOrderAndLinkedAudioReachPreviewAndExport() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val asset = VideoAsset("video", "Source", 2000, 40, 1280, 720, true)
        val project = SavedProject(asset.id, "Layers test", assets = mapOf(asset.id to asset))
        val timeline = VideoTimeline(listOf(asset.fullClip("main")), layers = listOf(
            TimelineTrackLayer("overlay", TimelineMedia.Overlay, items = listOf(PlacedClip(asset.fullClip("overlay-clip"), 0))),
        ))
        val looks = LookLibrary(context)
        for (fps in listOf(null, 25.0)) {
            fun build(edit: VideoTimeline) = timelineComposition(
                project, edit, { android.net.Uri.parse("file:///video.mp4") },
                clockUri = { android.net.Uri.parse("file:///clock.png") }, exportFps = fps,
            ) { clip, start -> GradeEffect(looks, clip, start) }
            val raised = timeline.moveLayer(MainTrackId, -1)
            assertEquals("overlay-clip", build(timeline).sequences[1].editedMediaItems.first().mediaItem.mediaId)
            assertEquals("main", build(raised).sequences[1].editedMediaItems.first().mediaItem.mediaId)
            val hidden = build(raised.copy(mainTrack = TrackSettings(hidden = true)))
            assertEquals(2, hidden.sequences.size)
            assertEquals("overlay-clip", hidden.sequences.last().editedMediaItems.first().mediaItem.mediaId)
        }
    }

    @Test
    fun compositionKeepsAudioSeparateAndIncludesLeadingVideoGap() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val video = VideoAsset("video", "Source", 5_000, 40, 1920, 1080, true)
        val still = VideoAsset("image", "Image", 10_000, 33, 600, 900, false, TimelineMedia.Image)
        val main = video.fullClip("main").copy(audioSeparated = true)
        val audio = main.copy(id = "audio", audioSeparated = false, audioOnly = true)
        val image = VideoClip("image-clip", still.id, 0, 1_500)
        val timeline = VideoTimeline(
            listOf(main), layers = listOf(
                TimelineTrackLayer("image", TimelineMedia.Image, items = listOf(PlacedClip(image, 700))),
                TimelineTrackLayer("sound", TimelineMedia.Audio, items = listOf(PlacedClip(audio, 0))),
            ),
        )
        val project = SavedProject(video.id, "Timeline test", assets = mapOf(video.id to video, still.id to still))
        val looks = LookLibrary(context)
        val composition = timelineComposition(
            project, timeline, { asset -> android.net.Uri.parse("file:///${asset.id}") },
            clockUri = { android.net.Uri.parse("file:///clock.png") },
        ) { clip, start ->
            GradeEffect(looks, clip, start)
        }
        assertEquals(4, composition.sequences.size)
        assertEquals(setOf(C.TRACK_TYPE_VIDEO), composition.sequences.first().trackTypes)
        assertEquals(700_000L, composition.sequences[1].editedMediaItems.first().durationUs)
        assertEquals("image-clip", composition.sequences[1].editedMediaItems[1].mediaItem.mediaId)
        assertTrue(composition.sequences[2].editedMediaItems.first().removeAudio)
        assertEquals(setOf(C.TRACK_TYPE_AUDIO), composition.sequences.last().trackTypes)
    }

    @Test
    fun centeredTransitionPersistsAndBuildsTwoPictureLanesWithOriginalAudio() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ProjectStore(context)
        val id = UUID.randomUUID().toString()
        val source = VideoAsset(id, "Footage", 2_000, 40, 1280, 720, true)
        val first = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()
        val timeline = VideoTimeline(listOf(source.fullClip(first), source.fullClip(second)))
            .withTransition(ClipTransition(first, second, TransitionStyle.Black, 480, centered = true))
        val project = SavedProject(id, "Transitions", assets = mapOf(id to source), timeline = timeline)
        try {
            store.save(project)
            assertEquals(project, store.list().single { it.id == id })
            val looks = LookLibrary(context)
            val composition = timelineComposition(
                project, timeline, { android.net.Uri.parse("file:///clip.mp4") },
                clockUri = { android.net.Uri.parse("file:///clock.png") },
            ) { clip, start -> GradeEffect(looks, clip, start) }
            assertEquals(List(3) { setOf(C.TRACK_TYPE_VIDEO) } + listOf(setOf(C.TRACK_TYPE_AUDIO)),
                composition.sequences.map { it.trackTypes })
            val outgoing = composition.sequences[1].editedMediaItems.first()
            val incoming = composition.sequences[2].editedMediaItems
            assertTrue(outgoing.removeAudio)
            assertTrue(outgoing.speedProvider != SpeedProvider.DEFAULT)
            assertEquals(1_760_000L, incoming.first().durationUs)
            assertTrue(incoming[1].removeAudio)
            assertTrue(incoming[1].speedProvider != SpeedProvider.DEFAULT)
            val audio = composition.sequences[3].editedMediaItems
            assertEquals(listOf(first, second), audio.map { it.mediaItem.mediaId })
            assertTrue(audio.all { it.removeVideo && it.speedProvider == SpeedProvider.DEFAULT && it.durationUs == 2_000_000L })
            assertTrue(composition.effects.videoEffects.any { it is VideoBlendEffect })
        } finally {
            store.remove(project)
        }
    }

    @Test
    fun reducedPreviewScalesBothTransitionInputsAndExportUsesOriginalResolution() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = VideoAsset("source", "4K", 2_000, 40, 3840, 2160, true)
        val timeline = VideoTimeline(listOf(source.fullClip("first"), source.fullClip("second")))
            .withTransition(ClipTransition("first", "second", TransitionStyle.SlideLeft, 480))
        val project = SavedProject(source.id, "4K transition", assets = mapOf(source.id to source), timeline = timeline)
        val looks = LookLibrary(context)
        fun compose(limit: Int? = null, fps: Double? = null) = timelineComposition(
            project, timeline, { android.net.Uri.parse("file:///source.mp4") },
            clockUri = { android.net.Uri.parse("file:///clock.png") },
            previewLongEdge = limit,
            exportFps = fps,
        ) { clip, start -> GradeEffect(looks, clip, start) }
        for ((limit, expectedSize) in listOf(1920 to Size(1920, 1080), 960 to Size(960, 540))) {
            val composition = compose(limit)
            val inputs = composition.sequences.drop(1).take(2)
                .flatMap { it.editedMediaItems }.filter { it.mediaItem.mediaId in setOf("first", "second") }
            assertEquals(2, inputs.size)
            for (input in inputs) {
                val resize = input.effects.videoEffects.first() as PreviewResolutionEffect
                assertEquals(expectedSize, resize.configure(source.width, source.height))
            }
        }
        for (composition in listOf(compose(), compose(limit = 960, fps = 25.0))) {
            assertTrue(composition.sequences.flatMap { it.editedMediaItems }.none { item ->
                item.effects.videoEffects.any { it is PreviewResolutionEffect }
            })
        }
    }

    @Test
    fun transitionPreviewAndExportKeepSplitSourceAudioContinuous() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = VideoAsset("source", "Video with audio", 4_000, 40, 1920, 1080, true)
        val timeline = VideoTimeline(listOf(source.fullClip("before")))
            .split(2_000, "after", source.frameMs)
            .withTransition(ClipTransition("before", "after", TransitionStyle.SlideLeft, 480))
        val project = SavedProject(source.id, source.name, assets = mapOf(source.id to source), timeline = timeline)
        val uri = android.net.Uri.parse("file:///source.mp4")
        val frames = TransitionPreviewFrames(context) { uri }
        val looks = LookLibrary(context)
        fun verifyAudio(composition: Composition) {
            val sequence = composition.sequences.single { it.trackTypes == setOf(C.TRACK_TYPE_AUDIO) }
            val audio = sequence.editedMediaItems.single()
            assertTrue(audio.removeVideo && !audio.removeAudio && audio.speedProvider == SpeedProvider.DEFAULT)
            assertEquals(4_000_000L, audio.durationUs)
            assertEquals(0L, audio.mediaItem.clippingConfiguration.startPositionMs)
        }
        for ((limit, show) in listOf(null to true, 1920 to true, 960 to true, 960 to false)) {
            val composition = timelineComposition(project, timeline, { uri }, previewLongEdge = limit,
                transitionPreview = frames, showPreviewTransitions = show) { clip, start ->
                GradeEffect(looks, clip, start)
            }
            assertEquals(2, composition.sequences.size)
            val playback = composition.sequences.first()
            assertEquals(setOf(C.TRACK_TYPE_VIDEO), playback.trackTypes)
            assertEquals(listOf("before", "after"), playback.editedMediaItems.map { it.mediaItem.mediaId })
            for (item in playback.editedMediaItems) {
                assertTrue(item.removeAudio && !item.removeVideo && item.speedProvider == SpeedProvider.DEFAULT)
                assertEquals(show, item.effects.videoEffects.any { it is TransitionPreviewEffect })
            }
            assertEquals(listOf(0L, 2_000L), playback.editedMediaItems.map { it.mediaItem.clippingConfiguration.startPositionMs })
            verifyAudio(composition)
        }
        val export = timelineComposition(project, timeline, { uri }, clockUri = { uri }, exportFps = 25.0) { clip, start ->
            GradeEffect(looks, clip, start)
        }
        assertTrue(export.effects.videoEffects.any { it is VideoBlendEffect })
        verifyAudio(export)
    }

    @Test
    fun speedAndFreezeRoundTripAndBuildTheSameTimingForPlaybackAndExport() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ProjectStore(context)
        val id = UUID.randomUUID().toString()
        val stillId = UUID.randomUUID().toString()
        val source = VideoAsset(id, "Footage", 4_000, 40, 1920, 1080, true)
        val still = VideoAsset(stillId, "Freeze frame", 10_000, 40, 1920, 1080, false, TimelineMedia.Image)
        val clips = listOf(
            VideoClip(UUID.randomUUID().toString(), source.id, 1_000, 3_000, speed = 2_000),
            VideoClip(stillId, stillId, 0, 1_500, freezeSourceMs = 3_000),
        )
        val timeline = VideoTimeline(clips)
        val project = SavedProject(id, source.name, assets = mapOf(id to source, stillId to still), timeline = timeline)
        try {
            store.save(project)
            assertEquals(project, store.list().single { it.id == id })
            val edited = project.copy(timeline = timeline.mapClip(clips.first().id) {
                it.copy(speedPoints = listOf(
                    SpeedPoint(1_000, 1_000, SpeedEase.Bezier, outgoing = SpeedHandle(.42, -1.0)),
                    SpeedPoint(3_000, 2_000, incoming = SpeedHandle(.23, .5)),
                ), opticalFlow = true, opticalFlowQuality = OpticalFlowQuality.High)
            })
            store.save(edited)
            assertEquals(edited, store.list().single { it.id == id })
            val looks = LookLibrary(context)
            for (fps in listOf(null, 25.0)) {
                val composition = timelineComposition(
                    project, timeline, { android.net.Uri.parse("file:///${it.id}") }, exportFps = fps,
                ) { clip, start -> GradeEffect(looks, clip, start) }
                val sequence = composition.sequences.single()
                assertEquals(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO), sequence.trackTypes)
                val (normal, hold) = sequence.editedMediaItems
                assertEquals(1_000L, normal.mediaItem.clippingConfiguration.startPositionMs)
                assertEquals(3_000L, normal.mediaItem.clippingConfiguration.endPositionMs)
                assertEquals(2f, normal.speedProvider.getSpeed(0), 0f)
                assertTrue(!normal.removeAudio)
                assertEquals(MimeTypes.IMAGE_PNG, hold.mediaItem.localConfiguration?.mimeType)
                assertEquals(1_500_000L, hold.durationUs)
                assertTrue(hold.removeAudio)
            }
        } finally {
            store.remove(project)
        }
    }

    @Test
    fun offlineSoundsHaveAnUncompressedFileForEachCatalogItem() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val catalog = readSoundEffects(assets)
        assertEquals(624, catalog.size)
        assertEquals(catalog.size, catalog.map { it.id }.toSet().size)
        for (sound in catalog) assets.openFd(sound.path).use { assertTrue(it.length > 0) }
    }

}
