import Foundation

struct GradeSettings: Codable, Equatable, Sendable {
    var exposure: Float = 0
    var contrast: Float = 0
    var highlights: Float = 0
    var shadows: Float = 0
    var whites: Float = 0
    var blacks: Float = 0
    var temperature: Float = 0
    var tint: Float = 0
    var saturation: Float = 0
    var vibrance: Float = 0
    // Optional for backwards-compatible decoding of existing saved projects.
    var advanced: AdvancedGrade?
    var balance: [String: Float]?
    var cinemaDNA: CinemaDNA?
    var skinProtection: SkinProtection?
    var palette: [PaletteColor]?
    var adjustmentLayers: [AdjustmentLayer]?
    var filmPrint: FilmPrint?

    subscript(balance parameter: GradeParameter) -> Float {
        get { balance?[parameter.rawValue] ?? 0 }
        set {
            if newValue == 0 {
                balance?[parameter.rawValue] = nil
                if balance?.isEmpty == true { balance = nil }
            } else {
                if balance == nil { balance = [:] }
                balance?[parameter.rawValue] = newValue
            }
        }
    }

    // Each wheel has one spare float. Three signed bytes fit exactly in
    // its 24 significant bits, including in the fixed-size mask buffer.
    func packedBalance(_ tone: Int) -> Float {
        guard balance != nil, GradeParameter.balance.indices.contains(tone) else { return 0 }
        var packed = 0
        for (index, axis) in GradeParameter.balance[tone].enumerated() {
            let value = self[balance: axis]
            guard value.isFinite else { continue }
            packed |= (Int(min(100, max(-100, value)).rounded()) & 255) << (8 * index)
        }
        return Float(packed)
    }

    static let neutral = GradeSettings()

    mutating func reset(_ parameter: GradeParameter) {
        self[keyPath: parameter.keyPath] = parameter.neutralValue
    }

    mutating func resetAll() {
        self = .neutral
    }
}

extension GradeSettings {
    /// Whether there is an actual colour change for a local mask to reveal.
    /// The mask itself is intentionally ignored: drawing a window around a
    /// neutral grade cannot change a pixel, and the UI explains that state.
    var hasCreativeChangeIgnoringMask: Bool {
        var copy = self
        if var advanced = copy.advanced {
            advanced.mask = nil
            copy.advanced = advanced == .neutral ? nil : advanced
        }
        return copy != .neutral
    }

    /// The same grade with its look removed, for when the `.cube` it names is
    /// no longer on the device. Everything else is left exactly as it was, and
    /// nothing is substituted for the missing look.
    var withoutLook: GradeSettings {
        var copy = self
        guard var advanced = copy.advanced else { return copy }
        advanced.lut = nil
        advanced.lutIntensity = nil
        copy.advanced = advanced == .neutral ? nil : advanced
        return copy
    }
}

enum GradeParameter: String, CaseIterable, Codable, Identifiable, Sendable {
    case exposure
    case contrast
    case highlights
    case shadows
    case whites
    case blacks
    case temperature
    case tint
    case saturation
    case vibrance
    case shadowCyanRed, shadowMagentaGreen, shadowYellowBlue
    case midtoneCyanRed, midtoneMagentaGreen, midtoneYellowBlue
    case highlightCyanRed, highlightMagentaGreen, highlightYellowBlue

    static let balance: [[GradeParameter]] = [
        [.shadowCyanRed, .shadowMagentaGreen, .shadowYellowBlue],
        [.midtoneCyanRed, .midtoneMagentaGreen, .midtoneYellowBlue],
        [.highlightCyanRed, .highlightMagentaGreen, .highlightYellowBlue],
    ]

    var id: String { rawValue }

    static let light: [GradeParameter] = [
        .exposure, .contrast, .highlights, .shadows, .whites, .blacks
    ]

    static let color: [GradeParameter] = [
        .temperature, .tint, .saturation, .vibrance
    ]

    var title: String {
        switch self {
        case .exposure: String(localized: "Exposure")
        case .contrast: String(localized: "Contrast")
        case .highlights: String(localized: "Highlights")
        case .shadows: String(localized: "Shadows")
        case .whites: String(localized: "Whites")
        case .blacks: String(localized: "Blacks")
        case .temperature: String(localized: "Temperature")
        case .tint: String(localized: "Tint")
        case .saturation: String(localized: "Saturation")
        case .shadowCyanRed, .midtoneCyanRed, .highlightCyanRed: String(localized: "Cyan / Red")
        case .shadowMagentaGreen, .midtoneMagentaGreen, .highlightMagentaGreen: String(localized: "Magenta / Green")
        case .shadowYellowBlue, .midtoneYellowBlue, .highlightYellowBlue: String(localized: "Yellow / Blue")
        case .vibrance: String(localized: "Vibrance")
        }
    }

    /// UI ranges map to deliberately bounded shader transforms.
    /// Exposure is measured in stops; all other controls use a familiar -100...100 scale.
    var range: ClosedRange<Float> {
        switch self {
        case .exposure: -2...2
        default: -100...100
        }
    }

    var step: Float {
        self == .exposure ? 0.01 : 1
    }

    var neutralValue: Float { 0 }

    /// The renderer's stored positive Tint adds green. The control uses
    /// positive for magenta while preserving the appearance of saved grades.
    var displaySign: Float { self == .tint ? -1 : 1 }

    var keyPath: WritableKeyPath<GradeSettings, Float> {
        switch self {
        case .exposure: \GradeSettings.exposure
        case .contrast: \GradeSettings.contrast
        case .highlights: \GradeSettings.highlights
        case .shadows: \GradeSettings.shadows
        case .whites: \GradeSettings.whites
        case .blacks: \GradeSettings.blacks
        case .temperature: \GradeSettings.temperature
        case .tint: \GradeSettings.tint
        case .saturation: \GradeSettings.saturation
        case .vibrance: \GradeSettings.vibrance
        default: \GradeSettings[balance: self]
        }
    }

    func formatted(_ value: Float) -> String {
        if self == .exposure {
            return String(format: "%+.2f", locale: .current, value)
        }
        return String(format: "%+.0f", locale: .current, value)
    }

    var lowerLabel: String {
        self == .exposure ? "-2" : "-100"
    }

    var upperLabel: String {
        self == .exposure ? "+2" : "+100"
    }
}
