import Foundation

/// A layer follows the clip through trims and moves. Linked copies share an ID,
/// but never require an external project or preset to render.
struct AdjustmentLayer: Codable, Equatable, Sendable, Identifiable {
    static let limit = 6
    var id = UUID()
    var name: String
    var linked = false
    var scene = false
    var enabled = true
    var opacity: Float = 100
    var exposure: Float = 0
    var contrast: Float = 0
    var temperature: Float = 0
    var tint: Float = 0
    var saturation: Float = 0

    var active: Bool {
        enabled && opacity > 0 && (exposure != 0 || contrast != 0 || temperature != 0 || tint != 0 || saturation != 0)
    }

    func detached() -> Self {
        var copy = self
        copy.id = UUID()
        copy.linked = false
        return copy
    }

    static func correction(_ a: ShotMatchAdjustment, strength: Float) -> Self {
        Self(name: String(localized: "Scene Match"), scene: true, opacity: strength,
             exposure: a.exposure, contrast: a.contrast, temperature: a.temperature,
             tint: a.tint, saturation: a.saturation)
    }
}

enum FilmStock: String, Codable, CaseIterable, Sendable {
    case daylight, tungsten, pastel, chrome, mono

    var title: String {
        switch self {
        case .daylight: "Daylight 100"
        case .tungsten: "Tungsten 500"
        case .pastel: "Pastel 160"
        case .chrome: "Chrome 64"
        case .mono: "Mono 400"
        }
    }

    var recipe: FilmPrint {
        switch self {
        case .daylight: FilmPrint(stock: self, grain: 15, fade: 8, bloom: 10, halation: 12)
        case .tungsten: FilmPrint(stock: self, grain: 32, fade: 6, bloom: 20, halation: 42)
        case .pastel: FilmPrint(stock: self, grain: 12, fade: 25, bloom: 24, halation: 8)
        case .chrome: FilmPrint(stock: self, grain: 8, fade: 2, bloom: 5, halation: 6)
        case .mono: FilmPrint(stock: self, grain: 38, fade: 11, bloom: 8, halation: 15)
        }
    }

    // Contrast, warmth, tint, saturation.
    var color: SIMD4<Float> {
        switch self {
        case .daylight: SIMD4(12, 14, 3, 8)
        case .tungsten: SIMD4(18, -22, 8, -8)
        case .pastel: SIMD4(-12, 9, 8, -18)
        case .chrome: SIMD4(26, -4, -4, 22)
        case .mono: SIMD4(22, 0, 0, -100)
        }
    }
}

struct FilmPrint: Codable, Equatable, Sendable {
    var stock: FilmStock
    var mix: Float = 100
    var grain, fade, bloom, halation: Float
}

extension GradeSettings {
    var layers: [AdjustmentLayer] {
        get { adjustmentLayers ?? [] }
        set { adjustmentLayers = newValue.isEmpty ? nil : Array(newValue.prefix(AdjustmentLayer.limit)) }
    }

    var withoutSceneMatch: GradeSettings {
        var copy = self
        copy.layers.removeAll { $0.scene }
        return copy
    }

    /// Render after animation evaluation, leaving all the user's controls intact.
    var resolvingFilm: GradeSettings {
        guard let film = filmPrint else { return self }
        var result = self
        result.filmPrint = nil
        let t = min(1, max(0, film.mix / 100))
        guard t > 0 else { return result }
        let c = film.stock.color
        func shift(_ base: Float, _ amount: Float) -> Float { max(-100, min(100, base + t * amount)) }
        result.contrast = shift(contrast, c.x)
        result.temperature = shift(temperature, c.y)
        result.tint = shift(tint, c.z)
        result.saturation = film.stock == .mono ? saturation + t * (-100 - saturation) : shift(saturation, c.w)
        var a = advanced ?? .neutral
        var fx = a.resolvedEffects
        fx.grain += film.grain * t
        fx.fade += film.fade * t
        fx.bloom += film.bloom * t
        fx.halation += film.halation * t
        fx.clamp()
        if !fx.isNeutral { a.effects = fx; result.advanced = a }
        return result
    }
}
