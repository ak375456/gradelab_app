package com.aftab.gradelab.editor

import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.AudioMixer
import androidx.media3.transformer.DefaultAudioMixer
import java.nio.ByteBuffer

@UnstableApi
internal val TimelineAudioMixerFactory = AudioMixer.Factory {
    val mixer = DefaultAudioMixer.Factory().create()
    object : AudioMixer by mixer {
        override fun queueInput(sourceId: Int, sourceBuffer: ByteBuffer) {
            // Media3 1.11.1 can feed an input after AudioGraph marks it ended and removes its
            // mixer source. Keep mixing active inputs across the cut or seek.
            if (sourceId == Int.MIN_VALUE) sourceBuffer.position(sourceBuffer.limit())
            else mixer.queueInput(sourceId, sourceBuffer)
        }
    }
}
