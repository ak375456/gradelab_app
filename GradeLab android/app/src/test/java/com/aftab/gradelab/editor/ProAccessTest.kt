package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class ProAccessTest {
    @Test fun exportListsEveryOutputChoiceAndVisibleEffectOnce() {
        val grade = GradeSettings(look = BundledLook("Urban_cowboy.CUBE"), finishing = mapOf(
            FinishControl.Grain to 12f, FinishControl.NoiseLuma to 20f, FinishControl.TemporalChroma to 10f))
        val clip = VideoClip("first", "asset", 0, 1000, grade,
            animation = GradeAnimation().put(FinishControl.Glow, 0, 0f)
                .put(FinishControl.Glow, 500, 35f).put(FinishControl.Glow, 1000, 0f))
        val second = clip.copy(id = "second", reframe = ClipReframe())
        val hidden = clip.copy(id = "hidden", grade = GradeSettings(finishing = mapOf(FinishControl.Bloom to 10f)))
        val edit = EditorEdit(timeline = VideoTimeline(listOf(clip, second), layers = listOf(
            TimelineTrackLayer("hidden", TimelineMedia.Overlay, TrackSettings(hidden = true), listOf(PlacedClip(hidden, 0))),
            TimelineTrackLayer("sound", TimelineMedia.Audio, items = listOf(PlacedClip(hidden.copy(id = "audio"), 0))))))
        val size = ExportDimensions(3840, 2160)
        val config = ExportState.Configuring(MediaKind.Video, size, usage = edit.proUsage())
        val video = ExportSettings.Video(size, VideoQuality.High, fps = 60.0, manualBitrate = 20_000_000)
        val features = proExportFeatures(video, config)
        assertEquals(listOf(ProExportFeature.Resolution, ProExportFeature.FrameRate, ProExportFeature.Bitrate,
            ProExportFeature.PremiumLook, ProExportFeature.Noise, ProExportFeature.Grain, ProExportFeature.Glow,
            ProExportFeature.Reframe), features.toList())
        assertEquals(features.paywallMessage(), proExportRequirement(video, config, edit))
        val freeOutput = video.copy(size = ExportDimensions(1080, 1920), fps = 30.0, manualBitrate = null)
        assertEquals(config.usage.features, proExportFeatures(freeOutput, config))
        assertNull(proExportRequirement(freeOutput, config, EditorEdit()))
    }

    @Test fun isolatedClipOmitsUnrelatedEdits() {
        val free = VideoClip("first", "asset", 0, 1000)
        val timeline = VideoTimeline(listOf(free, free.copy(id = "other", reframe = ClipReframe())))
        val isolated = timeline.isolateVisualClip(requireNotNull(timeline.findClip(free.id)))
        assertEquals(setOf(ProExportFeature.Reframe), EditorEdit(timeline = timeline).proUsage().features)
        assertTrue(EditorEdit(timeline = isolated).proUsage().features.isEmpty())
    }

    @Test fun photoAndCubeListOnlyWhatEachFileIncludes() {
        val grade = GradeSettings(look = ImportedLook(java.util.UUID.randomUUID()), filmPrint = FilmPrint(FilmStock.Daylight))
        val size = ExportDimensions(6000, 4000)
        val config = ExportState.Configuring(MediaKind.Photo, size, usage = EditorEdit(photoGrade = grade).proUsage())
        val photo = ExportSettings.Photo(size, 92, ExportFileType.Png)
        assertEquals(setOf(ProExportFeature.Png, ProExportFeature.CustomLut, ProExportFeature.Bloom,
            ProExportFeature.Grain, ProExportFeature.Halation), proExportFeatures(photo, config))
        assertEquals(config.usage.features, proExportFeatures(photo.copy(type = ExportFileType.Jpeg), config))
        assertEquals(setOf(ProExportFeature.CustomLut), proGradeFeatures(grade.cubeGrade(true)))
        assertTrue(proGradeFeatures(grade.cubeGrade(false)).isEmpty())
    }

    @Test fun cinemaDNARequiresProForVisibleVideoPhotoAndLut() {
        val dna = requireNotNull(CinemaDNA.match(IntArray(10) { 0xff808080.toInt() }, IntArray(10) { 0xff456677.toInt() }))
        val grade = GradeSettings(cinemaDNA = dna)
        val size = ExportDimensions(1920, 1080)
        val config = ExportState.Configuring(MediaKind.Video, size, canvasFps = 30.0)
        val settings = ExportSettings.Video(size, VideoQuality.High, fps = 30.0)
        val timeline = VideoTimeline(listOf(VideoClip("clip", "asset", 0, 1000, grade)))
        val photo = ExportState.Configuring(MediaKind.Photo, size, canvasFps = 30.0)
        val jpeg = ExportSettings.Photo(size, 92)
        assertTrue(CinemaDNAProMessage == proGradeRequirement(grade.cubeGrade(includeLook = false)))
        assertTrue(CinemaDNAProMessage == proExportRequirement(settings, config, EditorEdit(timeline = timeline)))
        assertTrue(CinemaDNAProMessage == proExportRequirement(jpeg, photo, EditorEdit(photoGrade = grade)))
        assertNull(proExportRequirement(settings, config, EditorEdit(timeline = timeline.copy(
            mainTrack = timeline.mainTrack.copy(hidden = true)))))
        assertNull(proExportRequirement(jpeg, photo, EditorEdit(photoGrade = grade.copy(cinemaDNA = null))))
    }

    @Test fun savedProjectFontsAreCheckedAndHiddenTracksDoNotBlockExport() {
        val size = ExportDimensions(1920, 1080)
        val config = ExportState.Configuring(MediaKind.Video, size, canvasFps = 30.0)
        val settings = ExportSettings.Video(size, VideoQuality.High, fps = 30.0)
        val text = VideoClip("title", "text", 0, 1000, textLayer = TextLayer(font = "BrunoAce-Regular.ttf"))
        val track = TimelineTrackLayer("titles", TimelineMedia.Text, items = listOf(PlacedClip(text, 0)))
        val timeline = VideoTimeline(emptyList(), layers = listOf(track))
        assertNotNull(proExportRequirement(settings, config, EditorEdit(timeline = timeline)))
        assertNull(proExportRequirement(settings, config, EditorEdit(timeline = timeline.copy(
            layers = listOf(track.copy(settings = track.settings.copy(hidden = true)))))))
        val freeText = text.copy(textLayer = TextLayer(font = "Inter-Regular.ttf"))
        assertNull(proExportRequirement(settings, config, EditorEdit(timeline = timeline.copy(
            layers = listOf(track.copy(items = listOf(PlacedClip(freeText, 0))))))))
    }
    @Test fun fullResolutionJpegIsFreeButOtherPhotoFormatsRequirePro() {
        val size = ExportDimensions(6000, 4000)
        val config = ExportState.Configuring(MediaKind.Photo, size, canvasFps = 30.0)
        val jpeg = ExportSettings.Photo(size, 92)
        assertNull(proExportRequirement(jpeg, config, EditorEdit()))
        assertNotNull(proExportRequirement(jpeg.copy(type = ExportFileType.Png), config, EditorEdit()))
        assertNotNull(proExportRequirement(jpeg.copy(type = ExportFileType.Heic), config, EditorEdit()))
    }

    @Test fun explicitlySelectedFrameRateRequiresProEvenWhenMatchingSource() {
        val size = ExportDimensions(1920, 1080)
        val config = ExportState.Configuring(MediaKind.Video, size, canvasFps = 30.0)
        val settings = ExportSettings.Video(size, VideoQuality.High, fps = 30.0, customFrameRate = true)
        assertNotNull(proExportRequirement(settings, config, EditorEdit()))
    }

    @Test fun bundledDisplayFontsAndImportsMatchIosAccessPolicy() {
        for (font in listOf("BrunoAce-Regular.ttf", "Doto Rounded", "Playwrite_US_Modern.ttf", "import/custom")) {
            assertTrue(font, proFontRequiresAccess(font))
        }
        for (font in listOf("Roboto-Regular.ttf", "InterVariable.ttf", "Montserrat Bold", "Playfair Display", "System")) {
            assertFalse(font, proFontRequiresAccess(font))
        }
        assertFalse(proFontRequiresAccess(null))
    }

    @Test fun neutralWarperPointsDoNotRequirePro() {
        val point = WarpPoint(WarpPlane.HueSaturation, MaskUv(.4f, .5f))
        val grade = GradeSettings(warps = listOf(point))
        assertNull(proGradeRequirement(grade))
        assertNotNull(proGradeRequirement(grade.copy(warps = listOf(point.copy(target = MaskUv(.6f, .5f))))))
        assertNull(proGradeRequirement(grade.copy(warps = listOf(point.copy(target = MaskUv(.6f, .5f), weight = 0f)))))
    }
    @Test fun freeExportAndPremiumOutputSettingsAreCheckedAtExport() {
        val size = ExportDimensions(1920, 1080)
        val config = ExportState.Configuring(MediaKind.Video, size, canvasFps = 30.0)
        val free = ExportSettings.Video(size, VideoQuality.High, fps = 30.0)
        assertNull(proExportRequirement(free, config, EditorEdit()))
        assertNotNull(proExportRequirement(free.copy(size = ExportDimensions(3840, 2160)), config, EditorEdit()))
        assertNotNull(proExportRequirement(free.copy(fps = 60.0), config, EditorEdit()))
        assertNotNull(proExportRequirement(free.copy(manualBitrate = 20_000_000), config, EditorEdit()))
        assertNotNull(proExportRequirement(free.copy(codec = VideoCodec.ProRes422), config, EditorEdit()))
    }

    @Test fun freeLooksAndTechnicalConversionsExportWithoutPro() {
        for (name in listOf("Soft_Film.cube", "Vintage_Fox.cube", "Apple_Log_To_Rec_709.cube", "SLog3_Cine709.cube")) {
            assertNull(proGradeRequirement(GradeSettings(look = BundledLook(name))))
        }
    }

    @Test fun premiumLookRequiresProOnlyWhenItAffectsTheImage() {
        val grade = GradeSettings(look = BundledLook("Urban_cowboy.CUBE"))
        assertNotNull(proGradeRequirement(grade))
        assertNull(proGradeRequirement(grade.copy(intensity = 0)))
    }

    @Test fun neutralColorCurvesAndToneCurvesStayFree() {
        val neutral = GradeSettings(advanced = AdvancedGrade(curves = mapOf(CurveChannel.HueVsHue to CurveChannel.HueVsHue.neutral)))
        assertNull(proGradeRequirement(neutral))
        val active = CurveChannel.Master.neutral.addPoint(ToneCurvePoint(.5f, .7f)).first
        assertNull(proGradeRequirement(GradeSettings(advanced = AdvancedGrade(curves = mapOf(CurveChannel.Master to active)))))
        val color = CurveChannel.HueVsHue.neutral.addPoint(ToneCurvePoint(.5f, .7f)).first
        assertNotNull(proGradeRequirement(GradeSettings(advanced = AdvancedGrade(curves = mapOf(CurveChannel.HueVsHue to color)))))
    }

    @Test fun noiseRadiusAloneAndFreeFinishingControlsStayFree() {
        val grade = GradeSettings(finishing = mapOf(FinishControl.NoiseRadius to 70f,
            FinishControl.Fade to 20f, FinishControl.Sharpen to 30f))
        assertNull(proGradeRequirement(grade))
        assertNotNull(proGradeRequirement(grade.copy(finishing = grade.finishing + (FinishControl.NoiseLuma to 10f))))
        assertNotNull(proGradeRequirement(grade.copy(finishing = grade.finishing + (FinishControl.Bloom to 10f))))
    }

    @Test fun tungstenTextureIsIndependentOfSlidersAndCanBeRemovedWithoutLosingColor() {
        val film = FilmPrint(FilmStock.Tungsten)
        val grade = GradeSettings(filmPrint = film)
        val clip = VideoClip("clip", "asset", 0, 2466, grade)
        fun edit(print: FilmPrint) = EditorEdit(timeline = VideoTimeline(listOf(
            clip.copy(grade = grade.copy(filmPrint = print)))))
        val usage = edit(film).proUsage()
        assertTrue(usage.direct.isEmpty())
        assertEquals(mapOf(FilmStock.Tungsten to setOf(ProExportFeature.Bloom, ProExportFeature.Halation,
            ProExportFeature.Grain)), usage.film)
        val resolved = grade.resolvingFilm()
        assertEquals(20f, FinishControl.Bloom.value(resolved))
        assertEquals(42f, FinishControl.Halation.value(resolved))
        assertEquals(32f, FinishControl.Grain.value(resolved))
        val free = film.withoutTexture()
        val colorOnly = grade.copy(filmPrint = free).resolvingFilm()
        assertEquals(resolved.adjustments, colorOnly.adjustments)
        assertEquals(6f, FinishControl.Fade.value(colorOnly))
        assertTrue(edit(free).proUsage().features.isEmpty())
        assertTrue(edit(film.copy(mix = 0f)).proUsage().features.isEmpty())
        val size = ExportDimensions(1280, 720)
        val config = ExportState.Configuring(MediaKind.Video, size, usage = usage)
        assertNull(proExportRequirement(ExportSettings.Video(size, VideoQuality.High, fps = config.canvasFps),
            config, edit(free)))
    }

    @Test fun sameEffectFromTwoSourcesCountsOnceAndManualBloomSurvivesRemoval() {
        val film = FilmPrint(FilmStock.Tungsten, mix = .5f)
        val grade = GradeSettings(filmPrint = film, finishing = mapOf(FinishControl.Bloom to 8f))
        val usage = EditorEdit(photoGrade = grade).proUsage()
        assertEquals(3, usage.features.size)
        assertEquals(setOf(ProExportFeature.Bloom), usage.direct)
        assertEquals(18f, FinishControl.Bloom.value(grade.resolvingFilm()))
        val cleared = grade.copy(filmPrint = film.withoutTexture())
        assertEquals(8f, FinishControl.Bloom.value(cleared.resolvingFilm()))
        assertEquals(usage.direct, proGradeFeatures(cleared))
    }

    @Test fun zeroKeyframesOverridePaidBaseButAnActiveMiddleFrameStillCounts() {
        val control = FinishControl.Bloom
        val clip = VideoClip("clip", "asset", 0, 1000, GradeSettings(finishing = mapOf(control to 20f)),
            animation = GradeAnimation().put(control, 0, 0f).put(control, 1000, 0f))
        fun usage(video: VideoClip) = EditorEdit(timeline = VideoTimeline(listOf(video))).proUsage()
        assertTrue(usage(clip).features.isEmpty())
        val trimmed = clip.copy(animation = clip.animation.put(control, 999, 0f).put(control, 1000, 20f))
        assertTrue(usage(trimmed).features.isEmpty())
        val active = clip.copy(animation = clip.animation.put(control, 500, 10f))
        assertEquals(setOf(ProExportFeature.Bloom), usage(active).direct)
    }
}
