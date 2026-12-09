package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportSettingsTest {
    @Test
    fun resolutionPresetsKeepTheCanvasOrientationAndAspect() {
        assertEquals(ExportDimensions(1920, 1080), VideoResolution.FullHd.dimensions(ExportDimensions(3840, 2160), null))
        assertEquals(ExportDimensions(1080, 1920), VideoResolution.FullHd.dimensions(ExportDimensions(2160, 3840), null))
        assertEquals(ExportDimensions(3840, 2880), VideoResolution.UltraHd.dimensions(ExportDimensions(640, 480), null))
    }

    @Test
    fun customEdgesAreBoundedAndResolveToEvenDimensions() {
        assertEquals(ExportDimensions(1282, 720), VideoResolution.Custom.dimensions(ExportDimensions(1920, 1080), 1281))
        assertNull(VideoResolution.Custom.dimensions(ExportDimensions(1920, 1080), 63))
        assertNull(VideoResolution.Custom.dimensions(ExportDimensions(1920, 1080), 7681))
    }

    @Test
    fun photoKeepsItsOriginalDimensionsWhenMemoryBudgetAllows() {
        val original = ExportDimensions(4000, 3000)
        assertEquals(listOf(original), photoExportSizes(original, 20_000_000))
        val large = ExportDimensions(8000, 6000)
        val full = photoExportSizes(large, 60_000_000)
        assertEquals(large, full.first())
        assertTrue(ExportDimensions(4096, 3072) in full)
        val limited = photoExportSizes(large, 20_000_000)
        assertTrue(large !in limited && limited.first().longEdge > 4096)
        assertTrue(limited.all { it.pixels <= 20_000_000 })
        assertEquals(listOf(ExportDimensions(1, 1)), photoExportSizes(large, 1))
    }

    @Test
    fun manualBitrateOverridesQualityAndEstimateAccountsForAudio() {
        val size = ExportDimensions(1920, 1080)
        val settings = ExportSettings.Video(size, VideoQuality.Maximum, fps = 30.0, manualBitrate = 20_000_000)
        assertEquals(20_000_000, settings.bitrate)
        assertEquals(2_532_000L, settings.estimateBytes(1000, true))
        val high = VideoQuality.High.bitrate(size, 30.0, VideoCodec.Hevc)
        assertTrue(high > VideoQuality.Compact.bitrate(size, 30.0, VideoCodec.Hevc))
        assertTrue(high < VideoQuality.High.bitrate(size, 60.0, VideoCodec.Hevc))
        assertTrue(high < VideoQuality.High.bitrate(size, 30.0, VideoCodec.H264))
    }

    @Test
    fun proResProfilesUseSeparateSizeEstimates() {
        val settings = ExportSettings.Video(ExportDimensions(1920, 1080), VideoQuality.Maximum,
            codec = VideoCodec.ProRes422, fps = 30.0)
        val bytes = settings.estimateBytes(10_000, false)
        assertEquals(bytes, settings.copy(quality = VideoQuality.Compact).estimateBytes(10_000, false))
        assertEquals(bytes + 320_000, settings.estimateBytes(10_000, true))
        assertTrue(settings.copy(codec = VideoCodec.ProRes422HQ).estimateBytes(10_000, false) > bytes)
    }

    @Test
    fun frameGridHasStableCadenceAcrossClipBoundariesAndFractionalRates() {
        assertEquals(listOf(0L, 41_667L, 83_333L), (0L..2L).map { exportFrameTimeUs(it, 24.0) })
        assertEquals(25L, exportFrameAtOrAfter(1_001_000, 24.0))
        assertEquals(1_001_000L, exportFrameTimeUs(30, 30_000.0 / 1001.0))
        assertEquals(30L, exportFrameAtOrAfter(1_001_000L, 30_000.0 / 1001.0))
    }

    @Test
    fun photoFormatsChooseTheSourceTypeAndPreserveOrFlattenAlpha() {
        assertEquals(ExportFileType.Png, photoOutputType("image/png", false))
        assertEquals(ExportFileType.Jpeg, photoOutputType("image/heic", false))
        assertEquals(ExportFileType.Heic, photoOutputType("image/heic", true))
        assertEquals(0x80ff0000.toInt(), compositePhotoPixel(255, 0, 0, 128, null))
        assertEquals(0xffff7f7f.toInt(), compositePhotoPixel(255, 0, 0, 128, -1))
        assertEquals(0xff800000.toInt(), compositePhotoPixel(255, 0, 0, 128, 0xff000000.toInt()))
    }
}
