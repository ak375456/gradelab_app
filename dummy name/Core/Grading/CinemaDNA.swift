import Foundation
import simd

/// A portable reference look. Only measurements travel with a project or preset.
struct CinemaDNA: Codable, Equatable, Sendable {
    // RGB chroma offsets and fractional saturation change, ordered dark to light.
    var shadows, midtones, highlights: SIMD4<Float>
    var anchors, lift: SIMD3<Float>
    var palette: [Int]
    var color: Float = 0.8
    var contrast: Float = 0.6
    var atmosphere: Float = 0.9
    var protectSkin: Float = 0.75

    /// Separate the common cast from the differences between tonal regions.
    func tint(_ zone: SIMD4<Float>) -> SIMD4<Float> {
        let mean = (shadows + midtones + highlights) / 3
        var result = mean * color + (zone - mean) * atmosphere
        result.w = zone.w * color
        return result
    }

    static func match(source: [Int], reference: [Int]) -> CinemaDNA? {
        guard let a = profile(source), let b = profile(reference) else { return nil }
        func change(_ index: Int) -> SIMD4<Float> {
            let from = a[index], to = b[index]
            let chroma = (to.chroma - from.chroma) * 0.65
            let magnitude = max(0.14, simd_reduce_max(abs(chroma)))
            let saturation = (to.spread - from.spread) / (from.spread + 0.10)
            return SIMD4(chroma * (0.14 / magnitude), min(0.65, max(-0.85, saturation)))
        }
        let mid = min(0.80, max(0.20, a[2].y))
        let anchors = SIMD3(min(mid - 0.12, a[0].y), mid, max(mid + 0.12, a[4].y))
        // Transfer contrast and black level while limiting exposure changes between scenes.
        let bias = (b[2].y - a[2].y) * 0.70
        func shift(_ i: Int) -> Float { min(0.14, max(-0.14, b[i].y - a[i].y - bias)) }
        let center = shift(2)
        let lift = SIMD3(min(shift(0), center + 0.8 * (mid - anchors.x)),
                         center, max(shift(4), center - 0.8 * (anchors.z - mid)))
        return CinemaDNA(shadows: change(0), midtones: change(2), highlights: change(4),
                         anchors: anchors, lift: lift, palette: b.map(\.swatch))
    }

    /// Reuse the same five tonal bands as reference matching. Keep the correction
    /// conservative on intentionally dark, bright or strongly coloured frames.
    static func autoGrade(_ pixels: [Int]) -> AdjustmentLayer? {
        guard let bands = profile(pixels) else { return nil }
        let low = bands[0], mid = bands[2], high = bands[4]
        let range = high.y - low.y
        let chroma = (bands[1].chroma + mid.chroma + bands[3].chroma) / 3
        let spread = bands.reduce(Float.zero) { $0 + $1.spread } / 5
        let neutralWeight = max(0, 1 - spread / 0.35)
        // Limit lifting as the top band approaches white. Contrast pivots at
        // middle grey in the layer shader, so protect already deep shadows.
        let lift = min(0.8, max(0, (0.95 - high.y) * 2))
        let contrast = min(min(24, low.y * 100), max(-12, (0.62 - range) * 55))
        return AdjustmentLayer(name: String(localized: "Auto Grade"),
            exposure: min(lift, max(-0.65, (0.45 - mid.y) * 2.2)),
            contrast: contrast,
            temperature: (chroma.z - chroma.x) * 120 * neutralWeight,
            tint: (chroma.y - (chroma.x + chroma.z) / 2) * 110 * neutralWeight,
            saturation: min(18, max(-10, (0.22 - spread) * 100)))
    }

    private struct Band {
        var y: Float
        var chroma: SIMD3<Float>
        var spread: Float
        var swatch: Int
    }

    // Five equal-population slices avoid empty zones on high-key and night shots.
    // Ignore transparent pixels and encoded black borders in movie screenshots.
    private static func profile(_ pixels: [Int]) -> [Band]? {
        let weights = SIMD3<Float>(0.2126, 0.7152, 0.0722)
        var histogram = [Int](repeating: 0, count: 256)
        var sums = [SIMD4<Float>](repeating: .zero, count: 256)
        var count = 0
        for p in pixels where (p >> 24) & 255 >= 128 {
            let rgb = SIMD3(Float((p >> 16) & 255), Float((p >> 8) & 255), Float(p & 255))
            let peak = simd_reduce_max(rgb)
            guard peak > 4 else { continue }
            let bin = min(255, Int(simd_dot(rgb, weights)))
            histogram[bin] += 1
            sums[bin] += SIMD4(rgb, peak - simd_reduce_min(rgb))
            count += 1
        }
        guard count >= 5 else { return nil }
        var bin = 0, used = 0
        return (0..<5).map { index in
            let size = count * (index + 1) / 5 - count * index / 5
            var remaining = size
            var sum = SIMD4<Float>.zero
            while remaining > 0 {
                if used == histogram[bin] { bin += 1; used = 0; continue }
                let take = min(remaining, histogram[bin] - used)
                sum += sums[bin] * (Float(take) / Float(histogram[bin]))
                used += take
                remaining -= take
            }
            let mean = sum / Float(size * 255)
            let rgb = SIMD3(mean.x, mean.y, mean.z)
            let y = simd_dot(rgb, weights)
            let code = (Int((rgb.x * 255).rounded()) << 16) |
                (Int((rgb.y * 255).rounded()) << 8) | Int((rgb.z * 255).rounded())
            return Band(y: y, chroma: rgb - y, spread: mean.w, swatch: code)
        }
    }
}
