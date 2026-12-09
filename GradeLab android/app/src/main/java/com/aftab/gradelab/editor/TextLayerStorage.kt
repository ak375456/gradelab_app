package com.aftab.gradelab.editor

import org.json.JSONObject

internal fun TextLayer.toJson(): JSONObject = JSONObject()
    .put("text", text).put("font", font).put("bold", bold).put("italic", italic).put("underline", underline)
    .put("case", letterCase.name).put("alignment", alignment.name).put("lockAspect", lockAspect)
    .put("blend", blend.name).put("gradient", gradient)
    .put("fields", JSONObject().also { objectValue -> fields.forEach { (key, value) -> objectValue.put(key.name, value.toDouble()) } })
    .put("inks", JSONObject().also { objectValue -> inks.forEach { (key, value) -> objectValue.put(key.name, value) } })
    .put("motion", JSONObject().put("in", motion.incoming?.name).put("out", motion.outgoing?.name)
        .put("loop", motion.loop?.name).put("inMs", motion.incomingMs).put("outMs", motion.outgoingMs)
        .put("speed", motion.speed.toDouble()).put("strength", motion.strength.toDouble()))

internal fun readTextLayer(json: JSONObject): TextLayer {
    val fields = json.optJSONObject("fields")
    val inks = json.optJSONObject("inks")
    val motion = json.optJSONObject("motion")
    return TextLayer(
        text = json.optString("text", "Text").take(TextMaximumLength),
        font = json.optString("font").takeIf { it.isNotBlank() },
        bold = json.optBoolean("bold"), italic = json.optBoolean("italic"), underline = json.optBoolean("underline"),
        letterCase = TextCase.entries.firstOrNull { it.name == json.optString("case") } ?: TextCase.Original,
        alignment = TextAlignment.entries.firstOrNull { it.name == json.optString("alignment") } ?: TextAlignment.Center,
        lockAspect = json.optBoolean("lockAspect", true),
        blend = VisualBlend.entries.firstOrNull { it.name == json.optString("blend") } ?: VisualBlend.Normal,
        gradient = json.optBoolean("gradient"),
        fields = TextField.entries.mapNotNull { key ->
            fields?.optDouble(key.name)?.takeIf(Double::isFinite)?.let { key to key.normalized(it.toFloat()) }
        }.toMap(),
        inks = TextInk.entries.mapNotNull { key ->
            inks?.takeIf { it.has(key.name) }?.let { key to it.optInt(key.name, key.argb) }
        }.toMap(),
        motion = TextMotion(
            readMotion(motion, "in", TextMotionSlot.In), readMotion(motion, "out", TextMotionSlot.Out),
            readMotion(motion, "loop", TextMotionSlot.Loop),
            motion?.optLong("inMs", 500)?.coerceIn(100, 5_000) ?: 500,
            motion?.optLong("outMs", 500)?.coerceIn(100, 5_000) ?: 500,
            motion?.optDouble("speed", 1.0)?.takeIf(Double::isFinite)?.toFloat()?.coerceIn(.1f, 4f) ?: 1f,
            motion?.optDouble("strength", 1.0)?.takeIf(Double::isFinite)?.toFloat()?.coerceIn(0f, 1f) ?: 1f,
        ),
    )
}

private fun readMotion(json: JSONObject?, key: String, slot: TextMotionSlot) =
    TextMotionPreset.entries.firstOrNull { it.name == json?.optString(key) && slot in it.slots }
