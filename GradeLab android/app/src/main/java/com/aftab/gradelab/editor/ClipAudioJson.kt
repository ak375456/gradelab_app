package com.aftab.gradelab.editor

import org.json.JSONObject

internal fun writeAudioEffects(value: ClipAudioEffects) = JSONObject().apply {
    val tone = value.tone
    val compressor = value.compressor
    val ducking = value.ducking
    val echo = value.echo
    val reverb = value.reverb
    val texture = value.texture
    put("tone", JSONObject().put("enabled", tone.enabled).put("bass", tone.bass.toDouble())
        .put("mid", tone.mid.toDouble()).put("treble", tone.treble.toDouble())
        .put("low", tone.lowCut.toDouble()).put("high", tone.highCut.toDouble()))
    put("compressor", JSONObject().put("enabled", compressor.enabled).put("threshold", compressor.threshold.toDouble())
        .put("ratio", compressor.ratio.toDouble()).put("attack", compressor.attack.toDouble())
        .put("release", compressor.release.toDouble()).put("makeup", compressor.makeup.toDouble()))
    put("ducking", JSONObject().put("enabled", ducking.enabled).put("voice", ducking.sourceId)
        .put("reduction", ducking.reduction.toDouble()).put("attack", ducking.attack.toDouble())
        .put("release", ducking.release.toDouble()).put("threshold", ducking.threshold.toDouble()))
    put("echo", JSONObject().put("enabled", echo.enabled).put("mix", echo.mix.toDouble())
        .put("time", echo.time.toDouble()).put("feedback", echo.feedback.toDouble()))
    put("reverb", JSONObject().put("enabled", reverb.enabled).put("mix", reverb.mix.toDouble())
        .put("size", reverb.size.toDouble()).put("damping", reverb.damping.toDouble()))
    put("texture", JSONObject().put("enabled", texture.enabled).put("distortion", texture.distortion.toDouble())
        .put("crush", texture.crush.toDouble()))
}

internal fun readAudioEffects(json: JSONObject?): ClipAudioEffects {
    if (json == null) return ClipAudioEffects.Default
    val t = json.optJSONObject("tone")
    val c = json.optJSONObject("compressor")
    val d = json.optJSONObject("ducking")
    val e = json.optJSONObject("echo")
    val r = json.optJSONObject("reverb")
    val x = json.optJSONObject("texture")
    return ClipAudioEffects(
        tone = AudioTone(t?.optBoolean("enabled", true) ?: true,
            t.number("bass", 0f, -12f, 12f), t.number("mid", 0f, -12f, 12f), t.number("treble", 0f, -12f, 12f),
            t.number("low", 0f, 0f, 500f), t.number("high", 20_000f, 1_000f, 20_000f)),
        compressor = AudioCompressor(c?.optBoolean("enabled") ?: false,
            c.number("threshold", -21f, -60f, 0f), c.number("ratio", 4.5f, 1f, 12f), c.number("attack", 15f, 1f, 100f),
            c.number("release", 180f, 20f, 1_000f), c.number("makeup", 0f, 0f, 12f)),
        ducking = AudioDucking(d?.optBoolean("enabled") ?: false, d?.optString("voice")?.takeIf(String::isNotBlank),
            d.number("reduction", 12f, 0f, 30f), d.number("attack", 150f, 20f, 1_000f),
            d.number("release", 600f, 100f, 3_000f), d.number("threshold", -35f, -55f, -10f)),
        echo = AudioEcho(e?.optBoolean("enabled") ?: false, e.number("mix", .25f, 0f, .8f),
            e.number("time", 300f, 40f, 1_500f), e.number("feedback", .35f, 0f, .8f)),
        reverb = AudioReverb(r?.optBoolean("enabled") ?: false, r.number("mix", .2f, 0f, .8f),
            r.number("size", .5f, 0f, 1f), r.number("damping", .5f, 0f, 1f)),
        texture = AudioTexture(x?.optBoolean("enabled") ?: false, x.number("distortion", 0f, 0f, 1f),
            x.number("crush", 0f, 0f, 1f)),
    )
}

private fun JSONObject?.number(key: String, fallback: Float, low: Float, high: Float): Float =
    this?.optDouble(key, fallback.toDouble())?.toFloat()?.takeIf(Float::isFinite)?.coerceIn(low, high) ?: fallback
