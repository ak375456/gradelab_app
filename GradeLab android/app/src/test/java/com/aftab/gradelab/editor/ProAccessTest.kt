package com.aftab.gradelab.editor

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class ProAccessTest {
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
}
