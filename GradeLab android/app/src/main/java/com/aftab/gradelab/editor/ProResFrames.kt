package com.aftab.gradelab.editor

import androidx.annotation.Keep
import java.nio.ByteBuffer

internal const val ProResMime = "video/prores"

internal enum class ProResProfile(val bitsPerPixelFrame: Double) {
    Proxy(.72), LT(1.64), Standard(2.37), HQ(3.54),
}

internal enum class ProResColor { Rec709, Hlg, Pq, P3 }

@Keep
internal object ProResFrames {
    external fun openEncoder(width: Int, height: Int, fps: Double, profile: Int, color: Int): Long
    external fun encodeFramebuffer(handle: Long, pts: Long): ByteArray
    external fun encodeCameraYuv(handle: Long, y: ByteBuffer, u: ByteBuffer, v: ByteBuffer,
        yRow: Int, uRow: Int, vRow: Int, yPixel: Int, uPixel: Int, vPixel: Int, pts: Long, fullRange: Boolean): ByteArray
    external fun closeEncoder(handle: Long)

    external fun openMovie(path: ByteArray, fastStart: Boolean, durationUs: Long): Long
    external fun addVideo(handle: Long, width: Int, height: Int, fps: Double, profile: Int, color: Int, rotation: Int): Int
    external fun addAac(handle: Long, rate: Int, channels: Int, configuration: ByteArray): Int
    external fun write(handle: Long, track: Int, data: ByteArray, pts: Long, key: Boolean)
    external fun closeMovie(handle: Long)
}

internal class ProResMovie(path: String, fastStart: Boolean, durationUs: Long = 0L) : AutoCloseable {
    private var handle = ProResFrames.openMovie(path.toByteArray(Charsets.UTF_8), fastStart, durationUs)

    fun video(width: Int, height: Int, fps: Double, profile: ProResProfile, color: ProResColor, rotation: Int = 0) =
        ProResFrames.addVideo(handle, width, height, fps, profile.ordinal, color.ordinal, rotation)

    fun audio(rate: Int, channels: Int, configuration: ByteArray) = ProResFrames.addAac(handle, rate, channels, configuration)

    fun write(track: Int, bytes: ByteArray, timeUs: Long, key: Boolean = true) =
        ProResFrames.write(handle, track, bytes, timeUs, key)

    override fun close() {
        if (handle == 0L) return
        val closing = handle
        handle = 0
        ProResFrames.closeMovie(closing)
    }
}
