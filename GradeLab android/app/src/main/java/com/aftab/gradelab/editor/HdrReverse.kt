package com.aftab.gradelab.editor

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private data class EncodedFrame(val offset: Long, val size: Int)

/** Reverse the order of independently decodable HEVC samples without decoding them to SDR. */
internal suspend fun reverseIndependentVideo(
    input: File, output: File, durationUs: Long, fps: Double, progress: (Int) -> Unit,
) {
    val expectedFrames = exportFrameAtOrAfter(durationUs, fps)
    val directory = requireNotNull(output.parentFile)
    val spool = File.createTempFile("hdr-frames-", ".bin", directory)
    try {
        RandomAccessFile(spool, "rw").use { samples ->
            val frames = mutableListOf<EncodedFrame>()
            var bytes = ByteArray(0)
            val extractor = MediaExtractor()
            val format: MediaFormat
            try {
                extractor.setDataSource(input.absolutePath)
                val track = (0 until extractor.trackCount).first {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_VIDEO_HEVC
                }
                format = extractor.getTrackFormat(track)
                extractor.selectTrack(track)
                var largest = 0
                while (extractor.sampleTrackIndex >= 0) {
                    currentCoroutineContext().ensureActive()
                    check(extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                        "HDR reverse requires independently decodable frames"
                    }
                    val size = extractor.sampleSize
                    check(size in 1..Int.MAX_VALUE)
                    largest = maxOf(largest, size.toInt())
                    if (!extractor.advance()) break
                }
                check(largest > 0)
                val buffer = ByteBuffer.allocateDirect(largest)
                bytes = ByteArray(largest)
                extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                while (extractor.sampleTrackIndex >= 0) {
                    currentCoroutineContext().ensureActive()
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    check(size > 0)
                    buffer.position(0)
                    buffer.get(bytes, 0, size)
                    frames += EncodedFrame(samples.filePointer, size)
                    samples.write(bytes, 0, size)
                    if (!extractor.advance()) break
                }
            } finally {
                extractor.release()
            }
            check(frames.size.toLong() == expectedFrames) { "The HDR encoder did not produce every frame" }
            val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                val track = muxer.addTrack(format)
                muxer.start()
                val info = MediaCodec.BufferInfo()
                val buffer = ByteBuffer.allocateDirect(bytes.size)
                var lastProgress = -1
                for ((index, frame) in frames.asReversed().withIndex()) {
                    currentCoroutineContext().ensureActive()
                    samples.seek(frame.offset)
                    samples.readFully(bytes, 0, frame.size)
                    buffer.clear()
                    buffer.put(bytes, 0, frame.size)
                    buffer.flip()
                    info.set(0, frame.size, exportFrameTimeUs(index.toLong(), fps), MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    muxer.writeSampleData(track, buffer, info)
                    val percentage = (index * 100L / frames.size).toInt()
                    if (percentage != lastProgress) progress(percentage)
                    lastProgress = percentage
                }
                info.set(0, 0, durationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                muxer.writeSampleData(track, ByteBuffer.allocate(0), info)
                muxer.stop()
            } finally {
                muxer.release()
            }
        }
    } finally {
        spool.delete()
    }
}
