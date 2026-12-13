import simd
import XCTest
import Metal
@testable import GradeLab

final class CubeExporterTests: XCTestCase {
    func testAllGridSizesImportAsRedFirstIdentity() throws {
        let context = try MetalContext()
        for size in CubeExporter.sizes {
            let data = try CubeExporter.data(grade: .neutral, size: size, context: context)
            let cube = try CubeLUTParser().parse(String(decoding: data, as: UTF8.self))
            XCTAssertEqual(try LookValidation.check(cube), size)
            XCTAssertEqual(cube.values.count, size * size * size)
            for (i, rgb) in cube.values.enumerated() {
                let expected = SIMD3<Float>(Float(i % size), Float(i / size % size), Float(i / size / size)) / Float(size - 1)
                if simd_distance(rgb, expected) > 0.00002 {
                    return XCTFail("Grid \(size), sample \(i) was \(rgb), expected \(expected)")
                }
            }
        }
    }

    func testLookIsOptionalAndSpatialEffectsStayOut() throws {
        let context = try MetalContext()
        let settings = GradeSettings(advanced: AdvancedGrade(vignette: 90, lut: "missing-lut",
                                                              effects: FilmEffects(fade: 42, grain: 80)))
        XCTAssertThrowsError(try CubeExporter.data(grade: settings, size: 17, context: context))
        let stripped = settings.cubeGrade(includeLook: false)
        XCTAssertEqual(stripped, GradeSettings(advanced: AdvancedGrade(effects: FilmEffects(fade: 42))))
        XCTAssertEqual(settings.advanced?.lut, "missing-lut")
        let cube = try CubeExporter.data(grade: stripped, size: 17, context: context)
        XCTAssertNotEqual(cube, try CubeExporter.data(grade: .neutral, size: 17, context: context))
    }

    @MainActor
    func testCubeMatchesPreviewWithBalanceCinemaDNAAndLook() throws {
        let context = try MetalContext()
        let renderer = try LookPreviewRenderer(context: context, colorSpace: ImageDecoder.workingColorSpace)
        let dna = try XCTUnwrap(CinemaDNA.match(source: [0xff202020, 0xff505050, 0xff808080, 0xffb0b0b0, 0xffe0e0e0],
                                              reference: [0xff102040, 0xff405060, 0xff808080, 0xffc0b090, 0xffffe0b0]))
        let look = try XCTUnwrap(LUTAsset.bundledCreativeLooks.first)
        var grade = GradeSettings(contrast: 12, advanced: AdvancedGrade(lut: look.id, lutIntensity: 45), cinemaDNA: dna)
        grade[balance: GradeParameter.balance[0][0]] = 40
        let data = try CubeExporter.data(grade: grade, size: 17, context: context)
        let cube = try CubeLUTParser().parse(String(decoding: data, as: UTF8.self))
        for level in [0, 4, 8, 12, 16] {
            // Feed known Rec.709 signals directly, without UIKit color conversion.
            let descriptor = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .bgra8Unorm, width: 1, height: 1, mipmapped: false)
            descriptor.storageMode = .shared
            let source = try XCTUnwrap(context.device.makeTexture(descriptor: descriptor))
            let gray = UInt8((Float(level) / 16 * 255).rounded())
            let pixel: [UInt8] = [gray, gray, gray, 255]
            source.replace(region: MTLRegionMake2D(0, 0, 1, 1), mipmapLevel: 0, withBytes: pixel, bytesPerRow: 4)
            let result = renderer.render(settings: grade, source: source)
            let bytes = try XCTUnwrap(result?.cgImage?.dataProvider?.data) as Data
            let sample = cube.values[level * (1 + 17 + 289)]
            for c in 0..<3 { XCTAssertEqual(sample[c], Float(bytes[2 - c]) / 255, accuracy: 0.012) }
        }
    }
}
