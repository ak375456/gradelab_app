package com.aftab.gradelab.editor

import org.json.JSONObject

internal fun ShapeLayer.toJson() = JSONObject()
    .put("kind", kind.name).put("gradient", gradient).put("lockAspect", lockAspect).put("blend", blend.name)
    .put("fields", JSONObject().apply { fields.forEach { (field, value) -> put(field.name, value.toDouble()) } })
    .put("inks", JSONObject().apply { inks.forEach { (ink, value) -> put(ink.name, value) } })

internal fun readShapeLayer(json: JSONObject): ShapeLayer {
    val fields = json.optJSONObject("fields")
    val inks = json.optJSONObject("inks")
    return ShapeLayer(
        kind = ShapeKind.entries.find { it.name == json.optString("kind") } ?: ShapeKind.Rectangle,
        gradient = json.optBoolean("gradient"),
        lockAspect = json.optBoolean("lockAspect", true),
        blend = VisualBlend.entries.find { it.name == json.optString("blend") } ?: VisualBlend.Normal,
        fields = ShapeField.entries.mapNotNull { field ->
            fields?.optDouble(field.name)?.toFloat()?.takeIf(Float::isFinite)
                ?.let { field to field.normalized(it) }
        }.toMap(),
        inks = ShapeInk.entries.mapNotNull { ink ->
            inks?.optLong(ink.name, Long.MAX_VALUE)?.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }
                ?.let { ink to it.toInt() }
        }.toMap(),
    )
}

internal fun LayerMask.toJson() = JSONObject()
    .put("kind", kind.name).put("enabled", enabled).put("inverted", inverted).put("lockAspect", lockAspect)
    .put("fields", JSONObject().apply { fields.forEach { (field, value) -> put(field.name, value.toDouble()) } })
    .apply {
        if (path.points.isNotEmpty()) put("vertices", path.toJson())
        if (motion.points.isNotEmpty()) put("motion", motion.toJson())
    }

internal fun readLayerMask(json: JSONObject): LayerMask {
    val fields = json.optJSONObject("fields")
    return LayerMask(
        kind = LayerMaskKind.entries.find { it.name == json.optString("kind") } ?: LayerMaskKind.Ellipse,
        enabled = json.optBoolean("enabled", true), inverted = json.optBoolean("inverted"),
        lockAspect = json.optBoolean("lockAspect", false),
        path = readFreehandPath(json.optJSONArray("vertices")),
        motion = readMaskMotion(json.optJSONArray("motion")),
        fields = LayerMaskField.entries.mapNotNull { field ->
            fields?.optDouble(field.name)?.toFloat()?.takeIf(Float::isFinite)?.let { field to field.normalized(it) }
        }.toMap(),
    )
}

internal fun TrackMatte.toJson() = JSONObject().put("source", sourceId).put("mode", mode.name).put("showSource", showSource)

internal fun readTrackMatte(json: JSONObject): TrackMatte =
    TrackMatte(json.optString("source"), TrackMatteMode.entries.find { it.name == json.optString("mode") }
        ?: TrackMatteMode.Alpha, json.optBoolean("showSource"))
