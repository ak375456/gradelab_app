package com.aftab.gradelab.editor

import androidx.annotation.Keep
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Writes ProRes editing masters and decodable 10-bit copies of Apple Log sources. */
@Keep
internal object ProResEncoder {
    val isAvailable: Boolean by lazy { runCatching { System.loadLibrary("gradelab_prores") }.isSuccess }
    val isLogSourcePreparationAvailable: Boolean by lazy { isAvailable && hasLogSourceEncoder() }

    suspend fun prepareLogSource(
        source: File, destination: File, maxLongEdge: Int = 1920, progress: (Int) -> Unit = {},
    ) = encodeFile(source, destination, false, false, maxLongEdge.coerceAtLeast(2), progress)

    suspend fun prepareCameraSource(source: File, destination: File, maxLongEdge: Int) =
        encodeFile(source, destination, false, false, -maxLongEdge.coerceAtLeast(2)) {}

    private suspend fun encodeFile(
        source: File, destination: File, hq: Boolean, fastStart: Boolean, proxyEdge: Int, progress: (Int) -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        check(isAvailable)
        require(source.absoluteFile != destination.absoluteFile)
        val active = currentCoroutineContext()
        val callback = Callback(active[Job], progress)
        var complete = false
        try {
            val error = encodeNative(source.utf8Path(), destination.utf8Path(), hq, fastStart, proxyEdge, callback)
            active.ensureActive()
            if (error != null) {
                val stage = when {
                    proxyEdge < 0 -> "Camera editing copy"
                    proxyEdge > 0 -> "Apple Log source preparation"
                    else -> "ProRes encoder"
                }
                throw IOException("$stage: $error")
            }
            complete = true
        } finally {
            if (!complete) destination.delete()
        }
    }

    fun inspect(file: File, expectedColor: VideoColor? = null): ExportVideoReport {
        check(isAvailable)
        val info = inspectNative(file.utf8Path()) ?: throw IOException("Could not inspect the ProRes track")
        val codec = when (info[4]) {
            0x6F637061L -> "ProRes 422 Proxy"
            0x73637061L -> "ProRes 422 LT"
            ProRes422Fourcc -> "ProRes 422"
            ProRes422HqFourcc -> "ProRes 422 HQ"
            else -> throw IOException("Unexpected ProRes profile")
        }
        if (expectedColor?.isHdr == true) {
            val transfer = if (expectedColor == VideoColor.Hlg) HlgTransfer else PqTransfer
            if (info[5] != Bt2020Primaries || info[6] != transfer) throw HdrExportUnavailable()
        }
        val width = info[0].toInt()
        val height = info[1].toInt()
        if (width <= 0 || height <= 0) throw IOException("Missing ProRes dimensions")
        val fps = info[2].takeIf { it > 0L && info[3] > 0L }?.let { it.toDouble() / info[3] }
        return ExportVideoReport(ExportDimensions(width, height), fps, codec)
    }

    private fun File.utf8Path() = absolutePath.toByteArray(Charsets.UTF_8)

    @Keep
    private class Callback(private val job: Job?, private val progress: (Int) -> Unit) {
        private var last = -1

        fun report(percent: Int): Boolean {
            if (job?.isActive == false) return false
            if (percent in 0..100 && percent > last) {
                last = percent
                progress(percent)
            }
            return true
        }
    }

    private external fun encodeNative(
        source: ByteArray, destination: ByteArray, hq: Boolean, fastStart: Boolean, proxyEdge: Int, callback: Callback,
    ): String?

    private external fun hasLogSourceEncoder(): Boolean

    private external fun inspectNative(source: ByteArray): LongArray?

    private const val ProRes422Fourcc = 0x6E637061L // apcn
    private const val ProRes422HqFourcc = 0x68637061L // apch
    private const val Bt2020Primaries = 9L
    private const val HlgTransfer = 18L
    private const val PqTransfer = 16L
}
