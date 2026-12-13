import XCTest
import simd
@testable import GradeLab

final class SelectiveColorTests: XCTestCase {
    func testSampleIdentityAndPersistence() throws {
        let colors = [0xff000000, 0xff434657, 0xffb57e55, 0xff51c782, 0xffeaffff, 0x00ff0000]
        let sampled = PaletteColor.extract(colors)
        XCTAssertEqual(sampled.count, 5)
        XCTAssertEqual(sampled, PaletteColor.extract(colors.reversed()))
        XCTAssertTrue(sampled.allSatisfy { $0.delta == .zero })
        XCTAssertEqual(PaletteColor.extract([0xff333333,0xff333333]).count, 1)
        XCTAssertTrue(PaletteColor.extract([0x00ffffff]).isEmpty)
        var grade = GradeSettings(skinProtection: SkinProtection(amount: 70), palette: sampled)
        grade.palette?[1].hue = 250
        let restored = try JSONDecoder().decode(GradeSettings.self, from: JSONEncoder().encode(grade))
        XCTAssertEqual(restored, grade)
        XCTAssertEqual(grade.stacked(onto: .neutral), grade)
        XCTAssertEqual(GradeUniforms(settings: grade, bypass: true).selective, .zero)
    }

    func testPaletteAndSkinInActualCube() throws {
        let context = try MetalContext()
        func cube(_ grade: GradeSettings) throws -> [SIMD3<Float>] {
            let data = try CubeExporter.data(grade: grade, size: 17, context: context)
            return try CubeLUTParser().parse(String(decoding: data, as: UTF8.self)).values
        }
        let skin = SIMD3<Float>(12, 8, 6) / 16
        let i = 12 + 8 * 17 + 6 * 289
        var replacement = PaletteColor(skin)
        replacement.hue = 210
        let grade = GradeSettings(palette: [replacement])
        let result = try cube(grade)
        XCTAssertLessThan(simd_distance(result[i], replacement.target), 0.0001)
        XCTAssertLessThan(simd_distance(result[289 * 16], SIMD3(0, 0, 1)), 0.0001)
        var protected = grade
        protected.skinProtection = SkinProtection(amount: 100)
        let after = try cube(protected)[i]
        XCTAssertEqual(after.x - after.z, skin.x - skin.z, accuracy: 0.0001)
        let luma = SIMD3<Float>(0.2126, 0.7152, 0.0722)
        XCTAssertEqual(simd_dot(after, luma), simd_dot(result[i], luma), accuracy: 0.0001)
        let mono = GradeSettings(saturation: -100, skinProtection: SkinProtection(amount: 100))
        let neutral = try cube(mono)
        XCTAssertEqual(neutral[i].x - neutral[i].z, skin.x - skin.z, accuracy: 0.0001)
        XCTAssertEqual(neutral[289 * 16].z, neutral[289 * 16].x, accuracy: 0.001)
    }
}
