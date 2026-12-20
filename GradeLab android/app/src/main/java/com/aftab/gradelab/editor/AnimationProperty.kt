package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import kotlin.math.roundToInt

internal sealed interface AnimationProperty {
    val key: String
    val label: Int
}

internal sealed interface NumericAnimationProperty : AnimationProperty {
    val default: Float get() = 0f
    fun normalized(value: Float): Float
    fun interpolate(from: Float, to: Float, progress: Float): Float = from + (to - from) * progress
}

internal sealed interface ColorAnimationProperty : AnimationProperty {
    val argb: Int
    fun interpolate(from: Int, to: Int, progress: Float): Int {
        fun channel(shift: Int): Int {
            val a = from ushr shift and 255
            val b = to ushr shift and 255
            return (a + (b - a) * progress).roundToInt() shl shift
        }
        return channel(0) or channel(8) or channel(16) or channel(24)
    }
}
internal sealed interface GradeProperty : NumericAnimationProperty {
    fun value(grade: GradeSettings): Float
    fun write(grade: GradeSettings, value: Float): GradeSettings
}

internal data class CurveProperty(val channel: CurveChannel, val maskId: String? = null) : AnimationProperty {
    override val key get() = if (maskId == null) "Curve.${channel.name}" else "Layer.$maskId.Curve.${channel.name}"
    override val label get() = channel.label

    fun read(grade: GradeSettings): ToneCurve {
        val advanced = if (maskId == null) grade.advanced else grade.masks.firstOrNull { it.id == maskId }?.advanced
        return advanced?.curves?.get(channel) ?: channel.neutral
    }
    fun write(grade: GradeSettings, curve: ToneCurve): GradeSettings =
        if (maskId == null) grade.copy(advanced = grade.advanced.withCurve(channel, curve))
        else grade.copy(masks = grade.masks.map {
            if (it.id == maskId) it.copy(advanced = it.advanced.withCurve(channel, curve)) else it
        })
}

internal data object LookStrength : GradeProperty {
    override val key = "LookStrength"
    override val label = R.string.look_intensity
    override val default = 100f
    override fun normalized(value: Float) = value.coerceIn(0f, 100f).roundToInt().toFloat()
    override fun value(grade: GradeSettings) = grade.intensity.toFloat()
    override fun write(grade: GradeSettings, value: Float) = grade.copy(intensity = value.roundToInt())
}

internal enum class RelightField(
    val label: Int, val range: ClosedFloatingPointRange<Float>, val default: Float, val stepsPerUnit: Int = 100,
    val read: (SceneLight) -> Float, val update: (SceneLight, Float) -> SceneLight,
) {
    Intensity(R.string.relight_intensity, -1f..2f, .45f, read = SceneLight::intensity, update = { l, v -> l.copy(intensity = v) }),
    Exposure(R.string.exposure, RelightExposureRange, 1f, 20, SceneLight::exposure, { l, v -> l.copy(exposure = v) }),
    Temperature(R.string.temperature, 1500f..15000f, 6500f, 1, SceneLight::kelvin,
        { light, value -> light.copy(temperature = value, warmth = 0f) }),
    Softness(R.string.relight_softness, 0f..1f, .5f, read = SceneLight::softness, update = { l, v -> l.copy(softness = v) }),
    Tint(R.string.tint, -1f..1f, 0f, read = SceneLight::tint, update = { l, v -> l.copy(tint = v) }),
    Falloff(R.string.relight_falloff, 0f..1f, .5f, read = SceneLight::falloff, update = { l, v -> l.copy(falloff = v) }),
    Feather(R.string.relight_feather, 0f..1f, .5f, read = SceneLight::feather, update = { l, v -> l.copy(feather = v) }),
    ShadowResponse(R.string.relight_shadow_response, 0f..1f, 0f, read = SceneLight::shadowResponse, update = { l, v -> l.copy(shadowResponse = v) }),
    Specular(R.string.relight_specular, 0f..1f, 0f, read = SceneLight::specular, update = { l, v -> l.copy(specular = v) }),
    Roughness(R.string.relight_roughness, 0f..1f, .6f, read = SceneLight::roughness, update = { l, v -> l.copy(roughness = v) }),
    LightWrap(R.string.relight_wrap, 0f..1f, 0f, read = SceneLight::lightWrap, update = { l, v -> l.copy(lightWrap = v) }),
    AimX(R.string.relight_aim_x, RelightAimRange, .5f, 1000, { it.aimOnPicture().x },
        { l, v -> l.aimAt(l.aimOnPicture().copy(x = v)) }),
    AimY(R.string.relight_aim_y, RelightAimRange, .5f, 1000, { it.aimOnPicture().y },
        { l, v -> l.aimAt(l.aimOnPicture().copy(y = v)) }),
    X(R.string.relight_horizontal, 0f..1f, .7f, 1000, SceneLight::x, { l, v -> l.copy(x = v) }),
    Y(R.string.relight_vertical, 0f..1f, .25f, 1000, SceneLight::y, { l, v -> l.copy(y = v) }),
    Distance(R.string.relight_distance, .05f..2f, .7f, read = SceneLight::distance, update = { l, v -> l.copy(distance = v) }),
    Radius(R.string.relight_radius, RelightReachRange, .45f, 1000, SceneLight::radius, { l, v -> l.copy(radius = v) }),
    Reach(R.string.relight_reach, RelightReachRange, .45f, 1000, SceneLight::spotReach, { l, v -> l.copy(spotReach = v) }),
    Cone(R.string.relight_cone, .025f..1f, .45f, 1000, SceneLight::radius, { l, v -> l.copy(radius = v) }),
    Azimuth(R.string.relight_azimuth, -180f..180f, 35f, 10, SceneLight::azimuth, { l, v -> l.copy(azimuth = v) }),
    Elevation(R.string.relight_elevation, -90f..90f, 35f, 10, SceneLight::elevation, { l, v -> l.copy(elevation = v) });
}

