import Foundation
import Metal

/// Capture one global grade. A 3D cube can only depend on the incoming RGB triple.
extension GradeSettings {
    func cubeGrade(includeLook: Bool) -> GradeSettings {
        var result = resolvingFilm
        guard var a = result.advanced else { return result }
        a.mask = nil
        a.relight = nil
        a.noiseReduction = nil
        a.vignette = 0
        a.vignetteMidpoint = 50
        a.vignetteFeather = 70
        let fade = a.resolvedEffects.fade
        a.effects = fade > 0 ? FilmEffects(fade: fade) : nil
        if !includeLook || a.lutStrength == 0 {
            a.lut = nil
            a.lutIntensity = nil
        }
        result.advanced = a == .neutral ? nil : a
        return result
    }
}

enum CubeExporter {
    static let sizes = [17, 33, 65]

    enum Failure: LocalizedError {
        case missingLook, render
        var errorDescription: String? {
            switch self {
            case .missingLook: String(localized: "The selected look is unavailable. Exclude it or choose another look.")
            case .render: String(localized: "Couldn’t render the LUT. Try again with a smaller grid.")
            }
        }
    }

    /// Use the same input look, curves, warper and grade as a Rec.709 frame.
    /// The GPU writes floats directly so there is no 8-bit image in between.
    static func data(grade: GradeSettings, size: Int, context: MetalContext) throws -> Data {
        guard sizes.contains(size) else { throw Failure.render }
        try Task.checkCancellation()
        let snapshot = grade.cubeGrade(includeLook: true)
        let advanced = snapshot.advanced ?? .neutral
        if let id = advanced.lut, !context.luts.prepare(id) { throw Failure.missingLook }
        let count = size * size * size
        guard let lut = context.luts.texture(for: advanced.lut),
              let curves = context.curves.texture(for: advanced.resolvedCurves),
              let warps = context.warps.texture(for: advanced.resolvedColorWarp),
              let function = context.library.makeFunction(name: "exportColorCube"),
              let output = context.device.makeBuffer(length: count * MemoryLayout<SIMD4<Float>>.stride,
                                                       options: .storageModeShared),
              let command = context.commandQueue.makeCommandBuffer() else { throw Failure.render }
        let pipeline = try context.device.makeComputePipelineState(function: function)
        guard let encoder = command.makeComputeCommandEncoder() else { throw Failure.render }
        var uniforms = GradeUniforms(settings: snapshot, bypass: false)
        var edge = UInt32(size)
        encoder.setComputePipelineState(pipeline)
        encoder.setBytes(&uniforms, length: MemoryLayout<GradeUniforms>.stride, index: 0)
        encoder.setBytes(&edge, length: MemoryLayout<UInt32>.stride, index: 1)
        encoder.setBuffer(output, offset: 0, index: 2)
        encoder.setTexture(lut, index: 3)
        encoder.setTexture(curves, index: 6)
        encoder.setTexture(warps, index: 12)
        let width = pipeline.threadExecutionWidth
        encoder.dispatchThreadgroups(MTLSize(width: (count + width - 1) / width, height: 1, depth: 1),
                                     threadsPerThreadgroup: MTLSize(width: width, height: 1, depth: 1))
        encoder.endEncoding()
        command.commit()
        command.waitUntilCompleted()
        guard command.status == .completed else { throw command.error ?? Failure.render }
        return try withExtendedLifetime(output) {
            let values = output.contents().assumingMemoryBound(to: SIMD4<Float>.self)
            var bytes = Array("# GradeLab - Rec.709 SDR\nLUT_3D_SIZE \(size)\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 1 1 1\n".utf8)
            bytes.reserveCapacity(bytes.count + count * 27)
            // Fixed ASCII decimals avoid locale-sensitive separators and per-sample String allocation.
            for index in 0..<count {
                if index % 1024 == 0 { try Task.checkCancellation() }
                let rgb = values[index]
                for channel in 0..<3 {
                    let value = rgb[channel]
                    guard value.isFinite else { throw Failure.render }
                    let scaled = Int((min(1, max(0, value)) * 1_000_000).rounded())
                    bytes.append(scaled == 1_000_000 ? 49 : 48)
                    bytes.append(46)
                    var divisor = 100_000
                    while divisor > 0 {
                        bytes.append(48 + UInt8(scaled / divisor % 10))
                        divisor /= 10
                    }
                    bytes.append(channel == 2 ? 10 : 32)
                }
            }
            return Data(bytes)
        }
    }
}
