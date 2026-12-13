import Foundation
import simd

struct SkinProtection: Codable, Equatable, Sendable {
    var amount: Float = 0
    var hue: Float = 22
    var width: Float = 22
}

/// The source stays fixed for the whole shot. Color selection never follows an edited pixel.
struct PaletteColor: Codable, Equatable, Sendable {
    let source: SIMD3<Float>
    var hue, saturation, brightness: Float
    var range: Float = 40

    init(_ rgb: SIMD3<Float>) {
        source = rgb
        let high = rgb.max(), chroma = high - rgb.min()
        brightness = high * 100
        saturation = high == 0 ? 0 : 100 * chroma / high
        if chroma == 0 { hue = 0 }
        else if high == rgb.x { hue = (60 * (rgb.y - rgb.z) / chroma + 360).truncatingRemainder(dividingBy: 360) }
        else if high == rgb.y { hue = 120 + 60 * (rgb.z - rgb.x) / chroma }
        else { hue = 240 + 60 * (rgb.x - rgb.y) / chroma }
    }

    var target: SIMD3<Float> {
        func component(_ offset: Float) -> Float {
            let k = (offset + hue / 60).truncatingRemainder(dividingBy: 6)
            return brightness / 100 * (1 - saturation / 100 * max(0, min(k, 4 - k, 1)))
        }
        return SIMD3(component(5), component(3), component(1))
    }

    var delta: SIMD3<Float> {
        let change = target - source
        return simd_length_squared(change) < 1e-10 ? .zero : change
    }

    // Seed from the most common bin, then prefer distinct colors with significant coverage.
    // Binning first bounds the cost independently of the size of a still or video.
    static func extract(_ pixels: [Int]) -> [PaletteColor] {
        var bins = [SIMD4<Float>](repeating: .zero, count: 4096)
        for p in pixels where (p >> 24) & 255 >= 128 {
            let r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255
            bins[(r >> 4) * 256 + (g >> 4) * 16 + (b >> 4)] += SIMD4(Float(r), Float(g), Float(b), 1)
        }
        let points = bins.filter { $0.w > 0 }.map { (SIMD3($0.x, $0.y, $0.z) / (255 * $0.w), $0.w) }
        var centers = [SIMD3<Float>]()
        for _ in 0..<5 {
            var best: Float = 0
            var next: SIMD3<Float>?
            for (color, count) in points {
                let d = centers.map { simd_distance_squared($0, color) }.min() ?? 1
                if d > 0.012 && count * d > best { next = color; best = count * d }
            }
            guard let next else { break }
            centers.append(next)
        }
        guard !centers.isEmpty else { return [] }
        for _ in 0..<5 {
            var sums = [SIMD4<Float>](repeating: .zero, count: centers.count)
            for (color, count) in points {
                let closest = centers.indices.min {
                    simd_distance_squared(color, centers[$0]) < simd_distance_squared(color, centers[$1])
                }!
                sums[closest] += SIMD4(color, 1) * count
            }
            centers = sums.filter { $0.w > 0 }.map { SIMD3($0.x, $0.y, $0.z) / $0.w }
        }
        let luma = SIMD3<Float>(0.2126, 0.7152, 0.0722)
        return centers.sorted { simd_dot($0, luma) < simd_dot($1, luma) }.map(PaletteColor.init)
    }
}