internal data class RelightFilter(val lightId: String) : ColorAnimationProperty {
    override val key get() = "Relight.$lightId.Filter"
    override val label get() = R.string.relight_filter
    override val argb get() = -1

    fun write(grade: GradeSettings, color: Int) = grade.copy(relight = grade.relight.copy(
        lights = grade.relight.lights.map {
            if (it.id == lightId) it.copy(filter = color or 0xff000000.toInt()) else it
        },
    ))
}

internal val AnimationProperty.relightId: String?
    get() = when (this) {
        is RelightLightProperty -> lightId
        is RelightFilter -> lightId
        else -> null
    }

internal data class RelightLightProperty(val lightId: String, val field: RelightField) : GradeProperty {
    override val key get() = "Relight.$lightId.${field.name}"
    override val label get() = field.label
    override val default get() = field.default
    override fun normalized(value: Float): Float =
        if (value.isFinite()) (value.coerceIn(field.range) * field.stepsPerUnit).roundToInt() / field.stepsPerUnit.toFloat() else default

    override fun interpolate(from: Float, to: Float, progress: Float): Float {
        if (field != RelightField.Azimuth) return super.interpolate(from, to, progress)
        val delta = ((to - from + 540f) % 360f) - 180f
        return ((from + delta * progress + 540f) % 360f) - 180f
    }

    override fun value(grade: GradeSettings): Float =
        grade.relight.lights.firstOrNull { it.id == lightId }?.let(field.read) ?: default

    override fun write(grade: GradeSettings, value: Float): GradeSettings =
        grade.copy(relight = grade.relight.copy(lights = grade.relight.lights.map {
            if (it.id != lightId || (field == RelightField.Radius && it.kind != LightKind.Point) ||
                (field == RelightField.Cone && it.kind != LightKind.Spot)) it else field.update(it, value)
        }))
}

internal fun RelightLightExposure(lightId: String) = RelightLightProperty(lightId, RelightField.Exposure)

internal enum class HslAxis(val label: Int) {
    Hue(R.string.hue), Saturation(R.string.saturation), Lightness(R.string.grade_lightness);
}

internal enum class WheelAxis(val label: Int) {
    Hue(R.string.hue), Strength(R.string.wheel_color_strength), Brightness(R.string.brightness);
}

internal data class MaskProperty(val adjustment: Adjustment) : GradeProperty {
    override val key get() = "Mask.${adjustment.name}"
    override val label get() = adjustment.label
    override fun normalized(value: Float) = adjustment.normalized(value)
    override fun value(grade: GradeSettings) = grade.localMask?.adjustments?.get(adjustment) ?: 0f
    override fun write(grade: GradeSettings, value: Float): GradeSettings {
        val mask = grade.localMask ?: return grade
        val updated = if (value == 0f) mask.adjustments - adjustment else mask.adjustments + (adjustment to value)
        return grade.copy(localMask = mask.copy(adjustments = updated))
    }
}

internal data class HslProperty(val band: HueBand, val axis: HslAxis) : GradeProperty {
    override val key get() = "Hsl.${band.name}.${axis.name}"
    override val label get() = axis.label
    override fun normalized(value: Float): Float {
        val limit = if (axis == HslAxis.Hue) 90f else 100f
        return value.coerceIn(-limit, limit).roundToInt().toFloat()
    }
    override fun value(grade: GradeSettings): Float {
        val hsl = grade.advanced.hsl[band] ?: HslGrade()
        return when (axis) {
            HslAxis.Hue -> hsl.hue
            HslAxis.Saturation -> hsl.saturation
            HslAxis.Lightness -> hsl.luminance
        }
    }
    override fun write(grade: GradeSettings, value: Float): GradeSettings {
        val hsl = grade.advanced.hsl[band] ?: HslGrade()
        val updated = when (axis) {
            HslAxis.Hue -> hsl.copy(hue = value)
            HslAxis.Saturation -> hsl.copy(saturation = value)
            HslAxis.Lightness -> hsl.copy(luminance = value)
        }
        return grade.copy(advanced = grade.advanced.withHsl(band, updated))
    }
}

