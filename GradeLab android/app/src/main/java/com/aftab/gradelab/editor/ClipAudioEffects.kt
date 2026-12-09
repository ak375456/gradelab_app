package com.aftab.gradelab.editor

import kotlin.math.pow

internal data class ClipAudioEffects(
    val tone: AudioTone = AudioTone(),
    val compressor: AudioCompressor = AudioCompressor(),
    val ducking: AudioDucking = AudioDucking(),
    val echo: AudioEcho = AudioEcho(),
    val reverb: AudioReverb = AudioReverb(),
    val texture: AudioTexture = AudioTexture(),
) {
    val hasProcessing get() = tone.enabled && tone.hasSettings || compressor.enabled || ducking.enabled ||
        echo.enabled && echo.mix > 0 || reverb.enabled && reverb.mix > 0 ||
        texture.enabled && (texture.distortion > 0 || texture.crush > 0)

    companion object { val Default = ClipAudioEffects() }
}

internal data class AudioTone(
    val enabled: Boolean = true,
    val bass: Float = 0f, val mid: Float = 0f, val treble: Float = 0f,
    val lowCut: Float = 0f, val highCut: Float = 20_000f,
) {
    val hasSettings get() = bass != 0f || mid != 0f || treble != 0f || lowCut != 0f || highCut != 20_000f
}

internal enum class AudioVoicePreset(val tone: AudioTone) {
    Flat(AudioTone()),
    Warm(AudioTone(bass = 3f, mid = -1f, treble = -2f, lowCut = 80f, highCut = 16_000f)),
    Telephone(AudioTone(bass = -3f, mid = 3f, treble = -5f, lowCut = 300f, highCut = 3_400f)),
    Muffled(AudioTone(bass = 1f, mid = -2f, treble = -8f, highCut = 1_200f)),
    Bright(AudioTone(bass = -2f, mid = 2f, treble = 4f, lowCut = 100f, highCut = 18_000f)),
}

internal data class AudioCompressor(
    val enabled: Boolean = false,
    val threshold: Float = -21f, val ratio: Float = 4.5f, val attack: Float = 15f,
    val release: Float = 180f, val makeup: Float = 0f,
) {
    val amount get() = ((-threshold - 6f) / 30f).coerceIn(0f, 1f)
    fun withAmount(value: Float) = copy(threshold = -6f - 30f * value, ratio = 1f + 7f * value)
}

internal data class AudioDucking(
    val enabled: Boolean = false, val sourceId: String? = null,
    val reduction: Float = 12f, val attack: Float = 150f, val release: Float = 600f, val threshold: Float = -35f,
)

internal data class AudioEcho(
    val enabled: Boolean = false, val mix: Float = .25f, val time: Float = 300f, val feedback: Float = .35f,
)

internal data class AudioReverb(
    val enabled: Boolean = false, val mix: Float = .2f, val size: Float = .5f, val damping: Float = .5f,
)

internal data class AudioTexture(val enabled: Boolean = false, val distortion: Float = 0f, val crush: Float = 0f)

internal fun dbGain(db: Double): Double = 10.0.pow(db / 20)