internal data class WheelProperty(val range: WheelRange, val axis: WheelAxis) : GradeProperty {
    override val key get() = "Wheel.${range.name}.${axis.name}"
    override val label get() = axis.label
    override fun normalized(value: Float): Float = when (axis) {
        WheelAxis.Hue -> value.coerceIn(0f, 360f)
        WheelAxis.Strength -> value.coerceIn(0f, 100f)
        WheelAxis.Brightness -> value.coerceIn(-100f, 100f).roundToInt().toFloat()
    }
    override fun value(grade: GradeSettings): Float {
        val wheel = grade.advanced.wheels[range] ?: WheelGrade()
        return when (axis) {
            WheelAxis.Hue -> wheel.hue
            WheelAxis.Strength -> wheel.strength
            WheelAxis.Brightness -> wheel.brightness
        }
    }
    override fun write(grade: GradeSettings, value: Float): GradeSettings {
        val wheel = grade.advanced.wheels[range] ?: WheelGrade()
        val updated = when (axis) {
            WheelAxis.Hue -> wheel.copy(hue = value)
            WheelAxis.Strength -> wheel.copy(strength = value)
            WheelAxis.Brightness -> wheel.copy(brightness = value)
        }
        return grade.copy(advanced = grade.advanced.withWheel(range, updated))
    }
    override fun interpolate(from: Float, to: Float, progress: Float): Float {
        if (axis != WheelAxis.Hue) return super.interpolate(from, to, progress)
        val delta = (to - from + 540f) % 360f - 180f
        return (from + delta * progress + 360f) % 360f
    }
}

internal enum class FramingControl(
    override val label: Int, val range: ClosedFloatingPointRange<Float>, override val default: Float,
) : NumericAnimationProperty {
    Horizontal(R.string.framing_x, -150f..150f, 0f),
    Vertical(R.string.framing_y, -150f..150f, 0f),
    Zoom(R.string.transform_scale, 5f..600f, 100f),
    Width(R.string.transform_width, ClipFraming.AxisScaleRange, 1f),
    Height(R.string.transform_height, ClipFraming.AxisScaleRange, 1f),
    Rotation(R.string.transform_rotation, -720f..720f, 0f),
    Opacity(R.string.transform_opacity, 0f..1f, 1f);

    override val key get() = "Transform.$name"
    override fun normalized(value: Float): Float {
        if (!value.isFinite()) return default
        val bounded = value.coerceIn(range)
        return when (this) {
            Zoom, Horizontal, Vertical -> bounded.roundToInt().toFloat()
            else -> bounded
        }
    }

    fun value(framing: ClipFraming): Float = when (this) {
        Zoom -> framing.zoom.toFloat()
        Horizontal -> framing.x.toFloat()
        Vertical -> framing.y.toFloat()
        Width -> framing.widthScale
        Height -> framing.heightScale
        Rotation -> framing.degrees
        Opacity -> framing.opacity
    }

    fun write(framing: ClipFraming, value: Float): ClipFraming = when (this) {
        Zoom -> framing.copy(zoom = value.roundToInt())
        Horizontal -> framing.copy(x = value.roundToInt())
        Vertical -> framing.copy(y = value.roundToInt())
        Width -> framing.copy(widthScale = value)
        Height -> framing.copy(heightScale = value)
        Rotation -> framing.copy(rotation = value - framing.quarterDegrees)
        Opacity -> framing.copy(opacity = value)
    }

    val displayRange get() = show(range.start)..show(range.endInclusive)

    fun show(value: Float): Float = when (this) {
        Horizontal, Vertical -> .5f + value / 100f
        Zoom -> value / 100f
        Opacity -> value * 100f
        else -> value
    }

    fun store(displayed: Float): Float = when (this) {
        Horizontal, Vertical -> (displayed - .5f) * 100f
        Zoom -> displayed * 100f
        Opacity -> displayed / 100f
        else -> displayed
    }
}

internal val AnimationProperties: List<AnimationProperty> = Adjustment.entries + LookStrength + FramingControl.entries + ReframeField.entries + SceneCameraField.entries +
    Adjustment.entries.map(::MaskProperty) + CurveChannel.entries.map(::CurveProperty) + FinishControl.entries + TextField.entries + TextInk.entries + ShapeField.entries + ShapeInk.entries + LayerMaskField.entries +
    HueBand.entries.flatMap { band -> HslAxis.entries.map { HslProperty(band, it) } } +
    WheelRange.entries.flatMap { range -> WheelAxis.entries.map { WheelProperty(range, it) } }

internal val AnimationProperty.gradeTool: GradeTool? get() = when (this) {
    is Adjustment -> tool
    is CurveProperty -> if (maskId == null) GradeTool.Curves else GradeTool.Masks
    is WheelProperty -> GradeTool.Wheels
    is HslProperty -> GradeTool.Hsl
    is MaskProperty -> GradeTool.Local
    is MaskLayerControl, is MaskGeometryControl -> GradeTool.Masks
    is FinishControl -> tool
    is RelightLightProperty, is RelightFilter -> GradeTool.Relight
    LookStrength -> GradeTool.Looks
    is FramingControl, is ReframeField, is SceneCameraField, is TextField, is ColorAnimationProperty, is ShapeField, is LayerMaskField -> null
}

internal fun NumericAnimationProperty.baseValue(clip: VideoClip): Float = when (this) {
    is GradeProperty -> value(clip.grade)
    is FramingControl -> value(clip.framing)
    is ReframeField -> clip.reframe?.get(this) ?: default
    is SceneCameraField -> clip.sceneCamera?.get(this) ?: default
    is TextField -> clip.textLayer?.get(this) ?: default
    is ShapeField -> clip.shapeLayer?.get(this) ?: default
    is LayerMaskField -> clip.layerMask?.get(this) ?: default
}

internal fun NumericAnimationProperty.writeBase(clip: VideoClip, value: Float): VideoClip = when (this) {
    is GradeProperty -> clip.copy(grade = write(clip.grade, value))
    is FramingControl -> clip.copy(framing = write(clip.framing, value))
    is ReframeField -> clip.copy(reframe = clip.reframe?.with(this, value))
    is SceneCameraField -> clip.copy(sceneCamera = clip.sceneCamera?.with(this, value))
    is TextField -> clip.copy(textLayer = clip.textLayer?.with(this, value))
    is ShapeField -> clip.copy(shapeLayer = clip.shapeLayer?.with(this, value))
    is LayerMaskField -> clip.copy(layerMask = clip.layerMask?.with(this, value))
}

internal data class MaskLayerControl(val id: String, val property: GradeProperty) : GradeProperty {
    override val key get() = "Layer.$id.${property.key}"
    override val label get() = property.label
    override val default get() = property.default
    override fun normalized(value: Float) = property.normalized(value)
    override fun interpolate(from: Float, to: Float, progress: Float) = property.interpolate(from, to, progress)

    override fun value(grade: GradeSettings): Float =
        grade.masks.firstOrNull { it.id == id }?.let { property.value(it.asGrade()) } ?: default

    override fun write(grade: GradeSettings, value: Float): GradeSettings = grade.copy(masks = grade.masks.map { layer ->
        if (layer.id != id) layer else property.write(layer.asGrade(), value).let {
            layer.copy(mask = layer.mask.copy(adjustments = it.adjustments), advanced = it.advanced)
        }
    })

    private fun MaskedGrade.asGrade() = GradeSettings(adjustments = mask.adjustments, advanced = advanced)
}

internal data class MaskGeometryControl(val id: String, val field: MaskField) : GradeProperty {
    override val key get() = "Layer.$id.Geometry.${field.name}"
    override val label get() = field.label
    override val default get() = field.get(LocalMask())
    override fun normalized(value: Float) = value.coerceIn(field.limit)
    override fun value(grade: GradeSettings) = grade.maskAt(id)?.let(field::get) ?: default
    override fun write(grade: GradeSettings, value: Float) =
        grade.withMask(id) { field.set(it, value, quantize = false) }
}

internal val AnimationProperty.maskLayerId: String? get() = when (this) {
    is MaskLayerControl -> id
    is MaskGeometryControl -> id
    is CurveProperty -> maskId
    else -> null
}

internal fun ColorAnimationProperty.baseColor(clip: VideoClip) = when (this) {
    is RelightFilter -> clip.grade.relight.lights.find { it.id == lightId }?.filter ?: argb
    is ShapeInk -> clip.shapeLayer?.get(this) ?: argb
    is TextInk -> clip.textLayer?.get(this) ?: argb
}

internal fun ColorAnimationProperty.writeColor(clip: VideoClip, color: Int) = when (this) {
    is RelightFilter -> clip.copy(grade = write(clip.grade, color))
    is ShapeInk -> clip.copy(shapeLayer = clip.shapeLayer?.with(this, color))
    is TextInk -> clip.copy(textLayer = clip.textLayer?.with(this, color))
}
